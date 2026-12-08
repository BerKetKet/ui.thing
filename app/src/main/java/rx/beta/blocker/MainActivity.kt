package rx.beta.blocker

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import rx.beta.blocker.engine.KdbxVaultRepository
import rx.beta.blocker.engine.VaultEngine
import rx.beta.blocker.engine.databaseLimits
import rx.beta.blocker.koofr.KoofrCredentialStore
import rx.beta.blocker.koofr.KoofrLoginResult
import rx.beta.blocker.koofr.koofrLogin
import rx.beta.blocker.sync.EngineVaultMerger
import rx.beta.blocker.sync.FileLocalVaultStore
import rx.beta.blocker.sync.PrefsSyncStateStore
import rx.beta.blocker.sync.SyncController
import rx.beta.blocker.sync.SystemSyncClock
import vault.ui.AppEvent
import vault.ui.AppGate
import vault.ui.AppGates
import vault.ui.FakeVaultRepository
import vault.ui.KoofrLoginPanel
import vault.ui.PermissionStatusRow
import vault.ui.SettingsCallbacks
import vault.ui.SettingsUiState
import vault.ui.SyncState
import vault.ui.UnlockScreen
import vault.ui.VaultClipboard
import vault.ui.VaultColors
import vault.ui.VaultRoot
import java.io.File

/** Debug switch (plan task 7): true keeps the fake-data path for UI work without a vault. */
private const val USE_FAKE = false

/**
 * The one error text that means "Koofr rejected the stored app password". The coordinator
 * reports it after a failed sync (its own copy of the same literal; the string lives in
 * three files and must stay identical), and this activity turns it into a session expiry.
 */
private const val WRONG_KOOFR_PASSWORD = "Wrong Koofr password"

class MainActivity : ComponentActivity() {

    private val vaultClipboard by lazy { VaultClipboard(applicationContext) }

    private val fakeRepository by lazy { FakeVaultRepository() }

    // The real path (plan task 7). filesDir/master.keepass.kdbx and cacheDir/bin (D12).
    // master.tmp is the single temp target shared by FileLocalVaultStore and VaultEngine.save.
    private val vaultFile by lazy { File(filesDir, "master.keepass.kdbx") }
    private val vaultTempFile by lazy { File(filesDir, "master.tmp") }
    private val binaryDir by lazy { File(cacheDir, "bin") }
    private val engine by lazy {
        VaultEngine(vaultFile, vaultTempFile, binaryDir, applicationContext.databaseLimits())
    }

    // --- Phase 2 wiring: credentials, sync parts, controller. ---

    /**
     * minSdk is 23, which is Build.VERSION_CODES.M, so the @RequiresApi(M) guard on the
     * store is always satisfied on any device this app installs on.
     */
    private val credentialStore by lazy { KoofrCredentialStore(applicationContext) }

    /**
     * True when a Koofr app password is stored. A function, not a lazy value (card 2C): it
     * is re-read after a login saves credentials and after "Change Koofr app password"
     * clears them.
     */
    private fun hasStoredCredentials(): Boolean = credentialStore.load() != null

    /** The base/conflict hash prefs, kept so the reset path can call [PrefsSyncStateStore.clearBase]. */
    private val syncStateStore by lazy { PrefsSyncStateStore(getSharedPreferences("sync_state", MODE_PRIVATE)) }

    /**
     * Built ALWAYS (card 2C), not only when credentials exist: the login flow and the
     * reset flow both need a controller that is already standing, and `canSync` (wired to
     * the store inside the coordinator) keeps a run without stored credentials from doing
     * anything at all. Held in the composition root, outside recomposition. D20: the
     * remote path inside is DefaultDatabase.PATH (the test file), never the real vault.
     */
    private val syncController: SyncController by lazy {
        SyncController(
            credentialStore = credentialStore,
            local = FileLocalVaultStore(vaultFile, vaultTempFile),
            merger = EngineVaultMerger(engine),
            clock = SystemSyncClock(),
            syncStateStore = syncStateStore,
            // Phase 3 (plan section 5): a background merge that the sync run performed
            // updates the visible list (refreshAfterSync is a no-op while locked).
            afterRun = { repository.refreshAfterSync() },
        )
    }

    /**
     * What the repository (and Settings) shows as the sync status. Card 2C: while no
     * credentials are stored it stays "Not connected"; with credentials it follows the
     * coordinator's real [SyncState] (the collector below), so no status is ever
     * hardcoded here.
     */
    private val syncStatus = MutableStateFlow<SyncState>(SyncState.Offline("Not connected"))

    /**
     * Phase 2 task 7: syncState is the coordinator's real state while credentials exist,
     * and "Not connected" while none are stored.
     */
    private val repository: KdbxVaultRepository by lazy {
        KdbxVaultRepository(
            engine = engine,
            scope = lifecycleScope,
            syncState = syncStatus,
            // Phase 3 (plan section 5, task 1): every successful save/delete asks for a
            // debounced sync (1.5 s, plan section 4 task 4).
            onChanged = { syncController.requestSync() },
        )
    }

