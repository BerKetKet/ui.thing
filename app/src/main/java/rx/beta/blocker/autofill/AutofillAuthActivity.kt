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
import kotlinx.coroutines.launch
import rx.beta.blocker.DigitalisApp
import rx.beta.blocker.R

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
     * Phase 6E: the one-time-code box of a two-factor page, carried the same way.
     * When it is the ONLY id the launch is an OTP fill (the code case below).
     */
    private var otpId: android.view.autofill.AutofillId? = null

    /**
     * D26 + 6D: the unlock flow shared with the save activity (extracted verbatim
     * from this class; the behavior is unchanged). `null` error + not busy + panel
     * hidden = the fully-transparent state.
     */
    private val unlockFlow = AutofillUnlockFlow(this)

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
        otpId = idExtra(EXTRA_OTP_ID)
        target = FillTarget(
            packageName = intent.getStringExtra(EXTRA_PACKAGE),
            webDomain = intent.getStringExtra(EXTRA_WEB_DOMAIN),
            webScheme = intent.getStringExtra(EXTRA_WEB_SCHEME),
        )
        if ((usernameId == null && passwordId == null && otpId == null) || target == null) {
            // A malformed launch (not from our IntentSender): nothing to fill. Either id
            // may be null (password-only screens, 6C username-only fills, 6E OTP-only
            // fills), never all three.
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
            val busy by unlockFlow.unlocking.collectAsState()
            val panel by unlockFlow.panelVisible.collectAsState()
            val error by unlockFlow.lockError.collectAsState()
            // D26: while no panel is showing, the activity draws NOTHING — fully
            // transparent, the page being logged into stays visible and the only
            // thing over it is the system fingerprint dialog. The small bottom panel
            // appears only on cancel, failure, or no biometrics.
            if (panel) {
                AutofillUnlockPanel(
                    busy = busy,
                    biometricAvailable = unlockFlow.biometricAvailable(),
                    lockError = error,
                    onUnlock = { password -> unlockFlow.onUnlock(password) },
                    onUseBiometrics = { unlockFlow.maybePromptBiometrics(force = true) },
                    onCancel = { finishCanceled() },
                )
            }
        }

        unlockFlow.onUnlocked = { fillAndFinish() }
        unlockFlow.start()
    }



    /**
     * Re-run the matching for the carried target, build the datasets, hand the
     * FillResponse back, and finish. No match: the fixed sentence, canceled, finish.
     * After a SUCCESSFUL fill, arm the idle lock (D23): this activity must not set
     * autoLocker.foreground (only MainActivity does), so the arm is real.
     *
     * Phase 6E: when the launch carried an OTP id (a two-factor page that was filled
     * while locked), the same flow runs with the OTP candidates instead: the matches
     * filtered to the entries that HAVE a TOTP secret, one dataset each, the row
     * showing the entry title and the FIXED sentence "Authenticator code", the
     * value the CURRENT code computed at response time (short-lived; a late tap
     * still fills what it has — accepted, same as the service). NO SaveInfo is ever
     * built for this case (nothing to save on a two-factor page). Never a code,
     * secret, title or URL in any toast, extra or log.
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
        val otpId = this.otpId
        val isOtpFill = usernameId == null && passwordId == null && otpId != null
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
            // Phase 6E: the OTP candidates (only the matches with a TOTP secret).
            val candidates = if (isOtpFill) {
                val otpIds = try {
                    autofillVault.otpIds()
                } catch (e: Exception) {
                    null
                }
                if (otpIds == null) {
                    Toast.makeText(
                        applicationContext,
                        getText(R.string.autofill_no_match),
                        Toast.LENGTH_SHORT,
                    ).show()
                    finishCanceled()
                    return@launch
                }
                OtpPick.withOtp(matches, otpIds)
            } else {
                matches
            }
            if (candidates.isEmpty()) {
                Toast.makeText(
                    applicationContext,
                    getText(R.string.autofill_no_match),
                    Toast.LENGTH_SHORT,
                ).show()
                finishCanceled()
                return@launch
            }
            val builder = FillResponse.Builder()
            for (entry in candidates) {
                if (isOtpFill) {
                    // The OTP dataset: the fixed "Authenticator code" second line and
                    // the CURRENT code as the value. A null code skips the row, never
                    // fails the whole response (another entry may still answer).
                    val code = try {
                        autofillVault.totpCode(entry.id)
                    } catch (e: Exception) {
                        null
                    }
                    if (code == null) continue
                    val presentation = android.widget.RemoteViews(packageName, R.layout.autofill_item)
                    presentation.setTextViewText(R.id.autofill_item_title, entry.title)
                    presentation.setTextViewText(R.id.autofill_item_username, getText(R.string.autofill_otp_code))
                    val dataset = Dataset.Builder(presentation)
                    dataset.setId(entry.id)
                    dataset.setValue(otpId, android.view.autofill.AutofillValue.forText(code))
                    builder.addDataset(dataset.build())
                    continue
                }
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

        /** Phase 6E: the OTP box's id (a two-factor page). */
        const val EXTRA_OTP_ID = "rx.beta.blocker.autofill.OTP_ID"
    }

}
