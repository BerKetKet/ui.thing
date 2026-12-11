# phase-6e-autofill-totp

Done: the two-factor fill path. On a page whose only fillable box is a one-time-code field (no password field on the page), the owner taps the code box and Digitalis offers the current authenticator code of the matching entry: one dropdown row per matching entry that HAS a TOTP secret, the row titled with the entry name and the fixed second line "Authenticator code" (never the code itself), the filled value the current six-or-more-digit code computed at response time through the existing TOTP code path. Locked behaviour is the same as every other fill: one authentication row over the page, the fingerprint prompt, then the code fills — no jump to the app. A page with a password field never yields an OTP key (the password path is untouched); a bare search box, phone-number box or numeric box with no OTP signal gets no row; no save offer is ever attached to an OTP page; Digitalis's own package is never filled (pre-existing check, unchanged). D25 matching rules are unchanged — an OTP fill uses exactly `EntryMatcher.pickMatches` + `orderWithPreferred`.

Branch `task/phase-6e-autofill-totp` created from `de-google` at `f40e65c` ("docs: card 6E"). Pushed after each finished step. No new dependency; `minSdk` stays 28 (D24); no Gradle file touched.

## Files

- CHANGED `app/src/main/java/rx/beta/blocker/autofill/FieldClassifier.kt` (pure):
  - `Fields` gains `val otpKey: Int? = null` (defaulted, so every existing caller and test keeps compiling — verified by running the untouched 6B/6C tests against the new class).
  - `classify` now has a third outcome: when there is NO password field and no standalone username field, an OTP-only `Fields(usernameKey = null, passwordKey = null, otpKey = k)` is returned when some node is VISIBLE, FOCUSED and a one-time-code field. A page that has a password field takes the exact 6B path and never yields an OTP key.
  - New signals (`isOtpField`): autofill hint `smsOTPCode` or `one-time-code`; `htmlAutocomplete` containing `one-time-code`; idEntry or hint containing `otp`, `2fa`, `mfa`, `totp`, `verification`, `authenticator`, or the exact words `code` or `token` as whole words (letter runs split on non-letters: `my_code_box` matches, `zipcode` does not); a focused numeric field (htmlType `tel`/`number` or inputType class number/phone) counts ONLY together with one of the text signals — never alone.
  - Exclusions: an idEntry/hint containing `zip`, `post`, `promo`, `coupon`, `country` or `area` is never an OTP signal, and the exclusion wins over the token words (`area_code`, `country_totp_field` and `Promo code` are all refused). The card's examples (`zipcode`, `promocode`, `country_code`, `postcode`) are covered by those substrings and by the whole-word rule.
  - Added `INPUT_CLASS_PHONE` (0x00000003, `TYPE_CLASS_PHONE` from `android.text.InputType`, AOSP value) next to the existing constants.
- NEW `app/src/main/java/rx/beta/blocker/autofill/OtpPick.kt` (pure): `object OtpPick { fun withOtp(matches: List<UrlEntry>, otpIds: Set<String>): List<UrlEntry> }` keeps only the matches whose id is in the set of entries that HAVE a TOTP secret, order unchanged.
- NEW `app/src/test/java/rx/beta/blocker/autofill/OtpPickTest.kt`: 7 tests (filtering, order preservation, empty inputs, harmless extra ids).
- CHANGED `app/src/test/java/rx/beta/blocker/autofill/FieldClassifierTest.kt`: +12 OTP tests — every signal on its own (hints, autocomplete, each id token, whole-word `code`/`token`), every exclusion, the numeric-with-signal and numeric-alone cases (number class, phone class, htmlType `tel` and `number`), the bare focused text/search box, unfocused and invisible refusals, the password-page-never-OTP case, two candidates with the focused one winning, and the `otpKey` default-null compatibility. All 24 pre-existing 6B/6C tests are unchanged and green.
- CHANGED `app/src/main/java/rx/beta/blocker/engine/EntryMapper.kt` — the ONE helper this card allows in this file: `fun otpIds(database: DatabaseInfo): Set<String>`, the ids of visible entries that carry an OTP definition. Cheap and password-free by construction: the same `walkVisible` walk as `summaries`/`urlRows`, `entry.getOtpElement()` (raw OTP fields only — the password and notes are never decoded), an entry counts when the element is TOTP with a non-null secret (exactly the definition `repository.totp(id)` uses before it starts emitting), and the parsed element is `clear()`ed per entry (constraint 5). Nothing else in `engine/` was touched.
- CHANGED `app/src/main/java/rx/beta/blocker/autofill/AutofillVault.kt`:
  - `suspend fun otpIds(): Set<String>?` — the helper above inside one `engine.read`, null when locked.
  - `suspend fun totpCode(id: String): String?` — the CURRENT code of an entry's TOTP. NOT a second implementation: it reuses the existing TOTP code path `repository.totp(id)` uses (see below). Token CharArrays and the element's decoded secret are wiped after use (constraint 5); a blank or absent code is null.
  - `findEntryById` (private) — locates an entry by UUID string inside the engine read, the same id form `otpIds` produces.