    /** The app's front door state, per the merged AppGate model. */
    private val gate = MutableStateFlow<AppGate>(AppGate.Locked())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        // The single startup decision (card 2C item 4): a local vault means Locked (unlock
        // works offline); credentials without a local vault mean Working plus an
        // auto-restore; neither means NeedsLogin (the login panel; D13, D7).
        if (USE_FAKE) {
            gate.value = AppGate.Ready
        } else {
            gate.value = AppGates.initial(
                hasLocalVault = vaultFile.exists(),
                hasCredentials = hasStoredCredentials(),
            )
        }

        // Sync status follows the coordinator while credentials exist (card 2C item 2).
        lifecycleScope.launch {
            syncController.coordinator.state.collect { state ->
                if (hasStoredCredentials()) syncStatus.value = state
                // While the gate holds a closed or restoring vault, a rejected stored
                // app password is a session expiry (D19, card 2C item 5). While Ready the
                // status text alone reports it; the reducer ignores the event there anyway,
                // but the condition keeps the intent readable.
                if (state is SyncState.Error && state.text == WRONG_KOOFR_PASSWORD) {
                    val current = gate.value
                    if (current is AppGate.Locked || current is AppGate.Working) {
                        dispatch(AppEvent.SessionExpired(state.text))
                    }
                }
            }
        }

        // Sync trigger: app start (plan section 4 task 4). While locked the planner only
        // picks restore-style plans, so this is safe before any unlock. On the first-run
        // path (credentials, no local file) the run IS the restore: join it and settle the
        // gate from what it left on disk (card 2C items 3 and 4).
        val startSync = syncController.onAppStart()
        if (!USE_FAKE && gate.value is AppGate.Working) {
            lifecycleScope.launch {
                startSync.join()
                settleRestore()
            }
        }

        // The lock button in VaultRoot goes through the repository; the gate must follow.
        lifecycleScope.launch {
            repository.lockEvents.collect { dispatch(AppEvent.Lock) }
        }

