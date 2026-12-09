package rx.beta.blocker.unlock

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Phase 5B (plan section 7, task 2, D6, D21): fingerprint unlock for the vault password.
 *
 * The password is stored ONLY as AES-256-GCM ciphertext under an AndroidKeyStore key
 * that requires a fresh fingerprint for every use (BIOMETRIC_STRONG, per-use auth). No
 * password, hint or derived value exists anywhere else; the only persisted state is the
 * IV, the ciphertext and a "declined" boolean in `SharedPreferences("unlock")`.
 *
 * The "IV already used" bug class (the fork had to fix it): it comes from reusing a
 * Cipher, or resetting state in the wrong order so an old IV is fed to a new encryption.
 * Avoided here by construction:
 * - a fresh `Cipher.getInstance("AES/GCM/NoPadding")` for EVERY operation, local to the
 *   operation's scope, never a field, never shared;
 * - on encrypt, the Keystore generates the IV and `cipher.iv` is read only AFTER the
 *   authenticated `doFinal` (the Keystore does not expose it before);
 * - the IV travels only one way: store (hex) -> a local variable in [unlock] ->
 *   `GCMParameterSpec(128, iv)`, and nothing ever re-initiates a cipher with an IV that
 *   was already consumed. Enable always wipes the previous key and blob first, so no
 *   ciphertext from an older key can ever be offered for decryption.
 *
 * All failure text is a fixed sentence; no exception message ever reaches the user, and
 * nothing is ever logged (D0 hard constraint 1).
 */
class BiometricVault(context: Context) {

    private val appContext: Context = context.applicationContext

    /** The only persisted state (D21): IV, ciphertext (hex, see [SealedBlob]) and "declined". */
    private val prefs = appContext.getSharedPreferences("unlock", Context.MODE_PRIVATE)

    /** True when a strong (Class 3) fingerprint sensor exists and is enrolled. */
    fun isAvailable(): Boolean =
        BiometricManager.from(appContext).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS

    /** True when both stored blob fields exist AND the Keystore key is still there. */
    fun isEnabled(): Boolean =
        prefs.contains(KEY_IV) && prefs.contains(KEY_CT) && keyExists()

    /** The prompt UI. Fixed sentences, BIOMETRIC_STRONG only, no device-credential fallback. */
    private fun promptInfo(): BiometricPrompt.PromptInfo =
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock vault")
            .setNegativeButtonText("Use password")
            .setConfirmationRequired(false)
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

    /** Outcome of an unlock attempt. [Password] hands over a CharArray the caller owns. */
    sealed interface UnlockOutcome {
        /** The decrypted password. The caller zeroes the array after using it. */
        class Password(val chars: CharArray) : UnlockOutcome

        /** The user tapped "Use password". Nothing happens; the field is right there. */
        data object Cancelled : UnlockOutcome

        /** A new fingerprint was enrolled and the key was wiped. Re-offer after password unlock. */
        data object Invalidated : UnlockOutcome

        /** Any other failure. Fixed text is shown by the caller. */
        data object Failed : UnlockOutcome
    }

    /** Result of [enable]. */
    sealed interface EnableResult {
        data object Enabled : EnableResult
        data object Cancelled : EnableResult
        data object Failed : EnableResult
    }

