# Task card: phase-5b-biometrics

You are a task session. Read `AGENTS.md`, `docs/WORKFLOW.md`, then `docs/EXECUTION-PLAN.md` section 0 (constraints), section 7 tasks 1 to 4, and decisions D6, D17, D21. Then read `docs/reports/phase-5a-lock-timeout.md` and the sources: `MainActivity.kt` (all of it: `onUnlock`, the gate `when` in `setContent`, the overlay order, `dispatch`), `vault/ui/UnlockScreen.kt`, `vault/ui/SettingsScreen.kt`, `vault/ui/AppGate.kt`, `engine/VaultEngine.kt` (`UnlockResult`), `app/build.gradle.kts`, `gradle/libs.versions.toml`, `app/src/main/AndroidManifest.xml`. Read every signature from source; never guess.

Branch: `task/phase-5b-biometrics` from `de-google` (phase 5A must already be merged there; check `unlock/ForegroundLock.kt` exists, and if not, stop and say so). First check whether the branch already exists; if it does, review it against this card before writing anything. Commit after every finished file. Never push to `de-google` or `main`, never force-push, never print or store the token. You cannot compile: list every signature you rely on, with the file you read it in, in the report. Never write raw control characters into files; use escapes like `'\u0000'`. Never write `*` followed by `/` inside a KDoc comment; say "any-type wildcard" in words.

At the end, do not summarise from memory: run a final check through the API that lists the branch's commits and changed file paths, and paste that list first in your final message. If the branch or a file is not there, say so plainly.

## Order of work (so a partial delivery is still coherent)
Commit in this order and stop cleanly after any step: 1 gradle plus `FragmentActivity`; 2 pure helpers plus tests; 3 `BiometricVault`; 4 UI panels and `UnlockScreen`; 5 `MainActivity` wiring; 6 report.

## Goal
Unlock with the fingerprint instead of typing the vault password. The password is stored only as AES-256-GCM ciphertext under a Keystore key that needs a fresh fingerprint for every use. Test vault only (D20): the owner enables this on the throwaway vault, never the real one.

## Scope (files you may create or edit)

### 1. Dependency and base class
- `gradle/libs.versions.toml`: `androidx-biometric = "1.1.0"` under versions, library entry `androidx-biometric = { group = "androidx.biometric", name = "biometric", version.ref = "androidx-biometric" }`. Touch nothing else in the catalog (an earlier card broke Compose aliases here).
- `app/build.gradle.kts`: `implementation(libs.androidx.biometric)`. Nothing else.
- `MainActivity` becomes `class MainActivity : FragmentActivity()` (`androidx.fragment.app.FragmentActivity`, brought in by biometric). `setContent`, `registerForActivityResult` and `lifecycleScope` keep working because `FragmentActivity` extends `ComponentActivity`; confirm nothing else in the file depends on the old base. If the import does not resolve through biometric alone, add `androidx.fragment:fragment-ktx:1.6.0` in the same two files and say so.

### 2. Pure helpers (package `rx.beta.blocker.unlock`, no Android imports) with host JUnit tests
- `SealedBlob.kt`: `object SealedBlob` with `fun toHex(bytes: ByteArray): String`, `fun fromHex(text: String): ByteArray?` (null on odd length or a non-hex character, never throws), both lowercase. Used to store the IV and the ciphertext as text (D21: hex, not Base64, because it is testable on the host).
- `PasswordBytes.kt`: `fun encode(chars: CharArray): ByteArray` (UTF-8, built without creating a `String`; any intermediate `ByteBuffer` array is zeroed) and `fun decode(bytes: ByteArray): CharArray` (UTF-8, any intermediate zeroed). The callers zero the input arrays they own.
- `BiometricOffer.kt`: `fun shouldOffer(available: Boolean, enabled: Boolean, declined: Boolean): Boolean` is true only when available, not enabled and not declined.
- Tests `SealedBlobTest`, `PasswordBytesTest`, `BiometricOfferTest`: round trips including empty, non-ASCII (`"pässwörd✓"`), a password of 256 characters, odd-length and bad-character hex, the whole truth table of `shouldOffer`. Prove they bite: break one helper in a scratch copy and name the failing test in the report.

