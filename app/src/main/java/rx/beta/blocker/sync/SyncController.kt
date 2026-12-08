package rx.beta.blocker.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import rx.beta.blocker.koofr.DefaultDatabase
import rx.beta.blocker.koofr.KoofrCredentialStore
import rx.beta.blocker.koofr.KoofrCredentials
import rx.beta.blocker.koofr.KoofrRestProvider

/**
 * The sync triggers, per plan section 4 task 4: after login ([onLoggedIn]), on app start
 * ([onAppStart]), after unlock ([onUnlocked]), debounced 1.5 s after a save
 * ([requestSync]; Phase 3's save calls it), and on foreground ([onForeground]).
 * No polling, no service (the plan's "sync when opened" decision).
 *
 * The card pins down two things that pull in opposite directions: the controller owns ONE
 * [SyncCoordinator] (whose `state` flow the repository shows), while the
 * [KoofrRestProvider] must be created per run from the stored credentials (so a changed
 * app password takes effect on the next run). Both hold with [StoredCredentialProvider]:
 * a small [SyncProvider] adapter the stable coordinator talks to, whose underlying
 * Koofr provider is rebuilt from `KoofrCredentialStore.load()` at the start of every run.
 * EVERY trigger goes through [run], so no run can miss the refresh.
 *
 * The [VaultEngine] and the [LocalVaultStore] stay serialized by the engine mutex and the
 * coordinator's own mutex: this class adds no second lock. Nothing here logs.
 */
class SyncController(
    private val credentialStore: KoofrCredentialStore,
    local: LocalVaultStore,
    merger: VaultMerger,
    clock: SyncClock,
    syncStateStore: SyncStateStore,
    /** Phase 3 (plan section 5): called at the end of every run, failed or not. */
    private val afterRun: suspend () -> Unit = {},
) {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /** Per run: rebuild the Koofr provider from whatever credentials are stored right now. */
    private val provider = StoredCredentialProvider(credentialStore)

    /** One stable coordinator for the process, so `state` and the run mutex never reset. */
    val coordinator: SyncCoordinator = SyncCoordinator(
        provider = provider,
        local = local,
        merger = merger,
        clock = clock,
        store = syncStateStore,
        remotePath = DefaultDatabase.PATH,
        canSync = { credentialStore.load() != null },
    )

    /** The in-flight debounce job, or null when no request is waiting out its window. */
    private var pendingJob: Job? = null

    /**
     * Debounced sync (1.5 s, coalescing): the first call starts the window, every later call
     * inside it resets the remaining wait, and one sync runs at the end of the last window.
     */
    fun requestSync() {
        pendingJob?.cancel()
        pendingJob = scope.launch {
            delay(DEBOUNCE_MS)
            pendingJob = null
            run()
        }
    }

    /** Run a sync now; an explicit trigger outranks and cancels any pending debounce. */
    fun syncNow(): Job {
        pendingJob?.cancel()
        pendingJob = null
        return scope.launch { run() }
    }

    /**
     * Drop any debounced run that has not started yet. "Change Koofr app password"
     * (card 2C) calls this right after the stored credentials are cleared, so a save
     * scheduled a moment earlier cannot fire against credentials that no longer exist.
     * A run that is already in flight is not aborted (see the coordinator: one mutex
     * covers a whole run); `canSync` re-read at the next run start is what stops the
     * runs after it.
     */
    fun cancelPending() {
        pendingJob?.cancel()
        pendingJob = null
    }

    /**
     * App start (before unlock: the planner only picks the restore path while locked).
     * The returned [Job] completes when the run does: the activity joins it on the
     * first-run restore path (credentials but no local vault) to settle the gate.
     */
    fun onAppStart(): Job = syncNow()

    /** The activity's onStart: the app returned to the foreground. */
    fun onForeground(): Job = syncNow()

    /**
     * Right after a successful unlock. Runs a sync through [run] like every other trigger
     * (so the provider is rebuilt first): a merge that was deferred (D5) now plans as
     * MergeThenUpload, because `mergePending` is consumed by any [SyncCoordinator.sync]
     * run. The returned [Job] completes when the run does, so the caller can refresh the
     * entry list AFTER any merge has been written, not before.
     */
    fun onUnlocked(): Job = scope.launch { run() }

    /** Right after a successful Koofr login: credentials are now stored. */
    fun onLoggedIn(): Job = syncNow()

    /** Cancel every run and the debounce; call when the host is going away. */
    fun close() {
        scope.cancel()
    }

    /**
     * One run. Refreshing the provider first is what makes a changed app password take
     * effect on this run. `canSync` (already wired to the store) keeps a run with no stored
     * credentials from doing anything at all. [afterRun] fires in a finally, so a merge
     * that happened in the background still refreshes the visible list even when the run
     * ended in an error (the repository's refresh is a no-op while locked).
     */
    private suspend fun run() {
        try {
            provider.refresh()
            coordinator.sync()
        } finally {
            afterRun()
        }
    }

    companion object {
        /** Plan section 4 task 4: the debounce window after a local save. */
        const val DEBOUNCE_MS = 1500L
    }
}

/**
 * A stable [SyncProvider] front for a [SyncCoordinator] that must live longer than any one
 * set of credentials. [refresh] builds a fresh [KoofrRestProvider] from the stored
 * [KoofrCredentials]; the controller calls it at the start of every run. Until the first
 * refresh (or after credentials were cleared) calls throw [SyncException.Offline], which
 * the coordinator maps to the "Offline" state; a run can only start when `canSync` saw
 * credentials, so in practice this is unreachable.
 */
private class StoredCredentialProvider(
    private val credentialStore: KoofrCredentialStore,
) : SyncProvider {

    @Volatile
    private var koofr: KoofrRestProvider? = null

    /** Build the per-run provider from the credentials stored right now. */
    fun refresh() {
        val credentials = credentialStore.load()
        koofr = credentials?.let { KoofrRestProvider(it.appPassword, it.mountId) }
    }

    private fun delegate(): SyncProvider = koofr ?: throw SyncException.Offline()

    override suspend fun remoteVersion(path: String): String? = delegate().remoteVersion(path)

    override suspend fun download(path: String): ByteArray = delegate().download(path)

    override suspend fun upload(path: String, bytes: ByteArray, expectedVersion: String): String =
        delegate().upload(path, bytes, expectedVersion)

    override suspend fun create(path: String, bytes: ByteArray): String = delegate().create(path, bytes)
}
