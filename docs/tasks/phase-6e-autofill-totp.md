# Task card: phase-6e-autofill-totp

Read `AGENTS.md`, `docs/WORKFLOW.md`, `docs/EXECUTION-PLAN.md` section 0 and D17, D20, D23, D25, D26, D28, then `docs/reports/phase-6b`, `6c` and `6d` and all of `app/src/main/java/rx/beta/blocker/autofill/` (service, `StructureWalker`, `FieldClassifier`, `EntryMatcher`, `AutofillVault`, `AutofillAuthActivity`, `AutofillUnlockFlow`), plus `engine/KdbxVaultRepository.kt` (`totp(id)`), `engine/EntryMapper.kt` and `vault/ui/VaultRepository.kt` (`TotpState`, `EntryDetail.totpSecret`). Read every signature from source.

**Android API rule:** confirm every framework call on developer.android.com before using it (name, parameter types, nullability, API level), list them in the report, guard anything above API 28, check Compose imports, never write `*` followed by `/` inside a KDoc.

Branch `task/phase-6e-autofill-totp` from `de-google` (reuse your existing clone: `git pull origin de-google`). Push only your branch. Commit and push after each finished step. Run `./gradlew testDebugUnitTest` if you can; otherwise compile and run the pure files with kotlinc plus JUnit and say which files you could not compile. Paste the branch's commit list and changed paths FIRST in your final message.

## Goal
On a two-factor page the owner taps the code box and Digitalis offers the current authenticator code of the matching entry (the entries already hold TOTP secrets), fills it, and nothing else. Same locked behaviour as every other fill (fingerprint prompt over the page, no jump to the app).

## Scope

### 1. Pure: OTP field detection (`FieldClassifier.kt`, tests in `FieldClassifierTest.kt`)
- New result shape: add `val otpKey: Int?` to `Fields` (default null so existing callers and tests keep compiling). `classify` returns an OTP-only `Fields(usernameKey = null, passwordKey = null, otpKey = k)` when there is NO password field and a visible, FOCUSED node is a one-time-code field. A page that has a password field never yields an OTP key (the password path stays exactly as it is).
- One-time-code signals (any): autofill hint `smsOTPCode` or `one-time-code`; htmlAutocomplete containing `one-time-code`; idEntry or hint containing `otp`, `2fa`, `mfa`, `totp`, `verification`, `authenticator`, or the exact tokens `code` or `token` as whole words (split on non-letters; `zipcode`, `promocode`, `country_code`, `postcode` and anything containing `zip`, `post`, `promo`, `coupon`, `country`, `area` are NOT signals); a focused numeric field (htmlType `tel`, `number` or inputType class number) only counts together with one of the text signals above. A bare focused text or numeric box with no signal is never an OTP field (search boxes, phone number boxes).
- Tests: every signal, every exclusion above, password page never yields OTP, unfocused never yields OTP, invisible never yields OTP, plus all existing classifier tests unchanged and green. Include mutation bites you ran (name the failing tests).

### 2. Pure: TOTP candidate choice (new `autofill/OtpPick.kt`, tests)
- `fun withOtp(matches: List<UrlEntry>, otpIds: Set<String>): List<UrlEntry>` keeps only matches whose id is in the set of entries that HAVE a TOTP secret, order unchanged. Tests.

### 3. Service and auth activity
- `DigitalisAutofillService.buildResponse`: an OTP-only `Fields` follows the existing flow: same target and origin rules (origin from the otp node), same locked response (single auth row, ids = the otp id), same open response with the preferred-first ordering and flow memory. Datasets: one per matching entry that has a TOTP secret. The dropdown row shows the entry title and the fixed second line "Authenticator code" (never the code itself). The dataset's value is the CURRENT six-or-more-digit code computed at response time from the entry's secret through the existing TOTP code path used by `repository.totp(id)` (find how it computes the code; reuse it, do not write a second TOTP implementation; if it only exists as a Flow, take the first emission with a timeout). Codes are short-lived: if the dataset is chosen more than a few seconds later the framework still fills what it has, which is accepted; say so in the report.
- Need to know which matching entries have a TOTP secret without decoding passwords: add ONE helper in `EntryMapper.kt` (allowed in this card) that returns the ids of visible entries that carry an OTP definition, cheap, no password decoding.
- `AutofillAuthActivity`: handle the OTP case the same way after unlock (it re-runs matching for the carried target; carry the otp id in a new extra; keep the existing extras working).
- No save offer on OTP pages (no `SaveInfo`). Never offer for Digitalis's own package. D25 matching rules unchanged.
- Never log; no code, secret, title or URL in any message, extra, toast or client state.

### 4. Report
`docs/reports/phase-6e-autofill-totp.md`: signature table with pages checked, unverified list, how the code is computed and which function you reused, what the OTP signals are and why the exclusions exist, and anything you could not verify.

## Hard rules
Do not edit `AppGate.kt`, `KdbxVaultRepository.kt`, `AppContainer.kt`, `MainActivity.kt`, `engine/*` (except the one helper in `EntryMapper.kt`), `sync/*`, `koofr/*`, `importer/*`, `unlock/*`, `vault/ui/*`, gradle files or plan docs. Test vault only (D20).

## Owner checks after the build
1. Give a test entry a TOTP secret (any base32), URL `https://authenticationtest.com`. On a page with a code box (any test site with 2FA, or a local test page served from your PC over https is not required: use a real throwaway account) tap the code box: a Digitalis row titled with the entry and "Authenticator code" appears.
2. Tap it: the current code fills, and it matches what the entry panel shows.
3. Locked: the fingerprint prompt appears over the page, then the code fills.
4. A search box and a phone-number box on other pages get no row.
5. `read -rs frag; adb logcat -d | grep -ciF -- "$frag"; unset frag` prints 0.