### 3. `unlock/BiometricVault.kt` (Android)
- `class BiometricVault(context: Context)`; state in `SharedPreferences("unlock")` with keys `iv`, `ct` (hex via `SealedBlob`) and `declined` (boolean). No password, no hint, nothing else.
- `fun isAvailable(): Boolean` : `BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BIOMETRIC_SUCCESS`. Authenticators are `BIOMETRIC_STRONG` only.
- `fun isEnabled(): Boolean` : both `iv` and `ct` present AND the Keystore key exists.
- Key: Keystore `AndroidKeyStore`, alias `digitalis_unlock`, `KeyGenParameterSpec.Builder(alias, PURPOSE_ENCRYPT or PURPOSE_DECRYPT)`, `BLOCK_MODE_GCM`, `ENCRYPTION_PADDING_NONE`, `setKeySize(256)`, `setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`. Per-use auth: on API 30+ `setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)`; below 30 `setUserAuthenticationValidityDurationSeconds(-1)` (annotate with `@Suppress("DEPRECATION")` and a one-line reason). On API 28+ try `setIsStrongBoxBacked(true)` first and fall back to a spec without it when generation throws (`StrongBoxUnavailableException` or `ProviderException`); never loop.
- **A fresh `Cipher` for every operation; never keep a Cipher or an IV in a field.** Encrypt: `Cipher.getInstance("AES/GCM/NoPadding")`, `init(ENCRYPT_MODE, key)` (the Keystore makes the IV; read `cipher.iv` only after the authenticated `doFinal`). Decrypt: `init(DECRYPT_MODE, key, GCMParameterSpec(128, iv))`.
- `fun enable(activity: FragmentActivity, password: CharArray, onDone: (EnableResult) -> Unit)`: delete any old key and blob first, generate a new key, show a `BiometricPrompt` with a `CryptoObject` for the encrypt cipher; on success `doFinal(PasswordBytes.encode(password))`, store `iv` and `ct`, zero the byte arrays, report `EnableResult.Enabled`. The caller keeps ownership of `password` and zeroes it. On cancel or error: wipe key and blob, report `EnableResult.Cancelled` or `EnableResult.Failed`.
- `fun unlock(activity: FragmentActivity, onResult: (UnlockOutcome) -> Unit)` with `sealed interface UnlockOutcome { class Password(val chars: CharArray); data object Cancelled; data object Invalidated; data object Failed }`. Build the decrypt cipher from the stored IV BEFORE showing the prompt; if that throws `KeyPermanentlyInvalidatedException`, call `wipe()` and return `Invalidated` without prompting. On auth success `doFinal(ct)`, `PasswordBytes.decode`, zero the plaintext bytes, return `Password(chars)`; the caller passes the array to the existing unlock path, which zeroes it.
- `fun wipe()`: delete the Keystore key and remove `iv` and `ct` (not `declined`). `fun setDeclined(Boolean)` and `fun isDeclined()`; `fun clearDeclined()`.
- `BiometricPrompt.PromptInfo`: title "Unlock vault", negative button text "Use password", `setConfirmationRequired(false)`, `setAllowedAuthenticators(BIOMETRIC_STRONG)` (so no device-credential fallback and no conflict with the negative button). Executor `ContextCompat.getMainExecutor(activity)`.
- All user-visible failure text is fixed sentences ("Fingerprint changed. Use your password.", "Fingerprint unlock is locked. Use your password."); never an exception message. Never log.

### 4. UI (package `vault.ui`; it must not import `rx.beta.blocker`)
- `UnlockScreen`: two new parameters with defaults so existing call sites and previews keep compiling: `biometricAvailable: Boolean = false`, `onUseBiometrics: () -> Unit = {}`. When `biometricAvailable`, show a fingerprint glyph button (drawn with `Canvas`, no icon library, no animation, flat, 48 dp minimum touch target, content description "Unlock with fingerprint") next to the Unlock button; the password field stays. Respect the existing rules: no Material, no animation, `testTag` on the button.
- NEW `EnableBiometricPanel.kt`: a full-screen flat panel in the app's style: text "Enable fingerprint unlock?", a one-line explanation "Your password is stored encrypted and needs your fingerprint to open.", buttons Enable and Not now. Callbacks `onEnable`, `onNotNow`.
- `SettingsScreen`: one row "Fingerprint unlock". Parameters added to `SettingsUiState`/`SettingsCallbacks` with defaults so nothing else breaks: `biometricAvailable: Boolean = false`, `biometricEnabled: Boolean = false`, `onToggleBiometrics: () -> Unit = {}`. Subtitles: not available: "Not available on this device"; enabled: "On. Tap to turn off."; available but off: "Off. You will be offered it after your next password unlock." (D21: the row never asks for the password). Fix every place that constructs these types.

