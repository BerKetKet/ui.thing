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
import android.content.ActivityNotFoundException
import rx.beta.blocker.autofill.AutofillStatus
import rx.beta.blocker.rootsetup.RootAction
import rx.beta.blocker.rootsetup.RootActions
import rx.beta.blocker.rootsetup.RootResult
import rx.beta.blocker.rootsetup.RootShell
import rx.beta.blocker.rootsetup.RootStatus
import rx.beta.blocker.unlock.BiometricOffer
import rx.beta.blocker.unlock.BiometricVault
import rx.beta.blocker.unlock.ForegroundLock
import rx.beta.blocker.unlock.LockDiagnosticFormat
import rx.beta.blocker.unlock.LockDiagnostics
import rx.beta.blocker.unlock.SettingsStore
import vault.ui.AppEvent
import vault.ui.AppGate
import vault.ui.AppGates
import vault.ui.ButtonStyle
import vault.ui.EnableBiometricPanel
import vault.ui.FakeVaultRepository
import vault.ui.KoofrLoginPanel
import vault.ui.LockTimeout
import vault.ui.PermissionStatusRow
import vault.ui.RootRowState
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

/**
 * Phase 5B: the fixed sentences a biometric failure lands on. The gate collector uses
 * them to tell its own error-text Locked (which must NOT re-arm the auto prompt) from a
 * fresh entry into Locked (which must). Never an exception message.
 */
private val BIOMETRIC_FAILURE_TEXTS = setOf(
    "Fingerprint changed. Use your password.",
    "Fingerprint unlock is locked. Use your password.",
)

// Phase 5B (plan section 7 task 1, D6): BiometricPrompt needs a FragmentActivity. This
// is a pure base-class swap: androidx.fragment.app.FragmentActivity extends
// androidx.activity.ComponentActivity, so setContent, enableEdgeToEdge,
// registerForActivityResult and lifecycleScope keep working unchanged (verified: nothing
// else in this file names the old base, and no member of ComponentActivity was overridden).
class MainActivity : FragmentActivity() {

    private val vaultClipboard by lazy { VaultClipboard(applicationContext) }

    private val fakeRepository by lazy { FakeVaultRepository() }

    // Phase 6A: the engine, the sync parts and the repository now live in the process-wide
    // AppContainer (the autofill service must share the SAME engine). These are thin
    // getters so the rest of this file reads as before. D20: the remote path is still the
    // test file, set inside SyncController.
    private val container: AppContainer get() = (application as DigitalisApp).container
    private val vaultFile: File get() = container.vaultFile
    private val engine: VaultEngine get() = container.engine
    private val credentialStore: KoofrCredentialStore get() = container.credentialStore
    private val syncStateStore: PrefsSyncStateStore get() = container.syncStateStore
    private val syncController: SyncController get() = container.syncController
    private val syncStatus: MutableStateFlow<SyncState> get() = container.syncStatus
    private val repository: KdbxVaultRepository get() = container.repository

    /**
     * True when a Koofr app password is stored. A function, not a lazy value (card 2C): it
     * is re-read after a login saves credentials and after "Change Koofr app password"
     * clears them.
     */
    private fun hasStoredCredentials(): Boolean = credentialStore.load() != null

    /** The app's front door state, per the merged AppGate model. */
    private val gate = MutableStateFlow<AppGate>(AppGate.Locked())

    // --- Phase 5B: fingerprint unlock (plan section 7, D6, D21). ---

    /** The fingerprint-unlock vault: Keystore key, GCM blob in prefs("unlock"). */
    private val biometricVault: BiometricVault get() = container.biometricVault

    /** True between onStart and onStop; the auto prompt must not fire while stopped. */
    private var activityStarted = false

    /**
     * Auto-prompt guard: consumed once per fresh entry into AppGate.Locked, re-armed
     * only when the gate enters Locked from something other than Unlocking (the
     * fixed-failure-text round trip below passes through Unlocking, so it never
     * re-arms the prompt and cannot loop).
     */
    private var biometricAutoPromptDone = false