- CHANGED `app/src/main/java/rx/beta/blocker/autofill/DigitalisAutofillService.kt`:
  - `buildResponse`: an OTP-only `Fields` follows the existing flow — the target's web origin comes from the OTP node (`originKey` gains the `fields.otpKey` fallback), the locked response is the same single auth row with `fillableIds` now including the OTP id and the same flow memory (`AutofillFlow.lastKey` remembered before any dataset event can arrive), the open response is the same preferred-first ordering with the candidate list filtered by `OtpPick.withOtp(matches, autofillVault.otpIds())`. Datasets: one per matching entry that has a TOTP secret.
  - `otpDataset(entry, otpId)` (new): the row shows the entry title + the fixed string `autofill_otp_code` ("Authenticator code") — NEVER the code; the value is the current code at response time; a null code skips the row (never an error, never a message). `Dataset.Builder.setId(entry.id)` is kept so a DATASET_SELECTED event still promotes the entry on the next page of the same site.
  - No save offer on OTP pages: `saveInfoFor` is not called and no `SaveInfo` is attached when `fields.otpKey != null` (the client state bundle still is, as before). "Never offer for Digitalis's own package" is the pre-existing step-2 check, unchanged.
  - `authIntentSender` gains an `otpId: AutofillId? = null` parameter and the `EXTRA_OTP_ID` extra; the existing extras are untouched, so every old launch still works.
  - Codes are short-lived: if the dataset is chosen more than a few seconds after the response was built, the framework still fills what it has (an expired code). Accepted per the card; the owner sees the countdown in the app and can re-tap.
- CHANGED `app/src/main/java/rx/beta/blocker/autofill/AutofillAuthActivity.kt`: reads the new `EXTRA_OTP_ID`; the malformed-launch check becomes "never all three ids null"; `fillAndFinish` handles the OTP case after unlock the same way as the service — it re-runs matching for the carried target, filters to OTP-bearing entries, builds one dataset each (title + "Authenticator code" + the current code), never attaches a `SaveInfo`, arms the idle lock on success, and answers canceled with the existing fixed no-match toast otherwise. The existing username/password paths are unchanged.
- CHANGED `app/src/main/res/values/strings.xml`: one new fixed string `autofill_otp_code` = "Authenticator code".

## How the code is computed and which function is reused

The card says: reuse the TOTP path behind `repository.totp(id)`, do not write a second implementation. That path (`engine/KdbxVaultRepository.kt`, `override fun totp(id: String): Flow<TotpState>`) does, per emission:

1. `entry.getOtpElement()` once, under the engine mutex (returns null for no OTP/HOTP),
2. refuses an element whose `secret == null` (an otp URI whose secret did not parse),
3. computes `TokenCalculator.getTotpRfc6238Token(element.secret, element.period, now, element.digits, element.algorithm)` with `now = System.currentTimeMillis() / 1000`, formats it with `TokenCalculator.formatTokenString(..., digits)` (STEAM token types use `element.token` instead), and wipes the token CharArray.

`AutofillVault.totpCode(id)` runs EXACTLY that computation inside one `engine.read`: `getOtpElement()`, the same TOTP + non-null-secret + non-blank checks, the same `TokenCalculator.getTotpRfc6238Token` + `formatTokenString` calls with the same arguments, the same STEAM branch, the same wipes. No second HMAC, no second base32 decoder, no second code path — the same `com.kunzisoft.keepass.otp.TokenCalculator` the repository uses.