### 5. `MainActivity` wiring
- `private val biometricVault by lazy { BiometricVault(applicationContext) }` with an explicit type.
- **Auto prompt:** exactly once per entry into `AppGate.Locked` (not on `Unlocking`, not after a cancel or failure, not while the activity is stopped, not when no vault is enabled): call `biometricVault.unlock(this) { ... }`. A guard flag resets when the gate leaves `Locked`. `Password` goes to `onUnlock(chars, fromBiometric = true)`; `Cancelled` does nothing (the password field is right there); `Invalidated` shows the fixed text and, because the key and blob were wiped, `clearDeclined()` so the offer comes back after the next password unlock; `Failed` shows the fixed text.
- `onUnlock(password: CharArray)` gains `fromBiometric: Boolean = false`. Keep every existing behavior (dispatches, sync join, the `finally` zeroing, the closing `engine.lock()` check). New: when `fromBiometric` and the result is `WrongPassword` (stored password is stale), call `biometricVault.wipe()` and dispatch `UnlockFailed("Fingerprint unlock was reset. Use your password.")`.
- **Offer after a password unlock (D21):** in `onUnlock`, when `!fromBiometric`, `UnlockResult.Ok`, and `BiometricOffer.shouldOffer(isAvailable(), isEnabled(), isDeclined())`, keep ONE copy of the password (`password.copyOf()`) in a private field `pendingEnrollPassword` and show `EnableBiometricPanel` (a `MutableStateFlow<Boolean>`). Enable: `biometricVault.enable(this, pendingEnrollPassword, ...)`, then zero and null the field whatever the outcome. Not now: `setDeclined(true)`, zero and null. The field is also zeroed and nulled on `onStop`, on any lock (the `AppEvent.Lock` dispatch sites and the `lockEvents` collector), and in a `finally` around the enable call. Never put the password anywhere else.
- **Z-order lesson (phase 4B bug):** composables emitted later in `setContent` draw on top. The `EnableBiometricPanel` overlay must be emitted AFTER the `when (currentGate)` block, next to the Aegis panel. State this in a comment.
- Settings row: `biometricAvailable`, `biometricEnabled` seeded from the vault and refreshed after changes; `onToggleBiometrics`: when enabled, `wipe()` and `setDeclined(false)` then refresh; when off, `clearDeclined()` and show the fixed text "You will be asked after your next password unlock." (do not lock, do not ask for the password).
- The Lock button, `AppEvent.Lock`, and phase 5A's timeout lock behave as before; nothing in the biometric flow may leave the vault open when the prompt is cancelled or fails.

### 6. Report
`docs/reports/phase-5b-biometrics.md`: signature table (every BiometricPrompt/Keystore/Cipher call and where you read it), the exact enable and unlock call sequences, where each copy of the password lives and where it is zeroed, how the "IV already used" bug class is avoided, and what you could not verify without a compiler. Questions go under "Questions", with the assumption you used.

## Hard rules
- Do not edit `AppGate.kt` (use the existing events), `KdbxVaultRepository.kt`, `engine/*`, `sync/*`, `koofr/*`, `importer/*`, `unlock/ForegroundLock.kt`, `unlock/SettingsStore.kt`, `vault/ui/LockPolicy.kt`, `AndroidManifest.xml`, `docs/EXECUTION-PLAN.md`, `docs/PROGRESS.md`. If one needs a change, say why in the report instead.
- Never log. No `Log.*`, no `println`. Never store the vault password or any derived hint anywhere except the GCM blob. Never put password text in a `String` (use `CharArray`/`ByteArray` and zero them).
- D20: nothing about Koofr changes. Do not touch the real vault.

## Done when
Everything above exists, `git status` shows only files in scope, and the report is written.

## Owner checks after the build **[OWNER]** (test vault only)
1. Unlock with the password: the "Enable fingerprint unlock?" panel appears once. Enable, scan. Lock, then unlock with the fingerprint, 10 times in a row, with no error.
2. `adb shell run-as rx.beta.blocker cat shared_prefs/unlock.xml` shows only `iv`, `ct` (hex) and `declined`.
3. Cancel the fingerprint prompt: the password field works; the vault never opens by itself.
4. Add a fingerprint in Android settings: the next unlock says "Fingerprint changed. Use your password."; a password unlock then offers fingerprint again; re-enabling works.
5. Settings: turn it off, then on: after the next password unlock the offer appears.
6. Wrong password still shows "Wrong password" and never crashes.
7. `adb logcat -d | grep -i <a fragment of the test vault password>` prints nothing.
