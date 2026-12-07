# review-pure-code (final, completed by the reviewer from the session's findings)

The delivering session ran out of tool calls before writing this report; the findings below come from its closing message and were independently re-run by a verification session (all 11 bug tests fail with `@Ignore` removed, identically in 3 of 3 runs). Host compile with kotlinc 2.0.21 and real JUnit 4.13.2, no Gradle. Existing suite plus new tests: 215 run, 215 pass, 11 ignored.

## Planner (`sync/SyncPlanner.kt`)

Table re-derived from the code matches `EXECUTION-PLAN.md` 4.3. No bug. Of 24 mutants the existing tests killed 21; the survivors (case-insensitive hash compare, empty-string hashes) showed that no test used empty or case-variant hashes. `SyncPlannerOracleReviewTest` (an independent oracle over 432 inputs) leaves only 3 equivalent mutants. Note for the coordinator: `mine == null` returns `DownloadFresh` even when `remote == null`; the coordinator must handle "nothing on Koofr" on first run (the coordinator already does).

## `engine/Passwords.kt`

No modulo bias, the length floor works, one character per class holds, the shuffle is a correct Fisher-Yates (verified by enumerating outcomes with a scripted `SecureRandom`). Of 17 mutants the old tests killed 8; with `PasswordsReviewTest` only the "temporary array not zeroed" mutant survives (not observable from a test).
- **P1 (low):** no upper bound on length; `generatePassword(Int.MAX_VALUE)` throws `OutOfMemoryError`. Test: `hugeLengthFailsCleanlyOrIsClampedInsteadOfOutOfMemory`. Ruling: D17.

## Importer (`importer/`)

| ID | Sev | Finding | Test | Ruling |
|---|---|---|---|---|
| U1 | low-med | A name containing literal `%3A` is cut by the engine's reader; an issuer containing it corrupts the name. Evidence is a model of the engine (`EngineModel` in the test), not the real engine. | `OtpUriEngineRoundTripReviewTest` (2 tests) | D14 extended |
| A1 | low-med | Two accounts sharing an issuer match one existing entry: the first is attached, the second is dropped as `SkippedHasOtp` (false message). Same for an entry created earlier in the run. | `AegisImportPlannerReviewTest` (2 tests) | D16 |
| A2 | low | `plan()` is quadratic: 20,000 accounts took 7.7 s (21 s on the verifier). | `planScalesToTheLargestAcceptedFile` | fix: index titles in a map |
| J1 | trivial | 65 nested levels accepted, limit is 64. | `sixtyFiveNestedLevelsAreRejected` | fix: `depth >= MAX_DEPTH` |
| J2-J4 | low | `MiniJson` leniency: `\u+041`, `01`, `+1`, `.5`, `5.` accepted. | `MiniJsonStrictnessReviewTest` (3 tests) | validate against the JSON grammar |
| B1 | info | Non-ASCII letters (`ſ`, `ı`, `ß`) accepted in base32 secrets and rewritten (the engine also accepts `ſ` and `ı`). | `Base32NonAsciiReviewTest` | ASCII only |
| H1 | med (info) | `hasOtp` must be true for every OTP form the engine reads, not only the `otp` field: `TimeOtp-*`, `HmacOtp-*` and `TOTP Seed`. | none yet | fix and add a test |

## Checked and fine

No secret in any `toString` or exception message; 40,000 mutated exports never crash or hang; huge and deeply nested inputs are rejected quickly; planning never overwrites an existing OTP and importing the same file twice creates nothing new; the importer and the engine agree on which base32 secrets are valid; the engine strips invalid XML characters on save, so control characters in titles are safe.

## Not done

No importer mutation numbers (the pass timed out). A real-engine check of U1 needs the Android SDK.