    /** True while a fingerprint unlock prompt is up, so two triggers can never stack two prompts. */
    private var biometricPromptShowing = false

    /** Settings row state, seeded from the vault and refreshed after every change. */
    private val biometricAvailableState = MutableStateFlow(false)
    private val biometricEnabledState = MutableStateFlow(false)

    /** The turn-on confirmation line under the Settings row (a fixed sentence). */
    private val biometricNoteState = MutableStateFlow<String?>(null)

    /** Phase 6B: whether Digitalis is the system's autofill service (Settings row). */
    private val autofillEnabledState = MutableStateFlow(false)

    /** Phase 6B: the fixed sentence when the device cannot open autofill settings. */
    private val autofillNoteState = MutableStateFlow<String?>(null)

    /**
     * Phase 6F: the "Root setup" rows. Empty means the section is hidden; the
     * host seeds it from RootStatus when Settings opens and refreshes it after
     * every check or fix (the grant re-reads need no root).
     */
    private val rootRowsState = MutableStateFlow<List<RootRowState>>(emptyList())

    /** Phase 6F: null before the first "Check root" tap; the answer afterwards. */
    private val rootKnownState = MutableStateFlow<Boolean?>(null)

    /**
     * Phase 6F: the fixed sentence next to the "Check root" row
     * (working/root present/root missing). Null hides it.
     */
    private val rootNoteState = MutableStateFlow<String?>(null)

    /**
     * Phase 6F: the id of the row whose fix is currently running, so a second
     * tap on the same row is ignored while `su` may be waiting on Magisk.
     */
    private val rootFixingId = MutableStateFlow<String?>(null)

    /** Phase 6C (D27): the lock diagnostic. One line, no secrets. */
    private val lockDiagnostics: LockDiagnostics by lazy { LockDiagnostics(applicationContext) }

    /** The Settings line built from [LockDiagnostics.summary]. */
    private val lockDiagnosticState = MutableStateFlow("")

    /**
     * Phase 6C (D27): when a lock path last recorded its reason, so the lockEvents
     * collector (which fires for EVERY lock, including the button's) does not
     * overwrite it. A lock event with no recent record is the Lock button's: the
     * button has no code path of its own here, its lock arrives only as this event.
     */
    @Volatile
    private var lastRecordedAt: Long = Long.MIN_VALUE

    /**
     * Record a lock reason once, stamp the time, refresh the line. The stamp (not a
     * flag) is what the collector checks: some recorded locks never emit a
     * lockEvents event (a direct engine close) or emit before the collector exists
     * (the AppStart close in onCreate), and a flag would then stay set and swallow
     * the next real Lock-button record.
     */
    private fun recordLock(reason: LockDiagnosticFormat.Reason) {
        lastRecordedAt = SystemClock.elapsedRealtime()
        lockDiagnostics.record(reason)
        lockDiagnosticState.value = lockDiagnostics.summary()
    }

    /** The one-time-offer panel's visibility (D21). */
    private val showBiometricOffer = MutableStateFlow(false)

    /**
     * D21: the single password copy behind the offer panel. Lives ONLY in this field,
     * only while the panel is showing, and is zeroed and nulled on Enable, Not now,
     * any lock, and onStop. Never anywhere else, never a String.
     */
    private var pendingEnrollPassword: CharArray? = null

    // --- Phase 5A: the lock timeout (plan section 7, task 5, D9, D22). ---

    /** The persisted settings (currently only the lock timeout, D9). */
    private val settingsStore: SettingsStore get() = container.settingsStore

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

