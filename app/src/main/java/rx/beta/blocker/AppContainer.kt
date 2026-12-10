package rx.beta.blocker

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import rx.beta.blocker.engine.KdbxVaultRepository
import rx.beta.blocker.engine.VaultEngine
import rx.beta.blocker.engine.databaseLimits
import rx.beta.blocker.koofr.KoofrCredentialStore
import rx.beta.blocker.sync.EngineVaultMerger
import rx.beta.blocker.sync.FileLocalVaultStore
import rx.beta.blocker.sync.PrefsSyncStateStore
import rx.beta.blocker.sync.SyncController
import rx.beta.blocker.sync.SystemSyncClock
import rx.beta.blocker.unlock.BiometricVault
import rx.beta.blocker.unlock.SettingsStore
import vault.ui.SyncState
import java.io.File

/**
 * Phase 6A: the process-wide owner of the vault engine and everything that must be the
 * SAME instance whoever asks (the main activity today; the autofill service and its
 * unlock screen in Phase 6B). Before this, `MainActivity` built these itself, so any
 * other Android component would have got a second, separate engine.
 *
 * Nothing here is new behavior: the objects are the ones `MainActivity` used to build,
 * with the same arguments, built lazily on first use. Differences: the repository's
 * scope is a process-wide main-thread scope instead of the activity's lifecycle scope
 * (so a save started by a fill is not cancelled when a screen closes), and the lazies
 * name their types explicitly (they reference each other).
 *
 * D20: the remote path is still `DefaultDatabase.PATH`, set inside [SyncController].
 */
class AppContainer(private val app: Application) {

    /** Process-wide main-thread scope. Never cancelled; the engine's own work hops to Default. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // filesDir/master.keepass.kdbx and cacheDir/bin (D12). master.tmp is the single temp
    // target shared by FileLocalVaultStore and VaultEngine.save.
    val vaultFile: File by lazy { File(app.filesDir, "master.keepass.kdbx") }
    private val vaultTempFile: File by lazy { File(app.filesDir, "master.tmp") }
    private val binaryDir: File by lazy { File(app.cacheDir, "bin") }

    val engine: VaultEngine by lazy {
        VaultEngine(vaultFile, vaultTempFile, binaryDir, app.databaseLimits())
    }

    val credentialStore: KoofrCredentialStore by lazy { KoofrCredentialStore(app) }

    /** The base/conflict hash prefs, kept so the reset path can call `clearBase`. */
    val syncStateStore: PrefsSyncStateStore by lazy {
        PrefsSyncStateStore(app.getSharedPreferences("sync_state", Context.MODE_PRIVATE))
    }

    /** What Settings shows as the sync status; the activity feeds it from the coordinator. */
    val syncStatus: MutableStateFlow<SyncState> = MutableStateFlow(SyncState.Offline("Not connected"))

    val syncController: SyncController by lazy {
        SyncController(
            credentialStore = credentialStore,
            local = FileLocalVaultStore(vaultFile, vaultTempFile),
            merger = EngineVaultMerger(engine),
            clock = SystemSyncClock(),
            syncStateStore = syncStateStore,
            // Phase 3: a background merge that a sync run performed updates the visible list
            // (refreshAfterSync is a no-op while locked).
            afterRun = { repository.refreshAfterSync() },
        )
    }

    val repository: KdbxVaultRepository by lazy {
        KdbxVaultRepository(
            engine = engine,
            scope = scope,
            syncState = syncStatus,
            // Phase 3: every successful save/delete asks for a debounced sync (1.5 s).
            onChanged = {
                // Phase 6C review: a save or delete makes the autofill URL index stale.
                rx.beta.blocker.autofill.AutofillIndex.clear()
                syncController.requestSync()
            },
        )
    }

    val biometricVault: BiometricVault by lazy { BiometricVault(app) }

    val settingsStore: SettingsStore by lazy { SettingsStore(app) }

    /** D23: closes the vault when no screen is in front (see [AutoLocker]). */
    val autoLocker: AutoLocker by lazy {
        AutoLocker(lock = { if (engine.isOpen) repository.lock() })
    }
}

/** The Application: only holds the container. Declared in the manifest. */
class DigitalisApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