        setContent {
            var settingsState by remember {
                mutableStateOf(
                    SettingsUiState(
                        koofrStatus = "Not connected",
                        magicLinkSenders = listOf(
                            "auth@northwind.test",
                            "noreply@cedarcloud.test",
                        ),
                        gmailImapPassword = "",
                        permissions = listOf(
                            PermissionStatusRow("autofill", "Autofill service", "Not enabled"),
                            PermissionStatusRow("sms", "SMS verification codes", "Not granted"),
                            PermissionStatusRow("notifications", "Notifications", "Not granted"),
                        ),
                        lockTimeout = "5 min",
                        lockTimeoutOptions = listOf("Immediate", "1 min", "5 min", "15 min", "30 min"),
                    ),
                )
            }

            val settingsCallbacks = remember {
                SettingsCallbacks(
                    onKoofrAction = {
                        // Card 2C item 7: the Settings "Sync" button triggers a sync now.
                        syncController.syncNow()
                    },
                    onKoofrResetPassword = {
                        onKoofrResetPassword()
                    },
                    onAddMagicLinkSender = { sender ->
                        if (sender !in settingsState.magicLinkSenders) {
                            settingsState = settingsState.copy(
                                magicLinkSenders = settingsState.magicLinkSenders + sender,
                            )
                        }
                    },
                    onRemoveMagicLinkSender = { sender ->
                        settingsState = settingsState.copy(
                            magicLinkSenders = settingsState.magicLinkSenders.filterNot { it == sender },
                        )
                    },
                    onSaveGmailImapPassword = { password ->
                        settingsState = settingsState.copy(gmailImapPassword = password)
                    },
                    onPermissionClick = {
                        // External host handles system settings navigation; UI module requests no permissions.
                    },
                    onSelectLockTimeout = { option ->
                        settingsState = settingsState.copy(lockTimeout = option)
                    },
                )
            }

            val currentGate by gate.collectAsState()
            val liveSyncStatus by syncStatus.collectAsState()

            when (val g = currentGate) {
                is AppGate.Locked, AppGate.Unlocking -> UnlockScreen(
                    gate = g,
                    onUnlock = ::onUnlock,
                )
                AppGate.Ready -> VaultRoot(
                    repository = if (USE_FAKE) fakeRepository else repository,
                    // Card 2C item 2: the Settings Koofr status is the real SyncState text,
                    // never a hardcoded string.
                    settingsState = settingsState.copy(koofrStatus = liveSyncStatus.text),
                    settingsCallbacks = settingsCallbacks,
                    onCopyText = { label, value -> vaultClipboard.copySensitive(label, value) },
                    onOpenLink = {
                        // External host opens links; UI module never opens URLs by itself.
                    },
                    onCopyLink = { url -> vaultClipboard.copySensitive("link", url) },
                    onFill = {
                        // External host performs autofill.
                    },
                )
                is AppGate.NeedsLogin -> KoofrLoginPanel(
                    error = g.error,
                    onConnect = ::onConnect,
                )
                is AppGate.Working, is AppGate.Error -> GateText(
                    text = when (g) {
                        is AppGate.Working -> g.message
                        is AppGate.Error -> g.message
                        else -> ""
                    },
                )
            }
        }
    }

    /** Sync trigger: the app returned to the foreground (onStart, plan section 4 task 4). */
    override fun onStart() {
        super.onStart()
        syncController.onForeground()
    }

    /** Apply an [AppEvent] through the merged reducer; the only writer of the gate. */
    private fun dispatch(event: AppEvent) {
        gate.value = AppGates.reduce(gate.value, event)
    }

    /**
     * First-run login from [KoofrLoginPanel]'s password copy (card 2C item 3): submit,
     * check the app password against Koofr, store it, run ONE restore sync and join it,
     * then settle the gate from the disk. No retry loops (Koofr rate limits failed
     * attempts). The activity owns the array and zeroes it in a finally.
     */
    private fun onConnect(password: CharArray) {
        dispatch(AppEvent.LoginSubmitted)
        lifecycleScope.launch {
            // koofrLogin and the store take a String (fork parity, documented in
            // ARCHITECTURE.md as the UI-boundary limitation); this is the one copy made.
            val appPassword = String(password)
            try {
                val result = koofrLogin(appPassword)
                when (result) {
                    is KoofrLoginResult.Success -> {
                        credentialStore.save(appPassword, result.mountId)
                        // Working (restoring) came from LoginSubmitted above. One sync,
                        // joined, then the gate settles from the disk.
                        syncController.onLoggedIn().join()
                        settleRestore()
                    }
                    KoofrLoginResult.Unauthorized,
                    KoofrLoginResult.RateLimited,
                    KoofrLoginResult.Offline,
                    -> AppGateSync.loginEvent(result)?.let { dispatch(it) }
                }
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /**
     * After the restore sync: a vault file on disk means Locked; otherwise show why. A sync
     * that ended in an error or offline says so (fixed coordinator text); a clean sync with
     * nothing downloaded means the file is not on Koofr (D7).
     */
    private fun settleRestore() {
        if (vaultFile.exists()) {
            dispatch(AppEvent.RestoreDone)
            return
        }
        val state = syncController.coordinator.state.value
        val message = if (state is SyncState.Error || state is SyncState.Offline) {
            state.text
        } else {
            AppGateSync.restoreFailedMessage()
        }
        dispatch(AppEvent.RestoreFailed(message))
    }

    /**
     * "Change Koofr app password" (card 2C item 6), confirmed in Settings. Locks the
     * engine and wipes the entry list first (the app-gate obligation for CredentialsReset
     * from Ready), then clears the stored credentials and the sync base, drops any pending
     * debounced sync, and dispatches [AppEvent.CredentialsReset] (the gate goes to
     * NeedsLogin). The local vault file is NOT deleted: unlocking still works offline, and
     * after the new password is entered the login flow above re-plans from a cleared base.
     */
    private fun onKoofrResetPassword() {
        repository.lock()
        credentialStore.clear()
        syncStateStore.clearBase()
        syncController.cancelPending()
        syncStatus.value = SyncState.Offline("Not connected")
        dispatch(AppEvent.CredentialsReset)
    }

    /**
     * Unlock from [UnlockScreen]'s password copy. The activity owns the array and zeroes it
     * in a finally, come success, failure or exception.
     */
    private fun onUnlock(password: CharArray) {
        dispatch(AppEvent.UnlockStarted)
        lifecycleScope.launch {
            try {
                when (val result = repository.unlock(password)) {
                    VaultEngine.UnlockResult.Ok -> {
                        dispatch(AppEvent.UnlockSucceeded)
                        // Sync trigger: right after unlock (plan section 4 task 4). A merge
                        // that was deferred (D5) now plans as MergeThenUpload. The job is
                        // joined BEFORE refreshing, so a merge that just ran is in the file
                        // and the open database when the list is rebuilt — desktop changes
                        // appear immediately, not on the next unlock.
                        syncController.onUnlocked().join()
                        repository.refreshAfterSync()
                    }
                    VaultEngine.UnlockResult.WrongPassword ->
                        dispatch(AppEvent.UnlockFailed("Wrong password"))
                    is VaultEngine.UnlockResult.Failed ->
                        dispatch(AppEvent.UnlockFailed(result.message))
                }
            } finally {
                password.fill(0.toChar())
            }
            // app-gate.md obligation: the engine is open while the gate is not Ready (the user
            // hit Lock mid-unlock), so close it to keep engine and gate honest.
            if (gate.value != AppGate.Ready) {
                engine.lock()
            }
        }
    }

    /** Near-black full-screen text for Working/Error, in UnlockScreen's style. */
    @Composable
    private fun GateText(text: String) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(VaultColors.Background),
        ) {
            BasicText(
                text = text,
                style = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 15.sp,
                ),
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}
