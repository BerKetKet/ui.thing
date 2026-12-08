package rx.beta.blocker.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import rx.beta.blocker.koofr.DefaultDatabase
import rx.beta.blocker.koofr.KoofrCredentialStore
import rx.beta.blocker.koofr.KoofrRestProvider

/**
 * The sync triggers, per plan section 4 task 4: after login, on app start, after unlock,
 * debounced 1.5 s after a save (Phase 3 will call [requestSync] for that), and on foreground.
 * No polling, no service (the plan's "sync when opened" decision).
 *
 * Credentials come from [KoofrCredentialStore.load] and [KoofrRestProvider] is created per
 * run from the stored credentials, so a changed app password takes effect on the next run.
 * [requestSync] debounces 1.5 s and coalesces: repeated calls inside the window collapse
 * into one run at the end of the last one.
 *
 * The [VaultEngine] and the [LocalVaultStore] are serialized by the engine mutex and the
 * coordinator's own mutex respectively: this class adds no second lock. Nothing here logs.
 */
class SyncController(
    private val credentialStore: KoofrCredentialStore,
    private val coordinator: SyncCoordinator,
    private val onStateChanged: (vault.ui.SyncState) -> Unit = {},
) {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** The in-flight sync run, or the debounce job while one is waiting out its window. */
    private var pendingJob: Job? = null

    init {
        // Mirror the coordinator's state to the caller (e.g. a repository or the settings
        // status text) without the caller holding the coroutine scope.
        coordinator.state
            .onEach(onStateChanged)
            .launchIn(scope)
    }

    /**
     * The remote path: D20 says development always points at the test file; the constant
     * is the single switch point, so this class never hardcodes a path.
     */
    private val remotePath: String = DefaultDatabase.PATH

    /**
     * Debounced sync (1.5 s, coalescing). The first call starts the window; every call inside
     * it resets the remaining wait; the sync runs once at the end of the last window.
     */
    fun requestSync() {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(DEBOUNCE_MS)
            pendingJob = null
            run()
        }
    }

    /** Run a sync now, ignoring any pending debounce (an explicit trigger outranks a debounced one). */
    fun syncNow() {
        pendingJob?.cancel()
        pendingJob = null
        scope.launch { run() }
    }

    /** App start (before unlock: the planner only picks the restore path while locked). */
    fun onAppStart() = syncNow()

    /** The activity's onStart: the app returned to the foreground. */
    fun onForeground() = syncNow()

    /** Right after a successful unlock; the coordinator's own onUnlocked runs the sync. */
    fun onUnlocked() {
        scope.launch { coordinator.onUnlocked() }
    }

    /** Right after a successful Koofr login: credentials are now stored, so a run can happen. */
    fun onLoggedIn() = syncNow()

    /** Cancel every run and the debounce; call when the host is going away. */
    fun close() {
        scope.cancel()
    }

    /**
     * One run. The provider is built from the stored credentials each time, and the
     * coordinator's `canSync` is already wired to the store by the composition root, so a
     * run with no stored credentials does nothing at all.
     */
    private suspend fun run() {
        val credentials = credentialStore.load() ?: return
        val provider = KoofrRestProvider(
            appPassword = credentials.appPassword,
            mountId = credentials.mountId,
        )
        // A provider with changed credentials can only be built per run, never cached.
        SyncCoordinator(
            provider = provider,
            local = localVaultStore,
            merger = merger,
            clock = clock,
            store = syncStateStore,
            remotePath = remotePath,
            canSync = { credentialStore.load() != null },
        ).sync()
    }

    companion object {
        /** Plan section 4 task 4: the debounce window after a local save. */
        const val DEBOUNCE_MS = 1500L
    }
}
