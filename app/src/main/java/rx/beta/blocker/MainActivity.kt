package rx.beta.blocker

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rx.beta.blocker.engine.AegisImportMessages
import rx.beta.blocker.engine.AegisImporter
import rx.beta.blocker.engine.KdbxVaultRepository
import rx.beta.blocker.engine.VaultEngine
import rx.beta.blocker.engine.databaseLimits
import rx.beta.blocker.importer.AegisImport
import rx.beta.blocker.importer.AegisImportPlan
import rx.beta.blocker.importer.AegisImportPlanner
import rx.beta.blocker.importer.AegisParseResult
import rx.beta.blocker.importer.AegisRejection
import rx.beta.blocker.koofr.KoofrCredentialStore
import rx.beta.blocker.koofr.KoofrLoginResult
import rx.beta.blocker.koofr.koofrLogin
import androidx.fragment.app.FragmentActivity
import rx.beta.blocker.sync.EngineVaultMerger
import rx.beta.blocker.sync.FileLocalVaultStore
import rx.beta.blocker.sync.PrefsSyncStateStore
import rx.beta.blocker.sync.SyncController
import rx.beta.blocker.sync.SystemSyncClock
import rx.beta.blocker.unlock.ForegroundLock
import rx.beta.blocker.unlock.SettingsStore
import vault.ui.AppEvent
import vault.ui.AppGate
import vault.ui.AppGates
import vault.ui.ButtonStyle
import vault.ui.FakeVaultRepository
import vault.ui.KoofrLoginPanel
import vault.ui.LockTimeout
import vault.ui.PermissionStatusRow
import vault.ui.SettingsCallbacks
import vault.ui.SettingsUiState
import vault.ui.SyncState
import vault.ui.UnlockScreen
import vault.ui.VaultActionButton
import vault.ui.VaultClipboard
import vault.ui.VaultColors
import vault.ui.VaultDivider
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

// Phase 5B (plan section 7 task 1, D6): BiometricPrompt needs a FragmentActivity. This
// is a pure base-class swap: androidx.fragment.app.FragmentActivity extends
// androidx.activity.ComponentActivity, so setContent, enableEdgeToEdge,
// registerForActivityResult and lifecycleScope keep working unchanged (verified: nothing
// else in this file names the old base, and no member of ComponentActivity was overridden).
class MainActivity : FragmentActivity() {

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

    // --- Phase 5A: the lock timeout (plan section 7, task 5, D9, D22). ---

    /** The persisted settings (currently only the lock timeout, D9). */
    private val settingsStore by lazy { SettingsStore(applicationContext) }

    /**
     * When the app was last left with the vault open, on the monotonic
     * SystemClock.elapsedRealtime() clock. Null when the app was not left with the vault
     * open (a cold start, or it was left from a non-Ready gate), so a cold start never
     * asks for a password for a session that never opened anything.
     */
    private var leftAtElapsed: Long? = null

    /**
     * D22: set right before the app opens a system screen itself (the Aegis file picker),
     * consumed by the next [onStart], which skips the lock check once. A plain Home press
     * afterwards still locks normally.
     */
    private var skipNextLockCheck = false

    // --- Phase 4B: the Aegis import flow (plan section 6, task 4). ---

    /** The importer, built once on the real path (the fake path has no vault to import into). */
    private val aegisImporter: AegisImporter by lazy { AegisImporter(engine, repository) }

    /**
     * The import flow's UI state. Counts and fixed sentences only — never a secret,
     * issuer, account name or title (the card's rule), so showing it is always safe.
     * `null` means "no import flow open".
     */
    private val aegisImportUi = MutableStateFlow<AegisImportUiState?>(null)

