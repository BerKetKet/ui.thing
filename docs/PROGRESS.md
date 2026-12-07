# Progress

Ledger of what is merged into `de-google`, kept by the reviewer. Task reports live in `docs/reports/`. Everything below was compiled and tested on a host with kotlinc 2.0.21 and real JUnit 4.13.2 (215 tests pass, 11 `@Ignore`d bug tests fail as designed). Gradle (Kotlin 2.0.0, coroutines 1.8.1) and the device have NOT run any of it.

| Item | Where | Status |
|---|---|---|
| SyncPlanner and tests | `sync/SyncPlanner.kt`, `SyncPlannerTest`, `SyncPlannerSweepTest`, `SyncPlannerOracleReviewTest` | Merged |
| SyncCoordinator (pure, fakes) | `sync/SyncCoordinator.kt`, `SyncProvider.kt`, report `sync-coordinator.md` | Merged. Android implementations, triggers, debounce still open. |
| AppGate and LockPolicy (pure) | `vault/ui/AppGate.kt`, `LockPolicy.kt`, report `app-gate.md` | Merged. UnlockScreen, login panel and MainActivity wiring still open. |
| EntryRules (group paths, sort, TOTP input) | `engine/EntryRules.kt`, report `entry-rules.md` | Merged. Trailing `=` change pending (D18). |
| Password generator | `engine/Passwords.kt` | Merged. Length clamp pending (D17). |
| Aegis parse, plan, OTP mapping | `importer/`, report `pure-logic-foundations.md` | Merged. Fixes pending (D14 ext., D16, strictness, speed, hasOtp). Picker, Settings row and engine apply step open. |
| Adversarial review | 7 `*ReviewTest` files, report `review-pure-code.md` | Merged. 11 bug tests are `@Ignore`d until the fixes land. |
| Everything else in `EXECUTION-PLAN.md` (engine glue, Koofr port, UI wiring, biometrics) | n/a | Not started. These need the Android SDK. |

Owner check pending for all merged code: `./gradlew testDebugUnitTest` once on the owner's machine.
