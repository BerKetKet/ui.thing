# Progress

Ledger of what is merged into `de-google`, kept by the reviewer. Task reports live in `docs/reports/`. Verified 2026-12-08: the merged result passes `./gradlew testDebugUnitTest` on the owner's machine (BUILD SUCCESSFUL, real toolchain: Kotlin 2.0.0, coroutines 1.8.1), with no `@Ignore`d tests left. The device has NOT run any of it, and none of the logic below is wired to the real vault yet.

| Item | Where | Status |
|---|---|---|
| SyncPlanner and tests | `sync/SyncPlanner.kt`, `SyncPlannerTest`, `SyncPlannerSweepTest`, `SyncPlannerOracleReviewTest` | Merged |
| SyncCoordinator (pure, fakes) | `sync/SyncCoordinator.kt`, `SyncProvider.kt`, report `sync-coordinator.md` | Merged. Android implementations, triggers, debounce still open. |
| AppGate and LockPolicy (pure) | `vault/ui/AppGate.kt`, `LockPolicy.kt`, report `app-gate.md` | Merged. UnlockScreen, login panel and MainActivity wiring still open. |
| EntryRules (group paths, sort, TOTP input) | `engine/EntryRules.kt`, report `entry-rules.md` | Merged, D18 done. |
| Password generator | `engine/Passwords.kt` | Merged, D17 done. |
| Aegis parse, plan, OTP mapping | `importer/`, report `pure-logic-foundations.md` | Merged, review fixes done (D14 ext., D16, strictness, speed, `OtpPresence`). Picker, Settings row and engine apply step still open. Callers must use `ExistingEntry.fromFieldNames(...)`. |
| Adversarial review | 7 `*ReviewTest` files, report `review-pure-code.md` | Merged. All bug tests now active and passing. |
| Phase 1: `UnlockScreen.kt`, `LimitsProvider.kt`, `VaultEngine.kt`, `EntryMapper.kt` | `vault/ui/`, `engine/`, reports `unlock-screen.md`, `phase-1-engine.md` | Merged, reviewed against the engine source, NOT yet compiled. |
| Phase 1: `KdbxVaultRepository`, `MainActivity` wiring | `engine/KdbxVaultRepository.kt`, `MainActivity.kt`, report `phase-1-wiring.md` | Merged after review (3 compile or runtime defects fixed by the reviewer). Gradle build and unit tests pass. |
| Phase 1: device test with a throwaway vault | n/a | DONE 2026-12-08: unlock, wrong password, real entries, recycle bin hidden, group chips, copy, lock and rotation all behave on the owner's phone (KDBX 4, Argon2, password only). TOTP and edit are Phases 3 and 4. |
| Phase 2A: Koofr connection (`koofr/`: account, test path D20, credential store, login, REST provider) + Retrofit 3.0.0, INTERNET permission | `koofr/`, report `phase-2a-koofr.md` | Merged after review (catalog regression reverted). Build green on the owner's machine (2026-12-08). Not wired to anything yet (2B, 2C). |
| Phase 2B: Android sync parts (file store, prefs state, clock, engine merger), `engine.save()`, `SyncController` triggers, repository sync state | `sync/`, `engine/`, `MainActivity.kt`, report `phase-2b-sync-wiring.md` | Merged after review. Fixed by reviewer: `PrefsSyncStateStore` ctor param not a property, wrong `mergeData` parameter name, `binaryDir` mkdirs in save, provider cleared when credentials are gone. Build green on the owner's machine (2026-12-08). Controller is only built when credentials exist; 2C must build it after login. |
| Phase 2C: Koofr login panel (password-only), first-run restore flow, real sync status, Change Koofr app password, pure `AppGateSync` mapping + test | `vault/ui/KoofrLoginPanel.kt`, `SettingsScreen.kt`, `MainActivity.kt`, `SyncController.kt`, `AppGateSync.kt`, report `phase-2c-login-ui.md` | Merged after review (reviewer added `settleRestore()` so offline/error restores show the real reason). Built and device-tested by the owner (2026-12-08): login, restore, unlock, status, change password all pass. |
| Phase 3: editing (`save`/`delete` in `KdbxVaultRepository`, `VaultEngine.write`, pure `EntryEdit`, error line in edit panel, `afterRun` refresh, debounced sync after save) | `engine/`, `sync/SyncController.kt`, `vault/ui/EditPanel.kt`, `VaultRoot.kt`, report `phase-3-editing.md` | Merged after review: every engine signature checked against the vendored `:database` module. Built and device-tested by the owner (2026-12-08): create, edit, delete, desktop and phone sync, offline all pass. Post-merge fixes by the reviewer: recursive lazy types in `MainActivity`, engine read/write/save moved off the main thread (UI freeze), edit-panel busy guard (duplicate entries on repeated taps). |
| Phases 2 to 5 | n/a | Not started. |

