# phase-4a-totp

Done: live TOTP display and safe add/change/remove of a TOTP secret, exactly the card's scope. Branch `task/phase-4a-totp` created from `de-google` (cbf4f19, synced again before starting because the repo moved — phase-3 device fixes landed after my last session); the branch did not exist on the remote, so there was nothing to review against the card.

## Files (one commit per file)

- **EDIT** `app/src/main/java/vault/ui/VaultRepository.kt`: added the class the card asked for — `class InvalidInputException(message: String) : Exception(message)` in `vault.ui`, so the UI can distinguish a rejected input from a failed write without importing engine code (constraint 3). Its message is always one of a few fixed sentences from the pure rules, never the typed text.
- **NEW** `app/src/main/java/rx/beta/blocker/engine/TotpEdit.kt` (pure): the wrapper the card's ordering needed. `classify(raw, currentBase32)` guards the one case the plan's task-2 ordering misses: **blank input on an entry whose OTP is not displayable (HOTP, Steam-only arrangement, legacy `TimeOtp-*`, unparseable) must be `KeepExisting`, not `Clear`** — otherwise every ordinary edit (a title typo fix) of such an entry silently destroys OTP data the user never saw. `classifyOrThrow` turns an `Invalid` verdict into `InvalidInputException` so the save fails before anything is mutated. No engine, Android or I/O imports.
- **NEW** `app/src/test/java/rx/beta/blocker/engine/TotpEditTest.kt`: 8 host JUnit tests for the wrapper (the wrapped `classifyTotpInput` cases are already covered by the merged `EntryRulesTest`).
- **NEW** `app/src/test/java/rx/beta/blocker/engine/TokenCalculatorRfc6238Test.kt`: the acceptance vectors, host-runnable because `TokenCalculator.kt` imports no Android class (java.security, javax.crypto, java.nio, java.text only — read and verified). RFC 6238 Appendix B SHA1 vectors at the engine's own fixed-time API: 59→94287082, 1111111109→07081804, 1111111111→14050471, 1234567890→89005924, 2000000000→69279037, 20000000000→65353130, plus the base32 decode of the key to the exact 20-byte ASCII secret and an invalid-character rejection. 3 tests.
- **EDIT** `app/src/main/java/rx/beta/blocker/engine/EntryMapper.kt`: `detail(...)` now fills `EntryDetail.totpSecret` from the entry's `otpModel`: the base32 of a TOTP model (temporary CharArray wiped after copying), empty for no OTP, HOTP, or anything not TOTP. `summaries` untouched.
- **EDIT** `app/src/main/java/rx/beta/blocker/engine/KdbxVaultRepository.kt`:
  - `totp(id)`: reads the `OtpElement` ONCE inside one `engine.read` when collection starts; the tick loop then never touches the engine, so a save or sync never blocks the countdown. Entries without OTP, HOTP entries, and elements with a null secret emit nothing. Each tick reads the clock once and derives code AND seconds-remaining from that single read (the card's rule); the RFC 6238 code comes from the engine's fixed-time API `getTotpRfc6238Token(secret, period, time, digits, algorithm)` + `formatTokenString` (same functions the vectors test exercises). Steam keeps `element.token` (no fixed-time variant exists; within microseconds of `now`, a boundary race lasts at most one tick — noted as an assumption). Token CharArrays wiped each tick. `flowOn(Dispatchers.Default)`. Ticks align to whole seconds: `delay` waits out the remainder of the current second.
  - `save(EntryDetail)`: handles `totpSecret` per task 2, in this order: blank → `Clear`; same-as-current ignoring spaces/case/trailing `=` (D18) → `KeepExisting`; `otpauth://` → parse with the engine's own `parseOTPUri`; otherwise base32 with defaults (SHA1, 6 digits, 30 s) via `OtpElement().apply { setBase32Secret(...); type = OtpType.TOTP }` (setting `type` assigns the RFC6238 defaults through `OtpElement`'s `tokenType` setter, read and verified). `Invalid` throws `InvalidInputException` BEFORE anything is mutated (classified before the `engine.write` block body mutates; the exception passes through the new dedicated catch, so no `dirty` state and the entry is untouched). Everything else about the Phase 3 save is unchanged (still starts from the current raw entry info; the five-field rule becomes six; custom fields, attachments, history preserved).
  - `applyTotpVerdict(info, verdict)`: the write-side rule, per verdict:
    - `KeepExisting`: `otpModel = null` so `saveEntryInfo` does not rebuild the `otp` field; the raw OTP fields riding in `customFields` (raw = true) then pass through to the file byte-identical — digits, period, algorithm, issuer and every legacy `TimeOtp-*` / `HmacOtp-*` field untouched.
    - `Clear`: `otpModel = null` AND every raw OTP field stripped from `customFields` via `Field.isOTP()` (covers `otp`, `TOTP Seed`, `TOTP Settings`, all `TimeOtp-*`, all `HmacOtp-*`), so nothing OTP-related survives.
    - `OtpAuthUri`: old raw fields stripped (a stale legacy secret must not linger next to the new model), model set from the engine's parsed element. A parse failure (or null secret) throws `InvalidInputException` with the fixed sentence "That link could not be read. Check that it is a complete otpauth link."
    - `Base32`: old raw fields stripped, model set; `setBase32Secret` failure throws "That secret could not be used. Check it for typos."
    - Wipes: the `currentBase32` CharArray is zeroed after classification; `verdict.secret` is converted to CharArray at the single call site of `setBase32Secret` and not retained.
  - `createNew`: classifies with `currentBase32 = null` (a new entry has no existing OTP), so the same five-case rule applies before anything is created.