        // Phase 6C (D27): the process-start half of the diagnostic line. Recorded even
        // when no lock ever happens, so a process kill shows up as a start time newer
        // than the last unlock. First call in this process also clears any record
        // left by a dead one.
        lockDiagnostics.recordProcessStart()
        lockDiagnosticState.value = lockDiagnostics.summary()
        // Phase 6C (D27): AutoLocker records Timer/Immediate itself; the hook maps
        // its reason word into the closed enum. Assigned once here; the autofill
        // service's arms flow through the same AutoLocker instance.
        container.autoLocker.onLockFired = { reasonWord ->
            val reason = when (reasonWord) {
                "Immediate" -> LockDiagnosticFormat.Reason.Immediate
                else -> LockDiagnosticFormat.Reason.Timer
            }
            recordLock(reason)
        }
        // Phase 6A (D23): an autofill unlock can leave the engine open with no activity. This
        // activity always starts Locked (as it did when it owned a fresh engine), so close it:
        // the owner unlocks here the normal way.
        // Owner decision (after 6D): an open vault stays open until its own lock timeout, so
        // opening the app right after an autofill unlock ADOPTS the open engine instead of
        // closing it: no second fingerprint prompt while the idle timer has not fired. The
        // gate walks Locked -> Unlocking -> Ready (the only legal route), and the entry list
        // is rebuilt from the open database.
        if (!USE_FAKE && engine.isOpen && gate.value is AppGate.Locked) {
            dispatch(AppEvent.UnlockStarted)
            dispatch(AppEvent.UnlockSucceeded)
            lifecycleScope.launch { repository.refreshAfterSync() }
        }

        // Phase 5B: seed the Settings row from the vault (no prompt, just checks).
        biometricAvailableState.value = biometricVault.isAvailable()
        biometricEnabledState.value = biometricVault.isEnabled()
        // Phase 6B: seed the autofill row the same way.
        autofillEnabledState.value = AutofillStatus.isEnabled(this)
        // Phase 6F: seed the "Root setup" rows the same honest way — grant
        // checks only, NO root call (the first `su` may only happen from a tap).
        refreshRootRows()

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
        // Phase 5B: a lock also ends any pending biometric offer (D21: the password
        // copy is held only while the offer panel is showing).
        lifecycleScope.launch {
            repository.lockEvents.collect {
                // Phase 6C (D27): the Lock button's own lock has no other code path —
                // it arrives only as this event — so when no reason was recorded just
                // before (a timeout, the timer or a settings action recorded theirs
                // ahead of their repository.lock() call), this lock is the button's.
                val recent = SystemClock.elapsedRealtime() - lastRecordedAt < 2_000L
                if (!recent) {
                    lockDiagnostics.record(LockDiagnosticFormat.Reason.Button)
                }
                lockDiagnosticState.value = lockDiagnostics.summary()
                clearPendingEnrollPassword()
                dispatch(AppEvent.Lock)
            }
        }

