package rx.beta.blocker.autofill

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import rx.beta.blocker.DigitalisApp
import rx.beta.blocker.R
import rx.beta.blocker.engine.VaultEngine
import rx.beta.blocker.unlock.BiometricVault

/**
 * Phase 6B (D25): the authentication screen behind the "Digitalis is locked. Tap to
 * unlock" row. Launched by the framework's authentication IntentSender with the fill
 * target and the two field ids in its intent extras.
 *
 * Not a copy of MainActivity's whole gate: three tiny local StateFlows (busy, panel
 * visible, error line), driven by the same outcome mapping as MainActivity.onUnlock
 * (Ok -> fill; WrongPassword -> "Wrong password" and stay on the panel; a stale
 * biometric blob on WrongPassword is wiped with the same fixed text; Failed -> its
 * fixed message). On unlock the activity re-runs the matching for the CARRIED target
 * (never a re-walk of some other screen), builds the datasets, and hands the
 * FillResponse back through AutofillManager.EXTRA_AUTHENTICATION_RESULT.
 *
 * Manifest: taskAffinity="" (launching this must never pull the vault task to the
 * front), excludeFromRecents, not exported. The activity never sets
 * autoLocker.foreground: only MainActivity does (D23), so a fill's unlock is armed
 * for the idle lock when this activity finishes.
 */
class AutofillAuthActivity : FragmentActivity() {

    /** The target of the fill that asked for authentication, carried by the intent. */
    private var target: FillTarget? = null

    /** The fields to fill, carried as AutofillId parcelables. */
    private var usernameId: android.view.autofill.AutofillId? = null
    private var passwordId: android.view.autofill.AutofillId? = null

    /**
     * D26: the tiny local state. `null` error + not busy + panel hidden = the
     * fully-transparent state (the fingerprint prompt is up, or an unlock is
     * running); a non-null error or a cancelled prompt shows the small panel.
     */
    private val unlocking = MutableStateFlow(false)
    private val panelVisible = MutableStateFlow(false)
    private val lockError = MutableStateFlow<String?>(null)

    /** True while the fingerprint prompt is up, so two triggers never stack. */
    private var biometricPromptShowing = false

    /** True after a fill has been handed back, so back/finish cannot fill twice. */
    private var answered = false

    private val container get() = (application as DigitalisApp).container

    private val autofillVault: AutofillVault by lazy { AutofillVault(container) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )

        // The typed form is API 33+; the deprecated untyped one is the only form below
        // 33, and both devices (13 and 16) have it. Suppress rather than branch.
        @Suppress("DEPRECATION")
        fun idExtra(name: String): android.view.autofill.AutofillId? =
            intent.getParcelableExtra(name)

        usernameId = idExtra(EXTRA_USERNAME_ID)
        passwordId = idExtra(EXTRA_PASSWORD_ID)
        target = FillTarget(
            packageName = intent.getStringExtra(EXTRA_PACKAGE),
            webDomain = intent.getStringExtra(EXTRA_WEB_DOMAIN),
            webScheme = intent.getStringExtra(EXTRA_WEB_SCHEME),
        )
        if ((usernameId == null && passwordId == null) || target == null) {
            // A malformed launch (not from our IntentSender): nothing to fill. Either id
            // may be null (password-only screens, 6C username-only fills), never both.
            finishCanceled()
            return
        }