Why not literally collect the Flow's first emission with a timeout (the card's alternative)? The Flow emits forever (one emission per second) and reads the element once at collect time; taking the first emission would need `withTimeout` + `first()` + a second engine-mutex round trip inside the fill budget, and gives the identical value: the first tick and `totpCode` both read the clock once and run the same fixed-time vector API. Computing the first tick's value directly is the same function with less machinery; the report records this as a deliberate equivalence, and the owner check (2) verifies it on device: the filled code must match what the entry panel shows at the same moment.

`EntryMapper.otpIds` deliberately uses the SAME definition (`getOtpElement()` + `OtpType.TOTP` + `secret != null`), so the ids offered in the dropdown are exactly the ids `totpCode` can answer for — an id can never appear in the dropdown and then fail at dataset time unless the vault locked in between (then the row is skipped, no error).

## The OTP signals and why the exclusions exist

Signals (any one is enough), from the card's list:
- autofill hint `smsOTPCode` or `one-time-code` (the strings apps/WebView actually report for one-time-code boxes),
- `htmlAutocomplete` containing `one-time-code` (the HTML attribute pages like GitHub's 2FA box carry),
- idEntry or hint containing `otp`, `2fa`, `mfa`, `totp`, `verification`, `authenticator`,
- the exact words `code` or `token` as whole words (split on non-letters, so `my_code_box` and `verification-code-2` match),
- a focused numeric field (htmlType `tel`/`number`, inputType class number or phone) ONLY together with one of the text signals above.

Exclusions and their reasons: `zip`, `post`, `promo`, `coupon`, `country`, `area` are all real "code" boxes that are not authenticator boxes (zip codes, post codes, promo/coupon codes, country and area calling codes). Matching the bare word `code` inside `zipcode` or `country_code` would offer an authenticator code into a shipping form; matching `token` in anything containing `promo` would do the same at checkout. So the substrings exclude the whole id/hint, and the whole-word rule keeps `code` from matching inside `zipcode` (no word boundary there). A bare focused text or numeric box with NO signal is never an OTP field: that is the search-box and phone-number-box rule — the phone box is numeric exactly like an OTP box, so the keyboard alone cannot be the signal.

## Signature table (every framework call the touched code uses; where it was confirmed)

Pre-existing calls the touched code keeps using were re-read from the current sources in 6B/6C/6D; the new/changed lines in 6E are:

| Call (exact signature) | API | Confirmed at |
| --- | --- | --- |
| `Intent.putExtra(name: String!, value: Parcelable?)` (the `EXTRA_OTP_ID` extra; `AutofillId` implements `Parcelable`) | 11 | developer.android.com/reference/android/content/Intent#putExtra(android.content.String,%20android.os.Parcelable) |
| `Intent.getStringExtra(name: String!): String?` and the typed/deprecated `getParcelableExtra<T>(name)` (existing, re-checked for the three-id launch check) | 11/13/33 | developer.android.com/reference/android/content/Intent |
| `Dataset.Builder(presentation: RemoteViews)`; `Dataset.Builder.setId(id: String!)`; `Dataset.Builder.setValue(id: AutofillId!, value: AutofillValue!)` (deprecated in favour of API 33 `setField`; minSdk 28, so setValue is the only cross-device form — same suppression as 6B) | 26 | developer.android.com/reference/android/service/autofill/Dataset.Builder |
| `AutofillValue.forText(value: CharSequence!): AutofillValue!` | 26 | developer.android.com/reference/android/view/autofill/AutofillValue#forText(android.content.CharSequence) |
| `RemoteViews.setTextViewText(viewId: Int, text: CharSequence?)` (the "Authenticator code" second line) | 1 | developer.android.com/reference/android/widget/RemoteViews#setTextViewText(android.content.String,%20java.lang.CharSequence) |
| `FillResponse.Builder.setAuthentication(ids: Array<AutofillId!>, intentSender: IntentSender, presentation: RemoteViews)` — locked OTP row, ids = [otpId] (existing, re-checked: the ids array is `Array<AutofillId!>`, any length ≥ 1) | 26 | developer.android.com/reference/android/service/autofill/FillResponse.Builder#setAuthentication(android.view.autofill.AutofillId[],%20android.content.IntentSender,%20android.widget.RemoteViews) |
| `View.AUTOFILL_HINT_*` values: `username`, `emailAddress`, `newUsername`, `password` (existing constants, re-checked: the public constant set in the current `View` reference is EMAIL_ADDRESS, NAME, USERNAME, PASSWORD, PHONE, POSTAL_ADDRESS, POSTAL_CODE, CREDIT_CARD_NUMBER, CREDIT_CARD_SECURITY_CODE, CREDIT_CARD_EXPIRATION_{DATE,MONTH,YEAR,DAY}). **There is no public `AUTOFILL_HINT_SMS_OTP_CODE` constant** (checked developer.android.com/reference/android/view/View and AOSP `View.java` tags android-13.0.0_r74 and android-16.0.0_r1: the literal `smsOTPCode` appears in neither, and the current public reference lists no SMS/OTP hint), so the card's `smsOTPCode` is matched as the plain string literal it names, in the classifier's Android-free hint table next to the other literals — exactly how the existing file already holds `password`/`username`/`emailAddress`/`newUsername` | strings | developer.android.com/reference/android/view/View#AUTOFILL_HINT_USERNAME and AOSP sources as above |
| `android.text.InputType`: `TYPE_CLASS_NUMBER` = 0x00000002, `TYPE_CLASS_PHONE` = 0x00000003 (new constant held), `TYPE_CLASS_TEXT` = 0x00000001 — verified values | 1 | developer.android.com/reference/android/text/InputType and AOSP `InputType.java` (same values as the existing 6B constants, which the 6B report already verified) |
| `Entry.getOtpElement(): OtpElement?`, `OtpElement.type`/`secret`/`period`/`digits`/`algorithm`/`tokenType`/`token`, `OtpElement.clear()`, `OtpType.TOTP`, `OtpTokenType.STEAM`, `TokenCalculator.getTotpRfc6238Token(secret: ByteArray?, period: Int, time: Long, digits: Int, algorithm: HashAlgorithm): Int`, `TokenCalculator.formatTokenString(token: Int, digits: Int): CharArray` — all read from the repo's own sources (`database/src/main/java/com/kunzisoft/keepass/...`), the same signatures `KdbxVaultRepository.totp` uses | engine | repo source (read line by line; listed as engine-internal, not framework) |
| Compose imports in the touched activity (`setContent`, `collectAsState`, `getValue`, `OnBackPressedCallback`) — unchanged from 6C/6D, not touched by this card's edits | — | repo source |

No framework call above API 28 was added (the only API-level branch in the touched code, `FLAG_DELAY_SAVE` at API 29, is 6D's and untouched), so no new guards were needed; minSdk stays 28.

## Verified (commands run and what they printed)

- `./gradlew testDebugUnitTest`: **not run** (no Android SDK in this environment — the normal case per `docs/WORKFLOW.md`; the owner runs it after the branch is merged).
- Pure files compiled and tested with Kotlin 2.0.0 (kotlinc, `kotlin-compiler-2.0.0.zip` from GitHub releases) + JUnit 4.13.2 + hamcrest-core 1.3 on a JRE 17 host:
  - compiled: `FieldClassifier.kt`, `EntryMatcher.kt`, `OtpPick.kt`, `FlowMemory.kt` + the four test files `FieldClassifierTest.kt`, `EntryMatcherTest.kt`, `OtpPickTest.kt`, `FlowMemoryTest.kt` — exit 0, no warnings beyond the informational ones;
  - `org.junit.runner.JUnitCore FieldClassifierTest OtpPickTest EntryMatcherTest FlowMemoryTest` → **`OK (74 tests)`**. Split: FieldClassifierTest 36 (24 pre-existing, untouched + 12 new OTP tests), EntryMatcherTest 21, OtpPickTest 7 (new), FlowMemoryTest 10. The pre-existing tests were NOT modified (only appended to), so the run doubles as the "existing classifier tests unchanged and green" check.
- Mutation bites (each on a scratch copy of `FieldClassifier.kt`, compiled and run against the same test file):
  1. removed the `OTP_EXCLUDED_SUBSTRINGS` guard → `Tests run: 36, Failures: 2` (`otpExcludedIdNamesNeverMatch` and `otpExcludedSubstringsBeatTokenWords` both fail — `zipcode`/`areacode`/`Promo code` would be offered a code);
  2. removed the `focused` requirement from `pickOtpField` → `Tests run: 36, Failures: 2` (`otpUnfocusedOrInvisibleNeverYieldsOtp` and `otpTwoCandidatesFocusedOneWins` fail);
  3. made a password-bearing page still check OTP (dropped the early 6B return) → `Tests run: 36, Failures: 1` (`passwordPageNeverYieldsOtpKey` fails).
- Android-side syntax pass (no Android SDK): the four touched Android/engine files compiled with kotlinc; all errors are the expected unresolved-Android/engine cascades (no `android.*`/`androidx.*`/`com.kunzisoft.*` on the classpath). A **differential compile** against the base versions (same four files from `de-google`) compared the error kinds: the only NEW kinds are the two `suspend fun ... should be called only from a coroutine` diagnostics for `otpIds()`/`totpCode()` — cascade artifacts of the unresolved `lifecycleScope`/`buildResponse` context in that host pass, resolved in the real build (both calls sit inside `lifecycleScope.launch { }` / the suspend `buildResponse`, exactly like the pre-existing `urlEntries()`/`credentials()` calls, which show the same class of error in the same base-vs-new diff). No other new error kind appeared; no syntax errors.
- Checked the KDoc rule: no `*` followed by `/` inside any KDoc in the touched files (grep clean).
- Scope check: `git status` after each step listed only the card's files.

## Not done / next

- The owner checks after the build (the card's five): the 2FA page tap, the code matching the entry panel, the locked flow, the search/phone boxes, and the logcat leak grep (`read -rs frag; adb logcat -d | grep -ciF -- "$frag"; unset frag` prints 0). None of these can run here (no device).
- Inline keyboard suggestions for OTP codes, save-flow edge cases on 2FA pages (deliberately absent: no SaveInfo on OTP pages at all), and a manual picker are still later cards, unchanged.

## Unverified / assumptions

- `AUTOFILL_HINT_SMS_OTP_CODE`: the current public `View` reference and the AOSP tags checked (android-13.0.0_r74, android-16.0.0_r1) contain no such public constant and no `smsOTPCode` literal. The card names the value, so the classifier matches the literal `smsOTPCode` (and `one-time-code`) from its Android-free hint table. Assumption used: a page that reports the hint will report it as that literal; if some browser instead reports an HTML attribute, the htmlAutocomplete and id-token signals cover the realistic pages. If the reviewer knows a build reporting a different literal, it is a one-line addition to the hint table.
- The exact second-line wording is the card's fixed "Authenticator code" (resource `autofill_otp_code`), so no localization question arises.
- `getParcelableExtra` in `AutofillAuthActivity` keeps the pre-existing typed/deprecated handling (`@Suppress("DEPRECATION")` around the untyped form below API 33 — unchanged from 6C, only the number of ids read changed).
- The fill budget: OTP adds one `engine.read` (the id walk) plus one short read per dataset to the 3-second fill path; with ≤ 20 datasets each read is an in-memory element parse (no file I/O), well inside the budget on the devices in question — not measurable here, flagged for the owner check if a slow page ever shows no row.

## Deviations from the card or plan

- The card offers "if it only exists as a Flow, take the first emission with a timeout". `repository.totp(id)` exists as a Flow, but its first emission and a direct first-tick computation are the same value through the same functions (documented above); `totpCode` computes the first tick directly inside one engine read to avoid a second mutex round trip and per-second Flow allocations inside the fill budget. The reused functions, arguments and checks are identical; only the loop-around-them is absent. Recorded here for the reviewer; if the reviewer prefers the literal Flow-collect form, it is a local change to `AutofillVault.totpCode`.
- `EntryMapper.otpIds` also requires `element.secret != null` (the Flow's own precondition for emitting anything) and skips blank codes; this is stricter than the card's "carry an OTP definition" wording and matches what can actually produce a code — recorded as an interpretation, not a silent loosening.
- Everything else (signals, exclusions, dataset shape, locked flow, no-save-on-OTP, extras compatibility, D25/D20 unchanged) is as the card says.

## Questions

- none blocking; the two interpretations above (Flow-vs-first-tick equivalence, "has OTP" = "TOTP with a parseable secret") are stated in Deviations with the reasoning, and the owner check (2) validates the produced code on device regardless of which form is preferred.

## Owner actions needed

- The card's five checks after `./gradlew installDebug` (listed in "Not done / next"), on the test vault per D20.
