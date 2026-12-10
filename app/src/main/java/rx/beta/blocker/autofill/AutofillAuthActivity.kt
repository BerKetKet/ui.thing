package rx.beta.blocker.autofill

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import rx.beta.blocker.DigitalisApp
import rx.beta.blocker.R
import rx.beta.blocker.engine.VaultEngine
import rx.beta.blocker.unlock.BiometricVault
import vault.ui.AppGate
import vault.ui.UnlockScreen
import vault.ui.VaultColors

/**
 * Phase 6B (D25): the authentication screen behind the "Digitalis is locked. Tap to
 * unlock" row. Launched by the framework's authentication IntentSender with the fill
 * target and the two field ids in its intent extras.
 *
 * Not a copy of MainActivity's whole gate: a tiny local [gate] StateFlow that holds
 * exactly what UnlockScreen needs (Locked(error) / Unlocking), driven by the same
 * outcome mapping as MainActivity.onUnlock (Ok -> fill; WrongPassword -> "Wrong
 * password" and stay; a stale biometric blob on WrongPassword is wiped with the same
 * fixed text; Failed -> its fixed message). On unlock the activity re-runs the
 * matching for the CARRIED target (never a re-walk of some other screen), builds the
 * datasets, and hands the FillResponse back through
 * AutofillManager.EXTRA_AUTHENTICATION_RESULT.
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

    /** The screen state for UnlockScreen: Locked(error) or Unlocking. Never Ready. */
    private val gate = MutableStateFlow<AppGate>(AppGate.Locked())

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
        if (passwordId == null || target == null) {
            // A malformed launch (not from our IntentSender): nothing to fill.
            finishCanceled()
            return
        }

        // Back must answer canceled, never a fill. OnBackPressedCallback is the
        // non-deprecated form on API 33+ (the old override still works, but the
        // callback avoids the deprecation warning on a 33+ build).
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun onHandleBackPressed() {
                finishCanceled()
            }
        })

        setContent {
            val g by gate.collectAsState()
            Box(modifier = Modifier.fillMaxSize().background(VaultColors.Background)) {
                UnlockScreen(
                    gate = g,
                    onUnlock = { password -> onUnlock(password) },
                    biometricAvailable = container.biometricVault.isAvailable() &&
                        container.biometricVault.isEnabled(),
                    onUseBiometrics = { maybePromptBiometrics(force = true) },
                )
            }
        }

        if (container.engine.isOpen) {
            // Already open (an autofill unlock raced a manual one): fill at once.
            fillAndFinish()
        } else if (container.biometricVault.isEnabled()) {
            // The fingerprint prompt once, automatically; the field stays as fallback.
            maybePromptBiometrics(force = false)
        }
    }



    /** Unlock from the password field or the fingerprint, with MainActivity's mapping. */
    private fun onUnlock(password: CharArray, fromBiometric: Boolean = false) {
        gate.value = AppGate.Unlocking
        lifecycleScope.launch {
            try {
                when (val result = container.repository.unlock(password)) {
                    VaultEngine.UnlockResult.Ok -> {
                        // Fire-and-forget: the owner wants the field filled NOW; the
                        // merge/upload continues in the background (D23 keeps the
                        // engine in a process-wide container, so it survives).
                        container.syncController.onUnlocked()
                        fillAndFinish()
                    }
                    VaultEngine.UnlockResult.WrongPassword -> {
                        if (fromBiometric) {
                            // The stored ciphertext is stale: same fixed text as
                            // MainActivity, and the blob is wiped for the same reason.
                            container.biometricVault.wipe()
                            gate.value = AppGate.Locked(
                                "Fingerprint unlock was reset. Use your password.",
                            )
                        } else {
                            gate.value = AppGate.Locked("Wrong password")
                        }
                    }
                    is VaultEngine.UnlockResult.Failed ->
                        gate.value = AppGate.Locked(result.message)
                }
            } finally {
                password.fill('\u0000')
            }
        }
    }

    /** The automatic fingerprint prompt (once) or the glyph button (forced). */
    private fun maybePromptBiometrics(force: Boolean) {
        if (biometricPromptShowing) return
        if (!force && biometricPromptShowing) return
        biometricPromptShowing = true
        container.biometricVault.unlock(this) { outcome ->
            biometricPromptShowing = false
            when (outcome) {
                is BiometricVault.UnlockOutcome.Password -> {
                    onUnlock(outcome.chars, fromBiometric = true)
                }
                BiometricVault.UnlockOutcome.Cancelled -> Unit // the field is right there
                BiometricVault.UnlockOutcome.Invalidated ->
                    gate.value = AppGate.Locked("Fingerprint changed. Use your password.")
                BiometricVault.UnlockOutcome.Failed ->
                    gate.value = AppGate.Locked("Fingerprint unlock is locked. Use your password.")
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
        val passwordId = this.passwordId
        if (target == null || passwordId == null) {
            finishCanceled()
            return
        }
        lifecycleScope.launch {
            val entries = try {
                autofillVault.urlEntries()
            } catch (e: Exception) {
                null
            }
            val matches = entries?.let { EntryMatcher.pickMatches(target, it) }.orEmpty()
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
                usernameId?.let {
                    dataset.setValue(it, android.view.autofill.AutofillValue.forText(credentials.username))
                }
                val passwordText = String(credentials.password)
                credentials.password.fill('\u0000')
                dataset.setValue(passwordId, android.view.autofill.AutofillValue.forText(passwordText))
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

    /** The safe non-answer: canceled, so the framework fills nothing. */
    private fun finishCanceled() {
        answered = true
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    private companion object {
        const val EXTRA_PACKAGE = "rx.beta.blocker.autofill.PACKAGE"
        const val EXTRA_WEB_DOMAIN = "rx.beta.blocker.autofill.WEB_DOMAIN"
        const val EXTRA_WEB_SCHEME = "rx.beta.blocker.autofill.WEB_SCHEME"
        const val EXTRA_USERNAME_ID = "rx.beta.blocker.autofill.USERNAME_ID"
        const val EXTRA_PASSWORD_ID = "rx.beta.blocker.autofill.PASSWORD_ID"
    }

}
