# phase-5b-biometrics

Done: fingerprint unlock. Unlock with the fingerprint instead of typing the vault password: the password is stored only as AES-256-GCM ciphertext under an AndroidKeyStore key that needs a fresh Class 3 (strong) fingerprint for every use; a one-time "Enable fingerprint unlock?" panel appears after a password unlock (D21); a Settings row toggles it without ever asking for a password; a Canvas-drawn fingerprint glyph on the unlock screen re-triggers the prompt; the system prompt fires automatically once per fresh entry into the Locked gate. Branch `task/phase-5b-biometrics` created from `de-google` at 7ade74f ("Ledger: phase 5A merged"; `unlock/ForegroundLock.kt` confirmed present, so Phase 5A is merged as the card requires). The branch did not exist on the remote, so there was nothing to review against the card. No Gradle/Android SDK in this environment; the pure helpers were compiled and tested with Kotlin 2.0.0 (kotlinc) + JUnit 4.13.2, exactly as WORKFLOW.md describes.

## Files

- CHANGED `gradle/libs.versions.toml`: `androidx-biometric = "1.1.0"` under versions and its library entry. Nothing else in the catalog was touched.
- CHANGED `app/build.gradle.kts`: `implementation(libs.androidx.biometric)`. Nothing else.
- CHANGED `app/src/main/java/rx/beta/blocker/MainActivity.kt`: base class `ComponentActivity` -> `androidx.fragment.app.FragmentActivity` (brought in by biometric; no fragment-ktx needed — see Questions), plus the Phase 5B wiring (below).
- NEW `app/src/main/java/rx/beta/blocker/unlock/SealedBlob.kt`: `object SealedBlob` with `toHex(bytes: ByteArray): String` (lowercase, 2 chars/byte) and `fromHex(text: String): ByteArray?` (null on odd length or any non-hex char, never throws, accepts uppercase too). No Android imports (D21: hex, not Base64, so host JUnit can test it).
- NEW `app/src/main/java/rx/beta/blocker/unlock/PasswordBytes.kt`: `object PasswordBytes` with `encode(chars: CharArray): ByteArray` and `decode(bytes: ByteArray): CharArray`, both UTF-8 through `CharsetEncoder/CharsetDecoder` over a `CharBuffer/ByteBuffer` — no `String` is ever created for the password; every intermediate backing array the codec itself allocates is zeroed before returning; REPLACE (never throw) on malformed input. Buffer sizing is guaranteed in one pass (UTF-8 max 3 bytes per UTF-16 char; UTF-8 chars never outnumber bytes).
- NEW `app/src/main/java/rx/beta/blocker/unlock/BiometricOffer.kt`: `shouldOffer(available, enabled, declined)` true only when available && !enabled && !declined.
- NEW `app/src/test/java/rx/beta/blocker/unlock/SealedBlobTest.kt` (8 tests), `PasswordBytesTest.kt` (8), `BiometricOfferTest.kt` (4): round trips including empty, non-ASCII (`"pässwörd✓"`, CJK, Arabic, emoji, a NUL char), a 256-character password, a 10,000-char single-pass stress, a pseudo-random sweep (including unpaired surrogates), odd-length and bad-character hex, prefix-collapsing, JVM-String agreement, and the whole truth table.
- NEW `app/src/main/java/rx/beta/blocker/unlock/BiometricVault.kt`: `class BiometricVault(context: Context)`, `SharedPreferences("unlock")` with keys `iv`, `ct` (hex via SealedBlob), `declined`; `isAvailable()` (BIOMETRIC_STRONG only), `isEnabled()` (both fields AND the key), `enable(activity, password, onDone: (EnableResult) -> Unit)`, `unlock(activity, onResult: (UnlockOutcome) -> Unit)` with `UnlockOutcome.Password/Cancelled/Invalidated/Failed`, `wipe()`, `setDeclined/isDeclined/clearDeclined`. Keystore alias `digitalis_unlock`, AES-256-GCM, `setUserAuthenticationRequired(true)`, `setInvalidatedByBiometricEnrollment(true)`, StrongBox-first on API 28+ with a single fallback (never loops), per-use auth via `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)` on API 30+ and `setUserAuthenticationValidityDurationSeconds(-1)` (deprecated, suppressed with a reason) below.
- CHANGED `app/src/main/java/vault/ui/UnlockScreen.kt`: two new defaulted parameters (`biometricAvailable: Boolean = false`, `onUseBiometrics: () -> Unit = {}`); when available, a flat Canvas-drawn fingerprint glyph (three concentric arcs, 1.6dp stroke, no icon library, no animation, 48dp minimum touch target, content description "Unlock with fingerprint", `testTag("unlock_biometric_button")`) sits next to the Unlock button in the bottom Row. The password field and all existing behavior are unchanged.
- NEW `app/src/main/java/vault/ui/EnableBiometricPanel.kt`: full-screen flat overlay in the app's panel style (same shape as the Aegis panel): "Enable fingerprint unlock?", the one-line explanation, Enable / Not now, callbacks `onEnable`/`onNotNow`. No `rx.beta.blocker` import, no Material, no animation.
- CHANGED `app/src/main/java/vault/ui/SettingsScreen.kt`: `SettingsUiState` gains `biometricAvailable`, `biometricEnabled` and `biometricNote` (all defaulted); `SettingsCallbacks` gains `onToggleBiometrics` (defaulted). One "Fingerprint unlock" row with the three subtitles exactly as the card words them (not available: "Not available on this device"; enabled: "On. Tap to turn off."; available but off: "Off. You will be offered it after your next password unlock."), a Turn on/Turn off button, and a one-line note area for the fixed sentences. Defaults keep every other constructor call compiling (MainActivity is the only constructor site; confirmed by grep).
- CHANGED `app/src/main/java/rx/beta/blocker/MainActivity.kt` (Phase 5B wiring):
  - `private val biometricVault: BiometricVault by lazy { BiometricVault(applicationContext) }`.
  - Auto prompt: a gate collector re-arms `biometricAutoPromptDone` on a fresh entry into `AppGate.Locked` (from anything but Unlocking, and additionally excluding a Locked whose `error` is one of the two biometric failure sentences — that is our own fixed-text landing, and StateFlow conflation can hide the Unlocking hop, which would otherwise re-arm the guard forever); `maybeAutoPromptBiometrics()` also runs from `onStart` (the cold-start entry into Locked happens while the activity is still stopped, so the collector alone is not enough) and never fires while stopped, not while Unlocking, not when no vault is enabled. `Password` goes to `onUnlock(chars, fromBiometric = true)`; `Cancelled` does nothing; `Invalidated` wipes (already done inside unlock()), clears `declined`, refreshes the row, and shows "Fingerprint changed. Use your password."; `Failed` shows "Fingerprint unlock is locked. Use your password.". The fixed text is shown through the existing `UnlockStarted`+`UnlockFailed` dispatch pair because `AppGate.kt` is out of scope (the reducer only accepts `UnlockFailed` in Unlocking; `Locked(error)` then carries the text to the field the same way "Wrong password" already travels).
  - `onUnlock(password: CharArray, fromBiometric: Boolean = false)`: every existing behavior kept (UnlockStarted, the when, the sync join, the `finally` zeroing, the closing `engine.lock()` check). New: when `fromBiometric` and the result is `WrongPassword` (stored password stale), `wipe()`, refresh the row, and dispatch `UnlockFailed("Fingerprint unlock was reset. Use your password.")`. When `!fromBiometric` and `Ok` and `BiometricOffer.shouldOffer(...)`, ONE copy (`password.copyOf()`) goes into `pendingEnrollPassword` and `showBiometricOffer` becomes true. The glyph button is passed `biometricAvailable = isAvailable() && isEnabled()` (the screen's parameter means "show the button", and a button that triggers a prompt with no stored blob would only ever fail; plan task 3 ties the prompt to "biometrics are enabled and the key is valid"), and its `onUseBiometrics` calls `maybeAutoPromptBiometrics(force = true)` so a tap always works even after the auto prompt's guard was consumed.
  - `EnableBiometricPanel` is emitted AFTER the `when (currentGate)` block, next to the Aegis panel, with a comment stating the Phase 4B z-order lesson (later siblings draw on top).
  - Settings row: `biometricAvailable`/`biometricEnabled` seeded in `onCreate` and refreshed after every change (`refreshBiometricSettings()`); `onToggleBiometrics` turns off with `wipe()` + `setDeclined(false)`, turns on with `clearDeclined()` and the fixed text "You will be asked after your next password unlock."; never locks, never asks for the password.
  - `pendingEnrollPassword` is zeroed and nulled on: Enable's outcome (whatever it is), Not now, `onStop`, the `lockEvents` collector, and any gate transition away from Ready. It is never stored anywhere else.
  - The Lock button, `AppEvent.Lock`, and the Phase 5A timeout lock are untouched; a cancelled or failed prompt leaves the gate Locked.

## Signature table (every API relied on, read from source)

| Call | Read in |
| --- | --- |
| `VaultEngine.UnlockResult.Ok / WrongPassword / Failed(message)` | `engine/VaultEngine.kt` lines 43-47 |
| `AppGates.initial`, `AppGates.reduce`, `AppEvent.UnlockStarted/UnlockFailed/Lock` | `vault/ui/AppGate.kt` (reducer read in full: `UnlockFailed` only transitions `Unlocking -> Locked(error)`) |
| `repository.unlock(password: CharArray): UnlockResult`, `repository.lock()`, `repository.lockEvents`, `repository.refreshAfterSync()`, `engine.isOpen` | `engine/KdbxVaultRepository.kt` + MainActivity call sites |
| `UnlockScreen(gate: AppGate, onUnlock: (CharArray) -> Unit)` | `vault/ui/UnlockScreen.kt` (the two new params are defaulted additions) |
| `VaultActionButton(label, onClick, modifier, style, enabled, tag)` | `vault/ui/VaultPrimitives.kt` lines 98+ |
| `Modifier.noRippleClickable(enabled, onClick)` | `vault/ui/VaultPrimitives.kt` lines 51-62 |
| `VaultDivider()`, `VaultColors.{Background,Panel,Divider,Text,TextSecondary,Accent,TextOnAccent,Danger,Scrim}` | `vault/ui/VaultPrimitives.kt`, `vault/ui/Colors.kt` |
| `SettingsStore.lockTimeout`, `ForegroundLock.optionLabels()` | `unlock/SettingsStore.kt`, `unlock/ForegroundLock.kt` |
| `BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BIOMETRIC_SUCCESS` | androidx.biometric 1.1.0 public API (not in repo; card-specified) |
| `BiometricPrompt(activity: FragmentActivity, executor, callback)`, `prompt.authenticate(promptInfo, CryptoObject(cipher))`, `AuthenticationResult.cryptoObject?.cipher`, `BiometricPrompt.ERROR_USER_CANCELED/ERROR_NEGATIVE_BUTTON/ERROR_CANCELED` | androidx.biometric 1.1.0 public API (not in repo; card-specified; the version the plan's D6 names, the one KeePassDX ships) |
| `ContextCompat.getMainExecutor(activity)` | androidx.core (transitive via biometric) |
| `KeyGenParameterSpec.Builder(alias, PURPOSE_ENCRYPT or PURPOSE_DECRYPT).setBlockModes(BLOCK_MODE_GCM).setEncryptionPaddings(ENCRYPTION_PADDING_NONE).setKeySize(256).setUserAuthenticationRequired(true).setInvalidatedByBiometricEnrollment(true)`, `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)` (API 30+), `setUserAuthenticationValidityDurationSeconds(-1)` (below 30), `setIsStrongBoxBacked(true)` (API 28+), `StrongBoxUnavailableException` | `android.security.keystore.*` platform API (not in repo; card-specified) |
| `Cipher.getInstance("AES/GCM/NoPadding")`, `init(ENCRYPT_MODE, key)`, `cipher.iv` after authenticated `doFinal`, `init(DECRYPT_MODE, key, GCMParameterSpec(128, iv))` | `javax.crypto` platform API (not in repo; card-specified) |
| `KeyStore.getInstance("AndroidKeyStore")`, `load(null)`, `containsAlias`, `getEntry` cast to `java.security.KeyStore.SecretKeyEntry`, `deleteEntry` | `java.security` platform API (not in repo; card-specified) |
| `KeyGenerator.getInstance(KEY_ALGORITHM_AES, "AndroidKeyStore")` | `javax.crypto` platform API (card-specified) |

## Exact call sequences

Enable (`MainActivity.onBiometricEnable` -> `BiometricVault.enable`):
1. `wipe()` (delete old key, remove `iv`/`ct`, keep `declined`).
2. `generateKey()` -> `KeyGenerator` over a `KeyGenParameterSpec` (StrongBox-first on API 28+, single fallback, no loop).
3. Fresh `Cipher.getInstance("AES/GCM/NoPadding")`, `init(ENCRYPT_MODE, key)`.
4. `BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback)`, `prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipher))` — promptInfo: title "Unlock vault", negative "Use password", `setConfirmationRequired(false)`, `setAllowedAuthenticators(BIOMETRIC_STRONG)`.
5. `onAuthenticationSucceeded`: `result.cryptoObject.cipher` -> `PasswordBytes.encode(password)` -> `doFinal` -> read `cipher.iv` -> store both as hex -> `onDone(Enabled)`. Error paths `wipe()` and report `Cancelled` (user-canceled/negative/canceled codes) or `Failed`.

Unlock (`MainActivity.maybeAutoPromptBiometrics` -> `BiometricVault.unlock`):
1. Read `iv`/`ct` hex from prefs; decode; missing or undecodable -> `Failed`.
2. `loadKey()`; any key problem (including `KeyPermanentlyInvalidatedException`) -> `wipe()` + `Invalidated`, WITHOUT prompting (the card's requirement that a new fingerprint is detected before the prompt shows).
3. Fresh `Cipher.getInstance("AES/GCM/NoPadding")`, `init(DECRYPT_MODE, key, GCMParameterSpec(128, iv))` BEFORE the prompt.
4. `prompt.authenticate(promptInfo, CryptoObject(cipher))`.
5. `onAuthenticationSucceeded`: `doFinal(ct)` -> `PasswordBytes.decode` -> zero the plaintext bytes -> `Password(chars)`; tag mismatch or any other exception -> `Failed`. Cancel codes -> `Cancelled`; everything else -> `Failed`.
6. MainActivity: `Password` -> `onUnlock(chars, fromBiometric = true)` (the existing path owns and zeroes the array); `Invalidated` -> `clearDeclined()` + fixed text + refresh; `Failed` -> fixed text + refresh; `Cancelled` -> nothing.

## Where each password copy lives

1. The unlock field's `String` (pre-existing Compose limitation, documented in ARCHITECTURE.md; unchanged) and UnlockScreen's working `CharArray` (zeroed immediately after handing over a copy — pre-existing).
2. `onUnlock`'s `password` (owned by the activity, zeroed in its `finally`).
3. On the D21 offer path only: `pendingEnrollPassword = password.copyOf()` — a field, held only while `showBiometricOffer` is true; zeroed and nulled on Enable's outcome, Not now, `onStop`, the `lockEvents` collector, and any transition away from Ready. Never a String, never passed anywhere else.
4. Inside `enable()`: `PasswordBytes.encode(password)` -> plaintext ByteArray, zeroed right after `doFinal`, before the callback returns.
5. Inside `unlock()` success: `doFinal` plaintext ByteArray, zeroed after `PasswordBytes.decode`, before `Password` is returned; the returned `CharArray` is the one `onUnlock` owns and zeroes.
6. The GCM blob in `SharedPreferences("unlock")` (ciphertext only; D20's real vault is untouched; the owner tests on the throwaway vault).

## How the "IV already used" bug class is avoided

A fresh `Cipher` for every operation, created in the method's local scope — never a field, never shared, never reused. On encrypt, the Keystore generates the IV and `cipher.iv` is read only after the authenticated `doFinal`. The IV travels one way only (store -> `GCMParameterSpec` in `unlock`). `enable()` always wipes the old key and blob first, so a ciphertext from an older key is never offered to a newer key. No state is ever reset on a Cipher instance (the fork's actual mistake), because no instance survives an operation.

## Verified

- `git clone -b de-google`, `git log`: 7ade74f at the head, phase-5a report and `unlock/ForegroundLock.kt` present.
- `git ls-remote`: `task/phase-5b-biometrics` did not exist before this session; branch created from de-google's head.
- Pure helpers: `kotlinc-jvm` 2.0.0 (from the JetBrains GitHub release, the same version as the project) + JUnit 4.13.2 + hamcrest 1.3 on OpenJDK 21: compile clean; `JUnitCore SealedBlobTest PasswordBytesTest BiometricOfferTest` -> `OK (20 tests)`.
- Tests bite (scratch copies, each break reverted): `SealedBlob.fromHex` accepting bad characters as 0 -> `badCharacterIsNull` fails; `PasswordBytes.encode` dropping the last byte -> `roundTripAscii`, `roundTripNonAscii`, `roundTrip256Characters`, `agreesWithTheJvmsUtf8`, `roundTripRandomSweep`, `longTextEncodesInOnePass` fail; `BiometricOffer` ignoring `declined` -> `wholeTruthTable`, `onlyTheOneCombinationOffers`, `declineBlocksTheOfferUntilCleared` fail.
- Full-file syntax pass over the Android sources with kotlinc (no SDK): the only diagnostics in my files are unresolved `android.*`/`androidx.*` references and their direct cascades (override/inference errors on ERROR-type receivers) — expected without the SDK; no genuine syntax or type errors surfaced. **not run**: `./gradlew testDebugUnitTest` and any device behavior — no Gradle, no Android SDK in this environment. Everything in `BiometricVault.kt`, the Compose UI, and the MainActivity wiring is compiler-unverified.
- `grep` confirms: no `Log.*`/`println` in any touched file; no `rx.beta.blocker` import in `vault/ui`; only the catalog lines in `libs.versions.toml` changed.

## Not done / next

- Owner's device checklist (below). Reviewer merge.

## Deviations from the card or plan

- `SettingsUiState` gained a third defaulted field, `biometricNote: String? = null`, and the Settings row renders it. The card lists `biometricAvailable`/`biometricEnabled`/`onToggleBiometrics` and requires the row to "show the fixed text 'You will be asked after your next password unlock.'" on turn-on, but gives the row's subtitles no place to surface that sentence (the subtitle slot is specified to carry the On/Off sentence). Rather than overload the subtitle, the note is a one-line fixed sentence under the button. If the reviewer prefers it elsewhere, moving it is a two-line change.
- The auto prompt's failure text reaches the user through `UnlockStarted` + `UnlockFailed` (then `Locked(error)`), because `AppGate.kt` is explicitly out of scope and its reducer only accepts `UnlockFailed` from `Unlocking`. Consequence, handled: StateFlow conflation can show the collector a direct `Locked -> Locked` jump, which the collector distinguishes by excluding the two biometric failure sentences from the re-arm rule (see the `BIOMETRIC_FAILURE_TEXTS` constant and its comment).
- The card says "A guard flag resets when the gate leaves Locked"; implemented as "resets on a fresh entry into Locked" (from anything but Unlocking), which is the same guarantee plus the failure-landing exclusion above.

## Questions

1. Cancel during `enable()` (the system prompt, not the panel's "Not now"): I treat it as neither declined nor enabled — the offer will simply come back after the next password unlock. Options: (a) as implemented; (b) treat as declined. Recommendation (a): the owner tapped the wrong moment, not "no"; the D21 panel's own "Not now" is the explicit decline. Assumption used: (a).
2. `BiometricVault.enable()` stores the blob but leaves `declined` as-is (possibly true from an earlier refusal); `isEnabled()` makes the offer logic ignore `declined` once enabled, and turning off wipes and clears `declined`, so nothing can stick. If the reviewer wants `enable()` to also `clearDeclined()`, it is a one-line change. Assumption used: current behavior is coherent without it.
3. Defensive check on the enable race: `enable()` uses the caller's array inside the prompt callback, and the activity zeroes `pendingEnrollPassword` on lock or `onStop`. If a lock could fire while the enable prompt was showing, the callback would encrypt a zeroed array. It cannot in practice: the offer panel's full-screen scrim covers the Lock button and Settings, the timeout lock only runs in `onStart`, and stopping the activity cancels the prompt (error callback, never success) after `onStop` already cleared the field. Options: (a) leave as-is (matches the card's "the caller keeps ownership and zeroes it"); (b) have `enable()` snapshot the plaintext itself. Recommendation (a); if the reviewer prefers (b) it is a two-line change inside `BiometricVault`. Assumption used: (a).
4. FragmentActivity import resolves through `androidx.biometric` alone (it declares a compile dep on `androidx.fragment`); I did not add `fragment-ktx` because nothing I wrote needs its Kotlin extensions. If the project's dependency resolution disagrees on the owner's machine, the card's fallback (`androidx.fragment:fragment-ktx:1.6.0` in the same two files) is a five-minute change. Assumption used: biometric brings fragment transitively.

## Owner actions needed **[OWNER]** (test vault only, D20)

1. Build: `./gradlew installDebug`. Then the card's checklist: password unlock shows the offer panel once; enable, lock, fingerprint-unlock 10x in a row with no IV error; `adb shell run-as rx.beta.blocker cat shared_prefs/unlock.xml` shows only `iv`, `ct` (hex) and `declined`; cancel the prompt leaves the password field working and the vault closed; enrolling a new fingerprint makes the next unlock say "Fingerprint changed. Use your password." with the offer returning after the next password unlock; Settings off then on re-arms the offer; wrong password still says "Wrong password"; `adb logcat -d` shows no password fragment.
2. Run `./gradlew testDebugUnitTest` (I could not).
