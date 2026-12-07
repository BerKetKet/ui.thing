# rules-fixes

Done:
- D17: `generatePassword` clamps the length to 3..256 (`MAX_GENERATED_PASSWORD_LENGTH`, documented in the KDoc).
- Hardening: `internal generatePasswordChars` fills and returns the `CharArray`; `internal useThenWipe` zeroes it after use, also on an exception. `generatePassword` is the two combined. The returned `String` still cannot be wiped.
- D18: `classifyTotpInput` ignores spaces, case and trailing "=" on both sides when comparing with the current secret. Input that is only "=" never counts as a match.

Verified: no Android SDK. Kotlin compiler 2.0.0 compiled `engine/`, `importer/`, `sync/`, `vault/ui/VaultRepository.kt` and the tests under `rx/beta/blocker`; real JUnit 4.13.2: `OK (197 tests)`, with the other tasks' `@Ignore`d tests still ignored. 15 deliberate breakages of the changed code in a scratch copy: 14 failed the tests. The survivor is expected: if `generatePassword` stops calling `useThenWipe`, no test can tell, because the array never leaves the function. So the wipe is tested on the helper, and its use by `generatePassword` is checked only by reading the code. `./gradlew testDebugUnitTest`: not run.

Test changes beyond adding tests:
- `hugeLength...`: `@Ignore` removed; now expects exactly 256 (the old "at most 65536" was looser than D17), with a 5 s timeout.
- `everyRequestedLengthIsHonoured`: range 3..300 became 3..256. The old range contradicts D17.
- `reasonsNeverQuoteTheInput`: compares against the real current secret and adds a padded near-miss.

Not done / next: nothing in this card.

Deviations from the card or plan: none.

Questions: none.

Owner actions needed: take the zip; `./gradlew testDebugUnitTest` when convenient.