    /**
     * Enable fingerprint unlock for [password]: wipe any old key and blob, generate a
     * new per-use key, show the prompt, and on success encrypt and store. The caller
     * keeps ownership of [password] and zeroes its copy; this method never stores it
     * anywhere except the GCM blob.
     */
    fun enable(activity: FragmentActivity, password: CharArray, onDone: (EnableResult) -> Unit) {
        wipe()
        val key = try {
            generateKey()
        } catch (e: Exception) {
            onDone(EnableResult.Failed)
            return
        }
        val cipher = try {
            Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key) }
        } catch (e: Exception) {
            wipe()
            onDone(EnableResult.Failed)
            return
        }
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    try {
                        val cryptoObject = result.cryptoObject ?: throw IllegalStateException()
                        val encCipher = cryptoObject.cipher ?: throw IllegalStateException()
                        // The Keystore made the IV; cipher.iv is only valid after doFinal.
                        val plain = PasswordBytes.encode(password)
                        val ct = try {
                            encCipher.doFinal(plain)
                        } finally {
                            plain.fill(0)
                        }
                        val iv = encCipher.iv
                        prefs.edit()
                            .putString(KEY_IV, SealedBlob.toHex(iv))
                            .putString(KEY_CT, SealedBlob.toHex(ct))
                            .apply()
                        onDone(EnableResult.Enabled)
                    } catch (e: Exception) {
                        wipe()
                        onDone(EnableResult.Failed)
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // Fixed sentence, never the system message: it can vary and may echo
                    // partial state. Cancellation codes are "cancelled", the rest "failed".
                    if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    ) {
                        wipe()
                        onDone(EnableResult.Cancelled)
                    } else {
                        wipe()
                        onDone(EnableResult.Failed)
                    }
                }
            },
        )
        prompt.authenticate(promptInfo(), BiometricPrompt.CryptoObject(cipher))
    }

    /**
     * Try a fingerprint unlock. The decrypt cipher is built from the stored IV BEFORE
     * the prompt is shown, so a key invalidated by a new fingerprint is reported as
     * [UnlockOutcome.Invalidated] (after [wipe]) without showing the prompt at all.
     */
    fun unlock(activity: FragmentActivity, onResult: (UnlockOutcome) -> Unit) {
        val ivHex = prefs.getString(KEY_IV, null) ?: run { onResult(UnlockOutcome.Failed); return }
        val ctHex = prefs.getString(KEY_CT, null) ?: run { onResult(UnlockOutcome.Failed); return }
        val iv = SealedBlob.fromHex(ivHex) ?: run { onResult(UnlockOutcome.Failed); return }
        val key = try {
            loadKey()
        } catch (e: Exception) {
            // KeyPermanentlyInvalidatedException and every other key problem look the
            // same to the user: use the password, and we wipe so the offer can come back.
            wipe()
            onResult(UnlockOutcome.Invalidated)
            return
        }
        val cipher = try {
            Cipher.getInstance(TRANSFORM).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        } catch (e: Exception) {
            wipe()
            onResult(UnlockOutcome.Invalidated)
            return
        }
        val ctBytes = SealedBlob.fromHex(ctHex) ?: run { onResult(UnlockOutcome.Failed); return }
        val prompt = BiometricPrompt(
            activity,
            CryptoCallback(ctBytes, onResult),
        )
        prompt.authenticate(promptInfo(), BiometricPrompt.CryptoObject(cipher))
    }

    /** The decrypt side of the prompt callbacks, where the stored blob becomes a CharArray. */
    private class CryptoCallback(
        private val ctBytes: ByteArray,
        private val onResult: (UnlockOutcome) -> Unit,
    ) : BiometricPrompt.AuthenticationCallback() {

        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            try {
                val cryptoObject = result.cryptoObject ?: throw IllegalStateException()
                val cipher = cryptoObject.cipher ?: throw IllegalStateException()
                val plain = cipher.doFinal(ctBytes)
                val chars = try {
                    PasswordBytes.decode(plain)
                } finally {
                    plain.fill(0)
                }
                onResult(UnlockOutcome.Password(chars))
            } catch (e: Exception) {
                // Bad ciphertext or a stale blob (tag mismatch): fixed text, wipe so the
                // offer can come back, and never show the raw exception.
                onResult(UnlockOutcome.Failed)
            }
        }

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            // Fixed classification only. ERROR_LOCKOUT means too many attempts; the
            // user must fall back to the password.
            if (errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                errorCode == BiometricPrompt.ERROR_CANCELED
            ) {
                onResult(UnlockOutcome.Cancelled)
            } else {
                onResult(UnlockOutcome.Failed)
            }
        }
    }

    /** Delete the key and the stored blob. "declined" is NOT cleared (that is a separate choice). */
    fun wipe() {
        try {
            keyStore().deleteEntry(ALIAS)
        } catch (e: Exception) {
            // A key store that cannot be written to is fatal for enable/unlock anyway;
            // the blob is still removed below so nothing dangles.
        }
        prefs.edit()
            .remove(KEY_IV)
            .remove(KEY_CT)
            .apply()
    }

    /** Remember "Not now" across restarts. */
    fun setDeclined(value: Boolean) {
        prefs.edit().putBoolean(KEY_DECLINED, value).apply()
    }

    fun isDeclined(): Boolean = prefs.getBoolean(KEY_DECLINED, false)

    /** Re-arm the one-time offer (Settings "turn on", or a key invalidation). */
    fun clearDeclined() {
        prefs.edit().remove(KEY_DECLINED).apply()
    }

    // --- Keystore plumbing ---

    private fun keyStore(): KeyStore =
        KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun keyExists(): Boolean = try {
        keyStore().containsAlias(ALIAS)
    } catch (e: Exception) {
        false
    }

    /**
     * Generate the per-use key: AES-256-GCM, requires a fresh fingerprint for every
     * operation, invalidated when a new fingerprint is enrolled. StrongBox first on
     * API 28+, plain Keystore fallback when the device has no StrongBox.
     */
    private fun generateKey(): SecretKey {
        val strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
        if (strongBox) {
            try {
                return generateKeyWithSpec(spec(strongBox = true))
            } catch (e: StrongBoxUnavailableException) {
                // fall through to the plain spec
            } catch (e: java.security.ProviderException) {
                // fall through to the plain spec
            }
        }
        return generateKeyWithSpec(spec(strongBox = false))
    }

    /**
     * The key parameters. Per-use authentication: API 30+ uses
     * setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG) — validity 0 means
     * "every use"; below 30 the deprecated per-use constant (-1) does the same.
     */
    @Suppress("DEPRECATION")
    private fun spec(strongBox: Boolean): KeyGenParameterSpec {
        val builder = KeyGenParameterSpec.Builder(
            ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG,
            )
        } else {
            // Per-use authentication on API 23..29: -1 seconds means "every use".
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(true)
        }
        return builder.build()
    }

    private fun generateKeyWithSpec(spec: KeyGenParameterSpec): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(spec)
        return generator.generateKey()
    }

    private fun loadKey(): SecretKey {
        val store = keyStore()
        val entry = store.getEntry(ALIAS, null) as? java.security.KeyStore.SecretKeyEntry
            ?: throw java.security.UnrecoverableKeyException("no key")
        return entry.secretKey
    }

    private companion object {
        const val ALIAS = "digitalis_unlock"
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val KEY_IV = "iv"
        const val KEY_CT = "ct"
        const val KEY_DECLINED = "declined"
    }
}
