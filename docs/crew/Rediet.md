# Rediet

Claim: Phase 2 task 3 (sync/SyncPlanner.kt + SyncPlannerTest, the pure planner; independent task per CREW.md section 3)
Claim: D8 password generator (engine/Passwords.kt, from Phase 1 task 5; pure function plus unit tests)

## 2026-12-07 (Addis Ababa time)
Branch: crew/Rediet/sync-planner   Commits: see `git log crew/Rediet/sync-planner` (identity, claim, planner, note)
Did: Added `app/src/main/java/rx/beta/blocker/sync/SyncPlanner.kt` (sealed `SyncPlan` plus `SyncPlanner.plan(mine, base, remote, unlocked)`, pure, no Android or engine imports) and `app/src/test/java/rx/beta/blocker/sync/SyncPlannerTest.kt` (14 JUnit 4 tests: every table row, `base == null` with a remote present, `mine == base == remote`, plus a loop over all 4x4x4x2 inputs asserting that `Upload` is always guarded by a real remote hash equal to base, `ReplaceLocalFromRemote` only happens locked with no local edits, and `MissingRemote` never uploads). Added `testImplementation(libs.junit)` to `app/build.gradle.kts` (alias already existed in the catalog; the plan names it).
Verified: Downloaded Kotlin compiler 2.0.0 (same version as the repo) and compiled SyncPlanner.kt plus the test file on the host with JDK 21 and ran all 14 tests through a tiny reflection runner: 14 run, 0 failed. NOT run through Gradle/real JUnit: this sandbox has no Android SDK and cannot reach Maven Central, so I compiled against 10-line stub `org.junit.Test`/`Assert` classes that live only in /tmp. `./gradlew testDebugUnitTest` has not been run. Not built on device. Not pushed from this sandbox: it has no GitHub credentials and the GitHub connector is read-only (403 on tree creation); delivered to the owner as a git bundle instead.
Not done / next: Run `./gradlew testDebugUnitTest` once on a machine with the SDK. Rest of Phase 2 (SyncCoordinator, Koofr port, login panel) is untouched and unclaimed; it depends on Phase 1 being merged. Hash normalization (lowercase hex MD5) is the caller's job; the planner compares exact strings, documented in the KDoc.
Deviations from the plan: (1) The `Nothing` action is named `NothingToDo`, because a class named `Nothing` in this package would shadow `kotlin.Nothing`. (2) Row 2 of the table is split: when `mine == base == remote` the planner returns `NothingToDo` instead of `RememberHash(mine)`, so the plan's "Nothing" row is reachable (under strict first-match it is dead). Same end state. Raised as Q-Rediet-1 with the one-line revert. (3) `DownloadFresh` fires when `mine == null` even if `remote == null` (strict first match); the coordinator must treat a 404 on that download as the "No vault on Koofr" error from task 5. (4) My identity commit is still unpushed to `de-google` (see Verified), so this branch contains it.
Questions raised: Q-Rediet-1

## 2026-12-07 (Addis Ababa time), later
Branch: crew/Rediet/sync-planner   Commits: none new besides this note
Did: Pushed. The identity commit is now on `de-google` (efea09d) and the work branch is on origin. The earlier entry's remarks that nothing was pushed and that the work went out as a git bundle are superseded: the owner fixed the token permissions and the push succeeded with plain git.
Verified: `git ls-remote origin` shows `de-google` at efea09d and `crew/Rediet/sync-planner` on origin. Test status is unchanged from the earlier entry: host-compiled with Kotlin 2.0.0 against stub JUnit, 14 of 14 passing; `./gradlew testDebugUnitTest` still not run; not built on device.
Not done / next: Same as before. Owner should run `./gradlew testDebugUnitTest` and answer Q-Rediet-1.
Deviations from the plan: none new.
Questions raised: none new

## 2026-12-07 (Addis Ababa time), second task
Branch: crew/Rediet/password-generator (stacked on crew/Rediet/sync-planner, so my note file chains linearly; merge sync-planner first)   Commits: see `git log crew/Rediet/password-generator`
Did: Added `app/src/main/java/rx/beta/blocker/engine/Passwords.kt` with top-level `generatePassword(length: Int, random: SecureRandom = SecureRandom()): String` and `MIN_GENERATED_PASSWORD_LENGTH = 3`, per D8 (alphabet letters, digits, `!@#%-_.`; at least one lowercase, uppercase and digit; Fisher-Yates shuffle so the guaranteed characters are not always first; the temporary CharArray is zeroed). Added `app/src/test/java/rx/beta/blocker/engine/PasswordsTest.kt` (7 tests: length and classes at 20, alphabet only, classes hold over 3000 runs at lengths 3 and 8, short lengths raised, symbols do appear, first character varies, 200 outputs distinct).
Verified: Compiled `sync/` and `engine/` plus the tests with Kotlin 2.0.0 on the host and ran them through the same reflection runner against stub JUnit classes: 21 tests (14 planner, 7 password), 0 failed. Not run through Gradle or real JUnit; not built on device; nothing here is wired into the app yet. The statistical tests (symbols appear, first char varies) are probabilistic; their false-failure chance is astronomically small but not zero.
Not done / next: Phase 1 owns the wiring: `KdbxVaultRepository.generatePassword(length)` should delegate to `generatePassword(length)` from this file. No UI change was needed. The caller currently passes `DEFAULT_GENERATED_PASSWORD_LENGTH` from VaultRoot.kt. `Passwords.kt` returns a `String` because the UI contract takes `String` (known limitation in ARCHITECTURE.md).
Deviations from the plan: D8 does not say what to do for lengths below 3; I raise them to 3 rather than throw, because the UI should never crash on a slider value. No upper cap added.
Questions raised: none new
