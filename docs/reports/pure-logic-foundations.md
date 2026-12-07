# pure-logic-foundations (consolidated from the first agent sessions)

These pieces were built by earlier sessions that worked before this workflow existed. They are merged into `de-google`. Nothing here has been run through Gradle or real JUnit: the authors compiled the code with a host Kotlin 2.0.x compiler and ran the tests against stub JUnit classes (92 tests, 0 failures at the last run). Nothing has been tried on a device or against the real engine.

## What exists

- `sync/SyncPlanner.kt` (`SyncPlanner.plan(mine, base, remote, unlocked)` returning a `SyncPlan`): the decision table in `EXECUTION-PLAN.md` 4.3. Tests: `SyncPlannerTest` (every row and the `base == null` edges) and `SyncPlannerSweepTest` (all 128 input combinations against safety invariants: never upload over a remote we have not seen, never drop local edits, never swap the file under an unlocked vault).
- `engine/Passwords.kt`: `generatePassword(length, random)` per D8 (letters, digits, `!@#%-_.`, at least one of each class, shuffled, lengths under 3 raised to 3). Returns a `String` because the UI contract does. Tests: `PasswordsTest`.
- `importer/MiniJson.kt`: strict small JSON reader (depth limit 64, numbers over 40 characters rejected, errors never include the input). Chosen over a library so the parser is host-testable with no new dependency (D15).
- `importer/AegisImport.kt`: `AegisImport.parse`, `parse(ByteArray)`, `parseStream(InputStream)` (use the stream form for files; it never loads more than the 5 MiB cap) and `AegisImportPlanner.plan(accounts, existing)` returning `AddOtp`, `CreateEntry(title, "2FA", account)`, `SkippedHasOtp` or `Ambiguous`. Plain exports only; encrypted ones are rejected. `AegisAccount.toString()` redacts the secret.
- `importer/OtpAuth.kt`: `toOtpAuthUri(account)` and `toOtpField(account)`, a pure copy of the format KeePassDX's `buildOtpUri` writes, with file and line citations in the KDoc. Returns null for accounts the engine would silently degrade.
- Tests: `MiniJsonTest`, `AegisImportTest`, `AegisFixtureTest` (full Aegis export shapes, made-up data and RFC 6238 test keys only), `OtpAuthTest`.

## Facts the authors established (keep)

- The engine's OTP limits: period 1..900, digits 4..10 in the parser (URI builder accepts up to 18), base32 secret length modulo 8 in {0, 2, 4, 5, 7} (`OtpElement.kt`, `OtpEntryFields.kt`). The importer's limits match them because the engine silently falls back to defaults, which would produce wrong codes.
- The engine's URI parser splits on every `:` (D14 below handles colons in names).
- `EntryInfo.setOtp(uri)` re-parses the URI and fills an empty title and username as a side effect: the Phase 4 caller must account for that.

## Not verified

The engine's real parse-then-rebuild of an `OtpAuth` URI was never run (needs the Android SDK); `OtpAuth` matches the source it was read from, not observed output. No real Aegis export was used. `removeSpaceChars` on a `CharArray` (`OtpElement.kt:24`) was not read.

## Remaining integration work (not part of any delivered code)

- Phase 4 task 4: the Activity result picker and Settings row; call `AegisImport.parseStream`; map each account with `OtpAuth.toOtpField`; apply the planner's actions through the engine save path; report `Ok.failed + plan.ambiguous + accounts the mapping returned null for` as failed; exclude Recycle Bin and Templates entries from `existing`.
- Phase 1: `KdbxVaultRepository.generatePassword` delegates to `engine/Passwords.kt`.
- Unclaimed idea: a pure D4 group-string-to-path function and a TOTP-field classifier for the Edit panel (now task card `entry-rules`).

## History note

A duplicate `SyncPlanner` written by a second session was dropped; only its exhaustive sweep test was kept, and its finding (the dead `Nothing` row) was adopted into the plan table. That session's branch was deleted; its last commit was `72507ad` if anyone ever needs it.