        // Back must answer canceled, never a fill. OnBackPressedCallback is the
        // non-deprecated form on API 33+ (the old override still works, but the
        // callback avoids the deprecation warning on a 33+ build).
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                finishCanceled()
            }
        })

        setContent {
            val busy by unlocking.collectAsState()
            val panel by panelVisible.collectAsState()
            val error by lockError.collectAsState()
            // D26: while no panel is showing, the activity draws NOTHING — fully
            // transparent, the page being logged into stays visible and the only
            // thing over it is the system fingerprint dialog. The small bottom panel
            // appears only on cancel, failure, or no biometrics.
            if (panel) {
                AutofillUnlockPanel(
                    busy = busy,
                    biometricAvailable = container.biometricVault.isAvailable() &&
                        container.biometricVault.isEnabled(),
                    lockError = error,
                    onUnlock = { password -> onUnlock(password) },
                    onUseBiometrics = { maybePromptBiometrics(force = true) },
                    onCancel = { finishCanceled() },
                )
            }
        }

        if (container.engine.isOpen) {
            // Already open (an autofill unlock raced a manual one): fill at once.
            fillAndFinish()
        } else if (container.biometricVault.isEnabled()) {
            // D26: the fingerprint prompt once, automatically, with NOTHING drawn
            // behind it but the page. Cancel or failure swaps in the small panel.
            maybePromptBiometrics(force = false)
        } else {
            // No biometrics: straight to the small panel.
            panelVisible.value = true
        }
    }



    /**
     * Unlock from the panel's password field or the fingerprint, with MainActivity's
     * mapping. Phase 6C (D26): NO `syncController.onUnlocked()` any more — the fill
     * must never wait on, or start, a sync; a running merge holds the engine lock and
     * would block this very read. Sync still happens when the app opens and after
     * saves, as before.
     */
    private fun onUnlock(password: CharArray, fromBiometric: Boolean = false) {
        unlocking.value = true
        lifecycleScope.launch {
            try {
                when (val result = container.repository.unlock(password)) {
                    VaultEngine.UnlockResult.Ok -> fillAndFinish()
                    VaultEngine.UnlockResult.WrongPassword -> {
                        if (fromBiometric) {
                            // The stored ciphertext is stale: same fixed text as
                            // MainActivity, and the blob is wiped for the same reason.
                            container.biometricVault.wipe()
                            lockError.value = "Fingerprint unlock was reset. Use your password."
                        } else {
                            lockError.value = "Wrong password"
                        }
                    }
                    is VaultEngine.UnlockResult.Failed ->
                        lockError.value = result.message
                }
            } finally {
                password.fill('\u0000')
                unlocking.value = false
            }
        }
    }

    /**
     * The automatic fingerprint prompt (once) or the glyph button (forced). D26: a
     * cancel or failure no longer leaves a full Digitalis screen — it swaps in the
     * small bottom panel over the still-visible page.
     */
    private fun maybePromptBiometrics(force: Boolean) {
        if (biometricPromptShowing) return
        biometricPromptShowing = true
        container.biometricVault.unlock(this) { outcome ->
            biometricPromptShowing = false
            when (outcome) {
                is BiometricVault.UnlockOutcome.Password ->
                    onUnlock(outcome.chars, fromBiometric = true)
                // Cancel: the owner stays on the page, with the small panel to type
                // into if that was a tap-miss rather than a choice.
                BiometricVault.UnlockOutcome.Cancelled -> panelVisible.value = true
                BiometricVault.UnlockOutcome.Invalidated -> {
                    lockError.value = "Fingerprint changed. Use your password."
                    panelVisible.value = true
                }
                BiometricVault.UnlockOutcome.Failed -> {
                    lockError.value = "Fingerprint unlock is locked. Use your password."
                    panelVisible.value = true
                }
            }
        }
    }

    /**
     * Re-run the matching for the carried target, build the datasets, hand the
     * FillResponse back, and finish. No match: the fixed sentence, canceled, finish.
     * After a SUCCESSFUL fill, arm the idle lock (D23): this activity must not set
     * autoLocker.foreground (only MainActivity does), so the arm is real.
     *
     * Dataset.Builder.setValue is the API 26+ form; the setField replacement is API
     * 33 only and minSdk is 28 (D24), so setValue is the only cross-device form.
     */
    @Suppress("DEPRECATION")
    private fun fillAndFinish() {
        if (answered) return
        answered = true
        val target = this.target
        if (target == null) {
            finishCanceled()
            return
        }
        val flowKey = flowKey(target)
        lifecycleScope.launch {
            val entries = try {
                autofillVault.urlEntries()
            } catch (e: Exception) {
                null
            }
            // Phase 6C: the same preferred-first ordering as the service, so the
            // second page of a login flow offers the chosen entry first here too.
            val matches = entries
                ?.let { EntryMatcher.pickMatches(target, it) }
                ?.let { EntryMatcher.orderWithPreferred(it, AutofillFlow.memory.recall(flowKey)) }
                .orEmpty()
            if (matches.isEmpty()) {
                Toast.makeText(
                    applicationContext,
                    getText(R.string.autofill_no_match),
                    Toast.LENGTH_SHORT,
                ).show()
                finishCanceled()
                return@launch
            }
            val builder = FillResponse.Builder()
            for (entry in matches) {
                val credentials = try {
                    autofillVault.credentials(entry.id)
                } catch (e: Exception) {
                    null
                } ?: continue
                // The dropdown row: title and username. NEVER the password.
                val presentation = android.widget.RemoteViews(packageName, R.layout.autofill_item)
                presentation.setTextViewText(R.id.autofill_item_title, entry.title)
                presentation.setTextViewText(R.id.autofill_item_username, entry.username)
                val dataset = Dataset.Builder(presentation)
                // Phase 6C: the dataset id lets a later DATASET_SELECTED event promote
                // this entry on the next page of the same site.
                dataset.setId(entry.id)
                usernameId?.let {
                    dataset.setValue(it, android.view.autofill.AutofillValue.forText(credentials.username))
                }
                // Username-only (Phase 6C): a null password id fills only the username.
                val passwordId = this@AutofillAuthActivity.passwordId
                if (passwordId != null) {
                    val passwordText = String(credentials.password)
                    credentials.password.fill('\u0000')
                    dataset.setValue(passwordId, android.view.autofill.AutofillValue.forText(passwordText))
                }
                builder.addDataset(dataset.build())
            }
            // D23: a fill counts as a use. The activity is finishing and never set
            // foreground, so this arms the real idle lock.
            container.autoLocker.arm(container.settingsStore.lockTimeout)
            val intent = Intent().putExtra(
                android.view.autofill.AutofillManager.EXTRA_AUTHENTICATION_RESULT,
                builder.build(),
            )
            setResult(Activity.RESULT_OK, intent)
            finish()
        }
    }

    /**
     * The flow-memory key for a target (Phase 6C), the same rule as the service's:
     * the web domain (lowercase, `www.` stripped) or the package name. Keys only.
     */
    private fun flowKey(target: FillTarget): String =
        if (!target.webDomain.isNullOrBlank()) {
            var key = target.webDomain.trim().lowercase()
            if (key.startsWith("www.")) key = key.drop(4)
            key
        } else {
            target.packageName.orEmpty()
        }

    /** The safe non-answer: canceled, so the framework fills nothing. */
    private fun finishCanceled() {
        answered = true
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    companion object {
        const val EXTRA_PACKAGE = "rx.beta.blocker.autofill.PACKAGE"
        const val EXTRA_WEB_DOMAIN = "rx.beta.blocker.autofill.WEB_DOMAIN"
        const val EXTRA_WEB_SCHEME = "rx.beta.blocker.autofill.WEB_SCHEME"
        const val EXTRA_USERNAME_ID = "rx.beta.blocker.autofill.USERNAME_ID"
        const val EXTRA_PASSWORD_ID = "rx.beta.blocker.autofill.PASSWORD_ID"
    }

}
