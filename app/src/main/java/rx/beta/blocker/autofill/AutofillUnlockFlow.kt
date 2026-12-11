package rx.beta.blocker.autofill

import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import rx.beta.blocker.DigitalisApp
import rx.beta.blocker.engine.VaultEngine
import rx.beta.blocker.unlock.BiometricVault

/**
 * Phase 6D: the unlock flow shared by the autofill activities (the fill auth and the
 * save). Extracted from `AutofillAuthActivity`'s identical code so the save activity
 * does not copy-paste it; the auth activity's behavior is unchanged (D26: the
 * fingerprint prompt first, the small bottom panel as the fallback; no sync is ever
 * started).
 *
 * The helper owns the three tiny state flows and the prompt-guard flag; the activity
 * renders them and gets [onUnlocked] called exactly once per successful unlock.
 */
class AutofillUnlockFlow(private val activity: FragmentActivity) {

    /** True while an unlock attempt is running (the panel's busy state). */
    val unlocking = MutableStateFlow(false)

    /** True when the small password panel should be visible. */
    val panelVisible = MutableStateFlow(false)

    /** The fixed error line on the panel. */
    val lockError = MutableStateFlow<String?>(null)

    /** Called once after a successful unlock, on the main thread. */
    var onUnlocked: (() -> Unit)? = null

    /** True while the fingerprint prompt is up, so two triggers never stack. */
    private var biometricPromptShowing = false

    private val container get() = (activity.application as DigitalisApp).container

    /** The transparent-while-prompting setup: prompt now, panel on cancel/failure. */
    fun start() {
        if (container.engine.isOpen) {
            // Already open (an autofill unlock raced a manual one): done at once.
            onUnlocked?.invoke()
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
     * Unlock from the panel's password field or the fingerprint, with
     * MainActivity's mapping. D26: NO sync is ever started or awaited here.
     */
    fun onUnlock(password: CharArray, fromBiometric: Boolean = false) {
        unlocking.value = true
        activity.lifecycleScope.launch {
            try {
                when (val result = container.repository.unlock(password)) {
                    VaultEngine.UnlockResult.Ok -> onUnlocked?.invoke()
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

    /** The automatic fingerprint prompt (once) or the glyph button (forced). */
    fun maybePromptBiometrics(force: Boolean) {
        if (biometricPromptShowing) return
        biometricPromptShowing = true
        container.biometricVault.unlock(activity) { outcome ->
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

    /** The panel's biometric glyph availability (same rule as the auth activity). */
    fun biometricAvailable(): Boolean =
        container.biometricVault.isAvailable() && container.biometricVault.isEnabled()
}