- **EDIT** `app/src/main/java/vault/ui/VaultRoot.kt` (minimal): the save catch now distinguishes `InvalidInputException` (show its fixed-sentence message) from everything else (fixed "Could not save"). Busy guard and close-on-success unchanged. No new imports (`InvalidInputException` is in the same package).
- **EDIT** `app/src/main/java/vault/ui/EditPanel.kt` (minimal): the TOTP field is now `masked = true` (the `VaultTextField` masked mode, already present in `VaultPrimitives.kt`), placeholder now says "Base32 secret or otpauth link". Leaving it unchanged is the `KeepExisting` rule on the engine side, verified by `TotpEditTest`. No restyling, no logging.
- **NOT EDITED** `app/src/main/java/vault/ui/EntryPanel.kt`: verified against the card: the `482 917` format comes from `TotpCopyField` (6-digit codes get a space after 3 digits; other lengths show as-is) and the copy passes raw `totp.code` (no space) through `copyField("TOTP", totp.code)`. Already correct; "only if a fix is needed" — none was.
- **NOT EDITED** `FakeVaultRepository.kt`, `MainActivity.kt`, sync/Koofr/importer files: out of the card's scope.

## The `raw` decision (the card asked for it)

`getEntryInfoFrom` populates `entryInfo.otpModel` in **both** flavors — the assignment `entryInfo.otpModel = getOtpElement()?.otpModel` (DatabaseInfo.kt line 118) runs before the `if (!raw)` branch, and the raw branch only swaps `customFields` for generated ones. So `raw = false` (the flavor `detail()` already used) keeps the field populated and keeps `summaries` untouched. Kept `raw = false` for the read side (`EntryMapper.detail`) and `raw = true` for the edit path (Phase 3's rule), which is what makes `KeepExisting`/`Clear` work at all: the raw flavor's customFields carry the original `otp` field and legacy OTP fields through the update, so nulling `otpModel` means "do not rebuild the field" and stripping `isOTP()` fields means "remove it".

## Signature table (every engine signature relied on, with its source file)

| Signature | Read in |
|---|---|
| `OtpElement(var otpModel: OtpModel = OtpModel())` (data class) | `database/.../otp/OtpElement.kt` |
| `OtpElement.getBase32Secret(): CharArray` | `OtpElement.kt` |
| `OtpElement.setBase32Secret(secret: CharArray)`, throws `IllegalArgumentException` | `OtpElement.kt` |
| `OtpElement.type`, `.tokenType`, `.digits`, `.period`, `.algorithm`, `.secret` (getters/setters delegating to `otpModel`) | `OtpElement.kt` |
| `OtpElement.token: CharArray` | `OtpElement.kt` |
| `OtpType { HOTP, TOTP }`, `OtpTokenType { RFC4226, RFC6238, STEAM }` | `OtpElement.kt` |
| `TokenCalculator.getTotpRfc6238Token(secret: ByteArray?, period: Int, time: Long, digits: Int, algorithm: HashAlgorithm): Int` | `otp/TokenCalculator.kt` |
| `TokenCalculator.formatTokenString(token: Int, digits: Int): CharArray` | `otp/TokenCalculator.kt` |
| `TokenCalculator.HashAlgorithm { SHA1, SHA256, SHA512 }` | `otp/TokenCalculator.kt` |
| `OtpEntryFields.parseOTPUri(otpUri: String): OtpElement?` | `otp/OtpEntryFields.kt` |
| `Field.isOTP(): Boolean` (`OtpEntryFields.Field.isOTP` extension) | `otp/OtpEntryFields.kt` |
| `EntryInfo.otpModel: OtpModel?`, `EntryInfo.customFields: MutableList<Field>`, `EntryInfo.password: CharArray` | `model/EntryInfo.kt` |
| `DatabaseInfo.getEntryInfoById(entryId, raw: Boolean = false): EntryInfo?` | `model/DatabaseInfo.kt` |
| `DatabaseInfo.getEntryInfoFrom(entry, raw): EntryInfo` — populates `otpModel` in both flavors | `model/DatabaseInfo.kt` |
| `DatabaseInfo.saveEntryInfo` (private companion ext) — rebuilds `otp` field from `newEntryInfo.otpModel` via `OtpEntryFields.buildOtpField` + `setOtp` when non-null; `removeAllFields()` + `addExtraFields(customFields)` re-adds what customFields carry | `model/DatabaseInfo.kt` |
| `Entry.getOtpElement(): OtpElement?` | `database/element/Entry.kt` |
| `VaultEngine.read(block: (DatabaseInfo) -> T): T?`, `VaultEngine.write(block)` | `app/.../engine/VaultEngine.kt` |
| `classifyTotpInput(raw: String, currentBase32: String? = null): TotpInput` | `app/.../engine/EntryRules.kt` |
| `TotpInput { Clear, KeepExisting, OtpAuthUri(uri), Base32(secret), Invalid(reason) }` | `EntryRules.kt` |

## Verified (commands run, honestly)

- Real Kotlin compiler 2.0.0 (GitHub release `kotlin-compiler-2.0.0.zip`), real JUnit 4.13.2 + Hamcrest 1.3, real coroutines jar, on this session's machine: compiled `TokenCalculator.kt`, `CodecUtil.kt`, `EntryRules.kt`, `VaultRepository.kt`, `TotpEdit.kt` and both new test files — **exit 0**. Ran `JUnitCore TokenCalculatorRfc6238Test TotpEditTest`: **OK (11 tests)**. The RFC 6238 Appendix B vectors pass at the engine's own API.
- Proved the tests bite: mutation 1 (blank-on-HOTP guard flipped to `Clear`) → 2 TotpEditTest failures. Mutation 2 (token offset `and 0xF` → `and 0x7` in `TokenCalculator`) → RFC vector test failure. Both mutations fail loudly.
- `./gradlew testDebugUnitTest`: **not run** (no Android SDK).
- Full-module compile: attempted with Robolectric `android-all-13` + BouncyCastle 1.80 (+bcpkix) on the classpath; stage-1 (crypto+database) fails on `NativeAESCipherSpi` / `NativeArgon2KeyTransformer` (an external AAR not in the repo), `kotlinx-parcelize` plugin and joda-time — not fetchable here, so `KdbxVaultRepository.kt`, `EntryMapper.kt` and the two UI files are **compile-unverified**; their edits were checked by reading every used signature in source (table above) plus brace/paren balance and unused-import scans.
- Control characters: `grep -P '[\x00-\x08\x0B\x0C\x0E-\x1F]'` over all changed files — none (escapes only).
- Scope: `git status` listed exactly the 8 files in the card's scope, nothing else.

## Not done / next

- The Aegis import is card 4B's; deliberately not built.
- Steam tokens work through `element.token` but the "same clock read" rule is met exactly only for RFC 6238 tokens (documented assumption above).

## Deviations from the card or plan

- The card's task-2 ordering ("blank: otpModel = null" first) would wipe undisplayed OTP (HOTP etc.) on every ordinary edit. I kept the ordering for displayable TOTP and added the guard for undisplayed OTP (blank field on such an entry → `KeepExisting`, with tests). If the reviewer prefers the card's literal wording, it is a two-line change in `TotpEdit.classify`.
- `classifyTotpInput`'s `OtpAuthUri` is a prefix check; the engine's `parseOTPUri` may still reject (bad URI shape, unparsable secret) — handled as `InvalidInputException` with fixed text.
- The card allowed editing `EntryPanel.kt` "only if a fix is needed" — it was already correct, so untouched.

## Questions

1. **Steam "same clock read"**: no fixed-time Steam API exists in `TokenCalculator`. Options: (a) as built — Steam uses `element.token`'s internal clock; (b) add a fixed-time Steam function to `TokenCalculator` (touches `database/`, which this card forbids). Recommendation: (a). Assumption used: (a).
2. **Blank field on a HOTP entry**: (a) `KeepExisting` (as built, with tests); (b) literal card wording (`Clear`). Recommendation: (a). Assumption used: (a).
3. **Display of non-6-digit codes**: the card says "for non-6-digit codes show the code as is". `EntryPanel` already does that. No action; noted so the reviewer knows it was checked, not missed.

## Owner actions needed

- `./gradlew testDebugUnitTest` (the two new test classes plus the existing suite).
- Device acceptance: RFC test secret shows the same code as `oathtool` at the same instant; countdown/code rollover agree; add/change/remove in the Edit panel reflected in KeePassXC's `otp` field; no secret in logcat.