        // Phase 5B: the auto fingerprint prompt, exactly once per fresh entry into
        // AppGate.Locked. Re-armed only on a fresh entry (from anything but Unlocking,
        // so a failed attempt's own UnlockStarted/UnlockFailed round trip cannot re-arm
        // it), skipped while the activity is stopped or biometrics are not enabled.
        lifecycleScope.launch {
            var previous: AppGate? = null
            gate.collect { g ->
                val cameFromUnlocking = previous is AppGate.Unlocking
                previous = g
                if (g is AppGate.Locked && !cameFromUnlocking) {
                    // A fresh entry into Locked re-arms the once-per-entry auto prompt —
                    // EXCEPT when this Locked is the fixed-text landing of a biometric
                    // failure: the UnlockStarted/UnlockFailed pair is dispatched
                    // synchronously and StateFlow conflation can show the collector a
                    // direct Locked-to-Locked jump (Unlocking never observed), which
                    // would otherwise re-arm the guard and re-fire the prompt forever.
                    // The error text is the marker that this Locked is ours.
                    if (g.error !in BIOMETRIC_FAILURE_TEXTS) {
                        biometricAutoPromptDone = false
                    }
                }
                if (g !is AppGate.Ready) {
                    // Leaving Ready (Lock, CredentialsReset) ends any pending offer.
                    clearPendingEnrollPassword()
                }
                if (g is AppGate.Locked) maybeAutoPromptBiometrics()
            }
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
                            // Phase 6B: the "autofill" placeholder row is gone; the
                            // real "Autofill service" row above reports live status.
                            PermissionStatusRow("sms", "SMS verification codes", "Not granted"),
                            PermissionStatusRow("notifications", "Notifications", "Not granted"),
                        ),
                        lockTimeout = settingsStore.lockTimeout.label,
                        lockTimeoutOptions = ForegroundLock.optionLabels(),
                        biometricAvailable = biometricAvailableState.value,
                        biometricEnabled = biometricEnabledState.value,
                        autofillEnabled = autofillEnabledState.value,
                        autofillNote = autofillNoteState.value,
                        lockDiagnostic = lockDiagnosticState.value,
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
                    onToggleBiometrics = {
                        // Phase 5B (D21): the row never asks for a password.
                        onToggleBiometrics()
                        // The subtitle depends on the vault, not the local state, so it
                        // follows the flows after every change.
                    },
                    onOpenAutofillSettings = {
                        // Phase 6B: the system's choose-provider screen. Some devices
                        // (and some work profiles) have none: a fixed sentence, never a
                        // crash, never the exception text.
                        try {
                            startActivity(AutofillStatus.requestIntent(this@MainActivity))
                        } catch (e: ActivityNotFoundException) {
                            autofillNoteState.value = getString(R.string.autofill_cannot_open_settings)
                        }
                    },
                    onRootAction = { id ->
                        // Phase 6F: the row id is one of RootAction's ids (never
                        // free text); the fix runs only from this tap.
                        onRootAction(id)
                    },
                    onCheckRoot = {
                        // Phase 6F: `su -c id` only from this tap, never automatically.
                        onCheckRoot()
                    },
                )
            }

            val currentGate by gate.collectAsState()
            val liveSyncStatus by syncStatus.collectAsState()
            val importUi by aegisImportUi.collectAsState()

            when (val g = currentGate) {
                is AppGate.Locked, AppGate.Unlocking -> UnlockScreen(
                    gate = g,
                    // ::onUnlock has the full arity (two parameters) and would not match
                    // the (CharArray) -> Unit slot once fromBiometric was added; the
                    // lambda forwards to the defaulted parameter.
                    onUnlock = { password -> onUnlock(password) },
                    biometricAvailable = biometricAvailableState.collectAsState().value &&
                        biometricEnabledState.collectAsState().value,
                    onUseBiometrics = { maybeAutoPromptBiometrics(force = true) },
                )
                AppGate.Ready -> VaultRoot(
                    repository = if (USE_FAKE) fakeRepository else repository,
                    // Card 2C item 2: the Settings Koofr status is the real SyncState text,
                    // never a hardcoded string.
                    settingsState = settingsState.copy(
                        koofrStatus = liveSyncStatus.text,
                        biometricAvailable = biometricAvailableState.collectAsState().value,
                        biometricEnabled = biometricEnabledState.collectAsState().value,
                        biometricNote = biometricNoteState.collectAsState().value,
                        autofillEnabled = autofillEnabledState.collectAsState().value,
                        autofillNote = autofillNoteState.collectAsState().value,
                        lockDiagnostic = lockDiagnosticState.collectAsState().value,
                        rootRows = rootRowsState.collectAsState().value,
                        rootNote = rootNoteState.collectAsState().value,
                    ),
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

            // The Phase 5B one-time offer (D21), emitted AFTER the gate screens for the
            // same z-order reason as the Aegis panel below (the Phase 4B lesson):
            // siblings in setContent stack in order, so a panel emitted first would be
            // drawn underneath the full-screen vault and never be seen. It shows only
            // over Ready (the offer is made right after a password unlock), and while
            // it is showing the activity holds the single pending password copy.
            if (showBiometricOffer.collectAsState().value) {
                EnableBiometricPanel(
                    onEnable = { onBiometricEnable() },
                    onNotNow = { onBiometricNotNow() },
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
        activityStarted = true
        // Phase 6A (D23): a screen is in front again, so the idle timer stands down.
        container.autoLocker.foreground = true
        container.autoLocker.disarm()
        syncController.onForeground()
        checkLockTimeout()
        // Phase 6B: the owner may just have come back from the system's
        // choose-autofill-service screen, so re-read the answer.
        autofillEnabledState.value = AutofillStatus.isEnabled(this)
        // Phase 6F: the same for the root-setup rows (grants may have changed
        // in the system's screens). Grant checks only; still no root call.
        refreshRootRows()
        // Phase 5B: the auto fingerprint prompt. The gate collector may have seen
        // AppGate.Locked while the activity was still stopped (cold start: the
        // collector replays the current gate during onCreate) and correctly skipped;
        // this is the first moment a BiometricPrompt may legally be shown.
        maybeAutoPromptBiometrics()
    }

    /**
     * Record when the app was left, but only when it was left with the vault open
     * ([AppGate.Ready]). Any other gate means the vault is already closed or was never
     * opened this session, so nothing to time (D9; [leftAtElapsed] stays null and the
     * next onStart never locks on a cold start).
     */
    override fun onStop() {
        super.onStop()
        activityStarted = false
        // Phase 5B (D21): the pending enroll password lives only while the offer panel
        // is showing and the activity is started. Leaving the app ends the offer.
        clearPendingEnrollPassword()
        if (gate.value == AppGate.Ready) {
            leftAtElapsed = SystemClock.elapsedRealtime()
        } else {
            leftAtElapsed = null
        }
        // Phase 6A (D23): close the vault after the timeout even if nobody comes back to
        // the app (Immediate: right away). Not for the Aegis picker round trip (D22): the
        // picker is our own screen and the import needs the vault open.
        container.autoLocker.foreground = false
        if (gate.value == AppGate.Ready && !skipNextLockCheck) {
            container.autoLocker.arm(settingsStore.lockTimeout)
        }
    }

    // --- Phase 5B helpers (plan section 7, tasks 2 to 4, D6, D21). ---

    /** Zero and null the pending enroll password copy (D21). Safe to call repeatedly. */
    private fun clearPendingEnrollPassword() {
        pendingEnrollPassword?.fill('\u0000')
        pendingEnrollPassword = null
        showBiometricOffer.value = false
    }

    /** Re-read the vault into the Settings row state. */
    private fun refreshBiometricSettings() {
        biometricAvailableState.value = biometricVault.isAvailable()
        biometricEnabledState.value = biometricVault.isEnabled()
    }

    /**
     * The fingerprint prompt, shared by the auto prompt and the Unlock screen's glyph
     * button. [force] (the glyph button) bypasses the once-per-entry guard: after a
     * cancel the guard is consumed, but an explicit tap must still work. The auto call
     * is at most once per fresh entry into AppGate.Locked, never while the activity is
     * stopped, never when the vault is not enabled, and never again after a cancel or
     * failure (the guard is consumed; the password field is right there).
     */
    private fun maybeAutoPromptBiometrics(force: Boolean = false) {
        if (!activityStarted) return
        if (biometricPromptShowing) return
        if (gate.value !is AppGate.Locked) return
        if (!force && biometricAutoPromptDone) return
        if (biometricVault.isEnabled()) {
            biometricAutoPromptDone = true
        } else {
            return
        }
        biometricPromptShowing = true
        biometricVault.unlock(this) { outcome ->
            biometricPromptShowing = false
            when (outcome) {
                is BiometricVault.UnlockOutcome.Password ->
                    // The decrypted copy goes straight to the normal unlock path, which
                    // owns it, zeroes it in its finally, and never stores it.
                    onUnlock(outcome.chars, fromBiometric = true)
                BiometricVault.UnlockOutcome.Cancelled -> Unit // the password field is right there
                BiometricVault.UnlockOutcome.Invalidated -> {
                    // A new fingerprint was enrolled; the key and blob were wiped by
                    // unlock() itself, so re-arm the offer for after the next password
                    // unlock and say what happened in fixed text.
                    biometricVault.clearDeclined()
                    refreshBiometricSettings()
                    dispatch(AppEvent.UnlockStarted)
                    dispatch(AppEvent.UnlockFailed("Fingerprint changed. Use your password."))
                }
                BiometricVault.UnlockOutcome.Failed -> {
                    refreshBiometricSettings()
                    dispatch(AppEvent.UnlockStarted)
                    dispatch(AppEvent.UnlockFailed("Fingerprint unlock is locked. Use your password."))
                }
            }
        }
    }

    /** "Enable" on the offer panel (D21): encrypt the pending copy, then it is gone. */
    private fun onBiometricEnable() {
        val pending = pendingEnrollPassword
        if (pending == null) {
            showBiometricOffer.value = false
            return
        }
        // The vault gets its OWN copy and the pending one is spent at once: pressing Home
        // while the system prompt is up zeroes the pending copy (onStop), and a late
        // success callback must never encrypt zeros. This copy is zeroed in the callback,
        // which the prompt always reaches (success, error or cancel).
        val copy = pending.copyOf()
        clearPendingEnrollPassword()
        biometricVault.enable(this, copy) { result ->
            copy.fill('\u0000')
            refreshBiometricSettings()
            when (result) {
                BiometricVault.EnableResult.Failed ->
                    biometricNoteState.value = "Fingerprint unlock could not be enabled."
                // Cancelling the prompt is not "Not now": the offer can come back
                // after the next password unlock; nothing is remembered either way.
                BiometricVault.EnableResult.Cancelled, BiometricVault.EnableResult.Enabled -> Unit
            }
        }
    }

    /** "Not now" on the offer panel (D21): remembered across restarts. */
    private fun onBiometricNotNow() {
        biometricVault.setDeclined(true)
        clearPendingEnrollPassword()
    }

    /** The Settings row tap (D21): never asks for a password. */
    private fun onToggleBiometrics() {
        if (biometricEnabledState.value) {
            // Turning OFF (D21): wipe key and blob; the offer can come back later.
            biometricVault.wipe()
            biometricVault.setDeclined(false)
            biometricNoteState.value = null
        } else {
            // Turning ON (D21): the row never asks for a password; it only re-arms the
            // one-time offer, so it appears after the next password unlock.
            biometricVault.clearDeclined()
            biometricNoteState.value = "You will be asked after your next password unlock."
        }
        refreshBiometricSettings()
    }

    /**
     * Phase 6F: rebuild the "Root setup" rows from the real grants (no root
     * needed, no prompt possible). Called when Settings opens, on return from
     * a system screen (onStart) and after every check or fix. The sentences
     * are fixed (RootActions.statusLine); nothing variable can enter a row.
     */
    private fun refreshRootRows() {
        val rootKnown = rootKnownState.value
        rootRowsState.value = RootAction.entries.map { action ->
            val granted = RootStatus.grantedFor(this, action)
            RootRowState(
                id = action.id,
                title = RootActions.titleFor(action),
                status = RootActions.statusLine(granted, rootKnown),
                canFix = !granted,
            )
        }
    }

    /**
     * Phase 6F: the "Check root" tap. `su -c id` runs ONLY here (the first
     * call shows Magisk's own prompt, which is expected from a tap). The
     * answer becomes one fixed sentence and re-skins the rows; rootKnown is
     * remembered so the other rows can say "needs root" honestly.
     */
    private fun onCheckRoot() {
        if (rootNoteState.value == "Working...") return
        rootNoteState.value = "Working..."
        lifecycleScope.launch {
            val hasRoot = RootShell.hasRoot()
            rootKnownState.value = hasRoot
            rootNoteState.value = if (hasRoot) "Root present" else "Needs root"
            refreshRootRows()
        }
    }

    /**
     * Phase 6F: a fix tap on one row. The id is one of the [RootAction] ids
     * (the UI passes only row ids, never free text); the command list comes
     * from RootActions.commandFor, so this is the ONLY text that reaches `su`.
     * While it runs, the row says the fixed sentence "Working..."; afterwards
     * the grant is re-read (no root) and the row speaks for itself. A
     * rootMissing result (no `su`, or Magisk denied) shows "Needs root". No
     * command output, exit code or exception text ever reaches the UI.
     */
    private fun onRootAction(id: String) {
        val action = RootAction.entries.firstOrNull { it.id == id } ?: return
        if (rootFixingId.value != null) return
        rootFixingId.value = id
        updateRootRow(id) { it.copy(status = "Working...") }
        lifecycleScope.launch {
            val result: RootResult = try {
                RootShell.run(RootActions.commandFor(action, packageName))
            } catch (_: IllegalArgumentException) {
                RootResult(ok = false, rootMissing = true)
            }
            if (result.rootMissing) rootKnownState.value = false
            rootFixingId.value = null
            // The honest re-read: the grant checks need no root and run on the
            // main thread immediately (they are local framework calls).
            refreshRootRows()
            if (result.rootMissing) {
                updateRootRow(id) { it.copy(status = "Needs root") }
            }
        }
    }

    /** Phase 6F: rewrite one row (by id) in place, leaving the others untouched. */
    private fun updateRootRow(id: String, transform: (RootRowState) -> RootRowState) {
        rootRowsState.value = rootRowsState.value.map { row ->
            if (row.id == id) transform(row) else row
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
            // Phase 6C (D27): the app was left and came back after the timeout.
            recordLock(LockDiagnosticFormat.Reason.ReturnedAfterTimeout)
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
        // Phase 6C (D27): a settings action closed the vault.
        recordLock(LockDiagnosticFormat.Reason.Button)
        repository.lock()
        credentialStore.clear()
        syncStateStore.clearBase()
        syncController.cancelPending()
        syncStatus.value = SyncState.Offline("Not connected")
        dispatch(AppEvent.CredentialsReset)
    }

    /**
     * Unlock from [UnlockScreen]'s password copy, or from a fingerprint decrypt
     * ([fromBiometric], Phase 5B). The activity owns the array and zeroes it in a
     * finally, come success, failure or exception.
     */
    private fun onUnlock(password: CharArray, fromBiometric: Boolean = false) {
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
                        // Phase 5B (D21): after a PASSWORD unlock only, offer fingerprint
                        // enrollment once. The single copy of the password lives in
                        // [pendingEnrollPassword], only while the panel is showing.
                        if (!fromBiometric && BiometricOffer.shouldOffer(
                                available = biometricVault.isAvailable(),
                                enabled = biometricVault.isEnabled(),
                                declined = biometricVault.isDeclined(),
                            )
                        ) {
                            pendingEnrollPassword = password.copyOf()
                            showBiometricOffer.value = true
                        }
                    }
                    VaultEngine.UnlockResult.WrongPassword ->
                        if (fromBiometric) {
                            // The stored ciphertext is stale (the vault password was
                            // changed elsewhere). Wipe it and say so in fixed text.
                            biometricVault.wipe()
                            refreshBiometricSettings()
                            dispatch(
                                AppEvent.UnlockFailed("Fingerprint unlock was reset. Use your password."),
                            )
                        } else {
                            dispatch(AppEvent.UnlockFailed("Wrong password"))
                        }
                    is VaultEngine.UnlockResult.Failed ->
                        dispatch(AppEvent.UnlockFailed(result.message))
                }
            } finally {
                password.fill(0.toChar())
            }
            // app-gate.md obligation: the engine is open while the gate is not Ready (the user
            // hit Lock mid-unlock), so close it to keep engine and gate honest.
            // Phase 6C (D27): a direct engine close with no path of its own — the
            // reason is genuinely not known here, which is exactly what Unknown is for.
            if (gate.value != AppGate.Ready) {
                recordLock(LockDiagnosticFormat.Reason.Unknown)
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