    /** True while the apply runs: a second Import tap must not apply the plan twice. */
    private val aegisImportBusy = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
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
                        lockTimeout = settingsStore.lockTimeout.label,
                        lockTimeoutOptions = ForegroundLock.optionLabels(),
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
                        // Phase 5A (D9): the choice survives restarts; the UI state is
                        // seeded from the same store, so the chips agree with what is
                        // persisted.
                        settingsStore.lockTimeout = LockTimeout.fromLabel(option)
                        settingsState = settingsState.copy(lockTimeout = option)
                    },
                    onImportAegis = {
                        // Phase 4B (plan section 6, task 4): the Settings row opens the
                        // system file picker; the flow continues in onAegisFilePicked.
                        launchAegisPicker()
                    },
                )
            }

            val currentGate by gate.collectAsState()
            val liveSyncStatus by syncStatus.collectAsState()
            val importUi by aegisImportUi.collectAsState()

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

            // The Aegis import flow's overlay (Phase 4B): a confirm panel before applying
            // and a result line after. Counts and fixed sentences only. It must come AFTER
            // the gate screens: siblings in setContent stack in order, so a panel emitted
            // first would be drawn underneath the full-screen vault and never be seen.
            importUi?.let { state ->
                AegisImportPanel(
                    state = state,
                    busy = aegisImportBusy.collectAsState().value,
                    onImport = {
                        val confirm = state as? AegisImportUiState.Confirm ?: return@AegisImportPanel
                        onAegisImportConfirmed(confirm.plan, confirm.parseFailed)
                    },
                    onDismiss = { aegisImportUi.value = null },
                )
            }
        }
    }

    /**
     * Sync trigger: the app returned to the foreground (plan section 4 task 4). Also the
     * lock-timeout check (D9, Phase 5A): if the app was left with the vault open for
     * longer than the chosen timeout (or at all, for Immediate), lock BEFORE the vault
     * can be seen — the gate moves to Locked here, on the main thread, before the first
     * frame of the returned app, so the unlock screen is what shows.
     */
    override fun onStart() {
        super.onStart()
        syncController.onForeground()
        checkLockTimeout()
    }

    /**
     * Record when the app was left, but only when it was left with the vault open
     * ([AppGate.Ready]). Any other gate means the vault is already closed or was never
     * opened this session, so nothing to time (D9; [leftAtElapsed] stays null and the
     * next onStart never locks on a cold start).
     */
    override fun onStop() {
        super.onStop()
        if (gate.value == AppGate.Ready) {
            leftAtElapsed = SystemClock.elapsedRealtime()
        } else {
            leftAtElapsed = null
        }
    }

    /**
     * The D9 check, in this order:
     * 1. Read the timeout once (the store falls back to 5 min).
     * 2. Ask [ForegroundLock.shouldLock] (D22 skip consumed here, if set).
     * 3. ALWAYS reset [leftAtElapsed] and [skipNextLockCheck], whatever the answer, so a
     *    stale value can never lock or skip a second time.
     * 4. When it says lock and the gate is still Ready: [repository.lock] (the same path
     *    as the Lock button: the engine mutex, the emptied list, the eventual
     *    `lockEvents` emission) AND `dispatch(AppEvent.Lock)` immediately, so the first
     *    frame after returning is the unlock screen, never the vault.
     *
     * The later `lockEvents` emission from the repository's own lock path lands on an
     * already-Locked gate; `AppGates.reduce(Locked, Lock)` returns a fresh `Locked()`
     * (it can only clear a stale error line), so the double event is harmless — see the
     * report.
     */
    private fun checkLockTimeout() {
        val timeout = settingsStore.lockTimeout
        val left = leftAtElapsed
        val skip = skipNextLockCheck
        leftAtElapsed = null
        skipNextLockCheck = false
        if (ForegroundLock.shouldLock(timeout, left, SystemClock.elapsedRealtime(), skip)
            && gate.value == AppGate.Ready
        ) {
            repository.lock()
            dispatch(AppEvent.Lock)
        }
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

    // --- Phase 4B: the Aegis import flow (plan section 6, task 4). ---

    /**
     * Open the system picker for a plain Aegis JSON export. `application/json` first with
     * the any-type wildcard as a fallback (many providers type a `.json` file generically); no storage
     * permission is asked (OpenDocument needs none).
     */
    private fun launchAegisPicker() {
        aegisImportUi.value = null
        // D22: the app opens a system screen itself; the next onStart must not lock
        // (with Immediate the picker's round trip would otherwise close the vault and
        // the import would answer "Unlock the vault first").
        skipNextLockCheck = true
        aegisPickerLauncher.launch(arrayOf("application/json", "*/*"))
    }

    /**
     * A picked file. The vault must be open (Settings lives behind it, but the file may
     * have been picked mid-lock; the check is cheap). The file holds every secret, so it
     * is read straight into the parser inside [use] (never copied anywhere, never kept:
     * `parseStream` enforces the 5 MiB cap, D15, and the stream is closed before the
     * result is used). Rejections map to their fixed sentences.
     */
    private fun onAegisFilePicked(uri: Uri?) {
        if (uri == null) return // the picker was dismissed
        if (!engine.isOpen) {
            aegisImportUi.value = AegisImportUiState.Info(AegisImportMessages.LOCKED)
            return
        }
        lifecycleScope.launch {
            val parseResult = try {
                // Up to 5 MiB of reading and parsing: off the main thread.
                withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { stream ->
                        AegisImport.parseStream(stream)
                    } ?: AegisParseResult.Rejected(AegisRejection.UNSUPPORTED_FORMAT)
                }
            } catch (e: Exception) {
                null
            }
            val result = when (parseResult) {
                null -> AegisImportUiState.Info(AegisImportMessages.COULD_NOT_READ)
                is AegisParseResult.Rejected ->
                    AegisImportUiState.Info(AegisImportMessages.rejectionText(parseResult.reason))
                is AegisParseResult.Ok -> {
                    if (parseResult.accounts.isEmpty() && parseResult.failed == 0) {
                        // A valid export with no TOTP accounts at all: nothing to plan.
                        AegisImportUiState.Info("No TOTP accounts in that export")
                    } else {
                        val existing = aegisImporter.existingEntries()
                        if (existing == null) {
                            AegisImportUiState.Info(AegisImportMessages.LOCKED)
                        } else {
                            val plan = AegisImportPlanner.plan(parseResult.accounts, existing)
                            // The parse's own failed accounts join the plan's ambiguous count
                            // in the confirm line, so the owner sees every unattached account.
                            AegisImportUiState.Confirm(plan, parseResult.failed)
                        }
                    }
                }
            }
            aegisImportUi.value = result
        }
    }

    /**
     * "Import" on the confirm panel. Applies the plan (one engine write), then shows the
     * final counts including failed and refreshes the list (the importer's post-apply
     * hook already did the refresh and the debounced sync request). The busy guard:
     * a second tap while applying is ignored, exactly like the Phase 3 save lesson.
     */
    private fun onAegisImportConfirmed(plan: AegisImportPlan, parseFailed: Int) {
        if (aegisImportBusy.value) return
        aegisImportBusy.value = true
        lifecycleScope.launch {
            val state = try {
                val result = aegisImporter.apply(plan)
                AegisImportUiState.Info(
                    AegisImportMessages.resultText(
                        result.copy(failed = result.failed + parseFailed),
                    ),
                )
            } catch (e: Exception) {
                // Fixed text only (never e.message): the engine throws fixed text, and
                // the Phase 3 rule already kept the in-memory change inside the importer.
                AegisImportUiState.Info(AegisImportMessages.COULD_NOT_SAVE)
            } finally {
                aegisImportBusy.value = false
            }
            aegisImportUi.value = state
        }
    }

    /** The import flow's panel state: counts and fixed sentences only. */
    private sealed interface AegisImportUiState {
        /** A fixed sentence (a rejection reason, a result line, or "unlock first"). */
        data class Info(val text: String) : AegisImportUiState

        /** The plan plus the parse's failed count, awaiting the Import/Cancel decision. */
        data class Confirm(val plan: AegisImportPlan, val parseFailed: Int) : AegisImportUiState
    }

    /**
     * The Activity Result launcher. Registered before onStart (a `lazy` field is fine:
     * it is only touched after onCreate through the Settings row, and
     * `registerForActivityResult` must run during initialization — hence a field
     * initialized at construction, not a method).
     */
    private val aegisPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            onAegisFilePicked(uri)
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

    /**
     * The Aegis import overlay (Phase 4B, plan section 6 task 4): the app's flat panel
     * style (same shape as the edit/entry panels, no Material `AlertDialog`), shown over
     * whatever is behind it. Two shapes: [AegisImportUiState.Confirm] shows the plan's
     * counts with Cancel / Import; [AegisImportUiState.Info] shows one fixed sentence
     * with a single Close. Counts and fixed sentences only — never a secret, issuer,
     * account name or title (the card's rule). Import ignores taps while [busy] (the
     * Phase 3 duplicate-tap lesson).
     */
    @Composable
    private fun AegisImportPanel(
        state: AegisImportUiState,
        busy: Boolean,
        onImport: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        val panelShape = RoundedCornerShape(16.dp)
        val isConfirm = state is AegisImportUiState.Confirm
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(VaultColors.Scrim)
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .testTag("aegis_import_scrim"),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .background(VaultColors.Panel, panelShape)
                    .border(1.dp, VaultColors.Divider, panelShape)
                    .padding(16.dp)
                    .testTag("aegis_import_panel"),
            ) {
                BasicText(
                    text = if (isConfirm) "Import Aegis export" else "Aegis import",
                    style = TextStyle(
                        color = VaultColors.Text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Default,
                    ),
                )
                Spacer(modifier = Modifier.height(10.dp))
                VaultDivider()
                Spacer(modifier = Modifier.height(12.dp))
                BasicText(
                    text = when (val s = state) {
                        is AegisImportUiState.Confirm -> AegisImportMessages.confirmText(s.plan)
                        is AegisImportUiState.Info -> s.text
                    },
                    style = TextStyle(
                        color = VaultColors.Text,
                        fontSize = 14.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier.testTag("aegis_import_message"),
                )
                if (isConfirm) {
                    BasicText(
                        text = "The export stays on your device. Delete it afterwards.",
                        style = TextStyle(
                            color = VaultColors.TextSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                if (isConfirm) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        VaultActionButton(
                            label = "Cancel",
                            style = ButtonStyle.Secondary,
                            enabled = !busy,
                            onClick = onDismiss,
                            tag = "aegis_import_cancel",
                            modifier = Modifier.weight(1f),
                        )
                        VaultActionButton(
                            label = if (busy) "Importing..." else "Import",
                            style = ButtonStyle.Accent,
                            enabled = !busy,
                            onClick = onImport,
                            tag = "aegis_import_confirm",
                            modifier = Modifier.weight(1f),
                        )
                    }
                } else {
                    VaultActionButton(
                        label = "Close",
                        style = ButtonStyle.Secondary,
                        onClick = onDismiss,
                        tag = "aegis_import_close",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}
