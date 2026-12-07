# app-gate

Done: Pure front-door logic, no Compose, no Android, no engine imports.
- `vault/ui/AppGate.kt`: `sealed interface AppGate` (`NeedsLogin(error)`, `Working(message)`, `Locked(error)`, `Unlocking`, `Ready`, `Error(message)`), `sealed interface AppEvent` (`LoginSubmitted`, `LoginFailed`, `RestoreDone`, `RestoreFailed`, `UnlockStarted`, `UnlockSucceeded`, `UnlockFailed`, `Lock`, `SessionExpired`, `CredentialsReset`), and `AppGates.reduce(gate, event)`, a total function (`when` over every event, every gate answered; a stale or duplicate event returns the gate unchanged). Also `AppGates.initial(hasLocalVault, hasCredentials)` for process start. Gates and events hold only `String` fields; passwords never enter them (a reflection test checks that).
- `vault/ui/LockPolicy.kt`: `enum LockTimeout` (Immediate, 1 min, 5 min, 15 min, 30 min, Never; labels match what Settings shows; default 5 min) and `LockPolicy.shouldLock(timeout, backgroundedAt, now)`. Counts from backgrounding, locks at exactly the limit (>=), locks when `now < backgroundedAt` or the subtraction overflows, locks when no backgrounding time was recorded (fail closed), except Never. Never reads a clock.
- Tests: `AppGateTest` (exhaustive sweep over all 8 sample gates x 10 events, Ready only via UnlockSucceeded from Unlocking, Lock rules, first-run flow, dead-end Error, stale success after Lock, no password-shaped fields) and `LockPolicyTest` (every boundary, clock backwards, null timestamp, overflow, labels).

Verified: NOT RUN. This sandbox has no network and no Kotlin compiler (only a JDK), so I could not compile or run anything, and I could NOT do the "mutate in a scratch copy" check either. I read the repo through the GitHub connector instead of cloning. Everything above is written but unproven. Please run `./gradlew testDebugUnitTest`. If a test fails, tell me which; it is more likely a typo in my code than a logic gap, since I could not compile. Mutations worth trying when you can run it: change `AppGate.Unlocking -> AppGate.Ready` to `is AppGate.Locked, AppGate.Unlocking -> AppGate.Ready` (the Ready tests must fail); make Lock from Ready return `NeedsLogin()` (the Lock tests must fail); change `away >= limit` to `away > limit` (boundary tests must fail); delete the `now < backgroundedAt` line (clock-backwards test must fail).

Not done / next: UnlockScreen, KoofrLoginPanel, MainActivity wiring (all later tasks). Compile and test run. Mutation proof.

Deviations from the card or plan:
- Plan sketch had `Locked(error, busy)`; the card lists a separate `Unlocking`, so `busy` is gone and `Locked` keeps only `error`.
- Added two events beyond the card's examples: `RestoreFailed` (needed for the plan's "No vault on Koofr" dead end) and `CredentialsReset` (the plan's "Change Koofr app password" returns the gate to NeedsLogin). Added `AppGates.initial`.
- `Lock` is a no-op in NeedsLogin, Working and Error (no vault is open there). See Question 1.

Questions:
1. "Lock always ends in Locked": in NeedsLogin/Working/Error there is no vault, so I made Lock do nothing there (jumping to Locked would show an unlock screen with no vault, and would strand a restore in flight). Option B: Lock always returns Locked. Recommend A (as built). Assumption used: A.
2. I read `SessionExpired` as "Koofr rejected the stored app password after it used to work". It sends Locked or Working to NeedsLogin but never touches Ready or Unlocking (sync status shows the problem instead of kicking you out mid-use). Option B: it means the unlock timeout fired (then it equals Lock). Recommend A. Assumption used: A.
3. `Error` is a dead end (D7 says "offer nothing else"); only restarting the app leaves it. Option: add a Retry event later. Recommend leaving it until you hit it. Assumption: dead end.

Things MainActivity must do later (not enforced by pure logic):
- If `UnlockSucceeded` arrives when the gate is no longer Unlocking (the user locked mid-unlock), the gate ignores it but the engine is open: compare gate before and after and call `engine.lock()` when the gate is not Ready.
- After `CredentialsReset` from Ready, also lock the engine.
- Persist `LockTimeout.label` in SharedPreferences; pass `SystemClock.elapsedRealtime()` for both times.

Owner actions needed: run `./gradlew testDebugUnitTest` and paste the output (or just the failures).
