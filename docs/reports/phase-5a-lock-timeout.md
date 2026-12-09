# phase-5a-lock-timeout

Done: the "Lock timeout" setting works and survives restarts. When the app is left and comes back after longer than the chosen time (or at all, for `Immediate`), the vault locks before the owner can see anything; the Aegis file picker's own round trip (D22) never locks; a cold start never demands a password. No new dependency. Branch `task/phase-5a-lock-timeout` created from `de-google` (8f5a301, synced fresh before starting: 4B was merged with review fixes and the phase-5 cards landed after my last session); the branch did not exist on the remote, so there was nothing to review against the card.

## Files (one commit per file)

- **NEW** `app/src/main/java/rx/beta/blocker/unlock/ForegroundLock.kt` (pure, no Android imports): the caller-facing half of the D9 check, a thin wrapper over the merged `vault.ui.LockPolicy` (which stays the single source of the decision — no second policy written). `shouldLock(timeout, leftAtElapsed, nowElapsed, skipOnce)`: false when `skipOnce` (D22); false when `leftAtElapsed == null` (this wrapper is what keeps a cold start from locking — `LockPolicy.shouldLock` itself fails closed on null, correctly, because for the policy null means "the clock values are unknown"; here null means "the app was not left with the vault open", a different fact); otherwise exactly `LockPolicy.shouldLock`. Plus `optionLabels()`: the labels of `LockTimeout.entries` except `Never` — `Immediate`, `1 min`, `5 min`, `15 min`, `30 min` in enum order.
- **NEW** `app/src/test/java/rx/beta/blocker/unlock/ForegroundLockTest.kt`: 6 host JUnit tests — skipOnce never locks (every timeout, even Immediate, even after a day, and also with nothing recorded); null never locks (every timeout, even at half of `Long.MAX_VALUE` elapsed); agreement with `LockPolicy.shouldLock` for every option at away times −1, 0, 1, min−1, min, min+1; agreement for the fail-closed `now < left` case; `optionLabels()` is exactly the five labels in order; Immediate locks immediately without the skip.
- **NEW** `app/src/main/java/rx/beta/blocker/unlock/SettingsStore.kt`: `class SettingsStore(context: Context)` over `SharedPreferences("settings")` (private mode, the pattern `KoofrCredentialStore` and `PrefsSyncStateStore` already use). One member: `var lockTimeout: LockTimeout`. The getter reads the stored label through `LockTimeout.fromLabel` (which falls back to `Default`, 5 min, for absent or unknown) and maps a stored `Never` to `Default` — the card's explicit rule, because `fromLabel("Never")` would otherwise return `Never`, which the UI cannot choose and which would silently disable locking. The setter writes `.label`. Nothing else is stored here.
- **EDIT** `app/src/main/java/rx/beta/blocker/MainActivity.kt` (the four changes the card lists, +87/−3 lines):
  - `setContent` seeds `SettingsUiState.lockTimeout = settingsStore.lockTimeout.label` and `lockTimeoutOptions = ForegroundLock.optionLabels()` — no literals anymore. `onSelectLockTimeout` writes `settingsStore.lockTimeout = LockTimeout.fromLabel(option)` before updating the UI state, so the choice survives restarts (owner check 3).
  - `private var leftAtElapsed: Long? = null`. New `onStop`: `gate.value == AppGate.Ready` → record `SystemClock.elapsedRealtime()`; otherwise leave it null (the vault was already closed, or never opened this session).
  - `onStart` keeps `syncController.onForeground()` and then calls `checkLockTimeout()`. `checkLockTimeout` (private) reads the timeout, snapshots `leftAtElapsed` and `skipNextLockCheck`, then ALWAYS resets both to null/false, and only then asks `ForegroundLock.shouldLock(...)`; when it says lock and the gate is still `AppGate.Ready`: `repository.lock()` AND `dispatch(AppEvent.Lock)` immediately (the exact order and reasoning in the next section).
  - D22: `private var skipNextLockCheck = false`, set to true in `launchAegisPicker()` right before `aegisPickerLauncher.launch`, consumed and reset by the next `onStart` (owner check 4). A plain Home press afterwards still records `leftAtElapsed` normally and locks.
  - No new logging; nothing else in the file changed.
- **EDIT** `app/src/main/java/vault/ui/SettingsScreen.kt` (plan task 7): the Magic-link senders, Gmail IMAP app password and Permissions sections each get a one-line subtitle "Not connected yet" directly under the section header, in the secondary style already used throughout the file (`VaultColors.TextSecondary`, 13.sp). No new parameters, no behavior change, no `rx.beta.blocker` import (verified: zero references in the file).

## The exact order of calls in `onStart` / `checkLockTimeout`

1. `super.onStart()`.
2. `syncController.onForeground()` (unchanged, plan section 4 task 4).
3. `checkLockTimeout()`:
   a. `val timeout = settingsStore.lockTimeout` (one store read; falls back to 5 min).
   b. `val left = leftAtElapsed`; `val skip = skipNextLockCheck` (snapshot).
   c. `leftAtElapsed = null`; `skipNextLockCheck = false` — ALWAYS, before the decision, so a stale value can never lock or skip twice.
   d. `ForegroundLock.shouldLock(timeout, left, SystemClock.elapsedRealtime(), skip)`.
   e. Only if it says lock AND `gate.value == AppGate.Ready`: `repository.lock()` then `dispatch(AppEvent.Lock)`.

Why `repository.lock()` AND the immediate dispatch: `repository.lock()` empties the entry list synchronously and closes the engine in a coroutine (through the engine mutex, exactly like the Lock button), but the gate only follows through the async `lockEvents` SharedFlow — which would leave the vault visible for the frames until that emission lands. The immediate `dispatch(AppEvent.Lock)` moves the gate to `Locked` on the main thread before the first frame of the returned app, so the unlock screen is what shows, never the vault (owner check 1).

## The double `Lock` event (the check the card asked for)

`repository.lock()` eventually emits `lockEvents`, which the `onCreate` collector turns into a second `AppEvent.Lock`. It lands on a gate that `checkLockTimeout` already moved to `AppGate.Locked`. Reading `AppGates.reduce` in `vault/ui/AppGate.kt`: `AppEvent.Lock -> when (gate) { is AppGate.Locked, AppGate.Unlocking, AppGate.Ready -> AppGate.Locked() ... }` — for an already-`Locked` gate it returns a fresh `AppGate.Locked()`, which differs from the current one only by clearing any stale `error` text (both are data classes; `Locked()` has `error = null`). No state is lost that matters: a lock-timeout lock has no error to preserve. **Harmless**, as the card required me to verify. (The Lock button already takes this same double path today — `VaultRoot` calls `repository.lock()` and the emission follows its direct dispatch; nothing new is introduced.)

## Signature table (every signature relied on, with the file it was read in)

| Signature | Read in |
|---|---|
| `LockTimeout(val label: String, val millis: Long?)` enum: `Immediate(0L)`, `OneMinute(60_000)`, `FiveMinutes(300_000)`, `FifteenMinutes(900_000)`, `ThirtyMinutes(1_800_000)`, `Never(null)`; `companion object { val Default = FiveMinutes; fun fromLabel(label: String?): LockTimeout }`; `entries` | `vault/ui/LockPolicy.kt` |
| `LockPolicy.shouldLock(timeout: LockTimeout, backgroundedAt: Long?, now: Long): Boolean` (fails closed on null and on `now < backgroundedAt`; `Never` never locks) | `vault/ui/LockPolicy.kt` |
| `AppGate` sealed interface: `NeedsLogin(error)`, `Working(message)`, `Locked(error)`, `Unlocking`, `Ready`, `Error(message)`; `AppEvent.Lock` | `vault/ui/AppGate.kt` |
| `AppGates.reduce(gate: AppGate, event: AppEvent): AppGate` — `Lock` from `Locked`/`Unlocking`/`Ready` → `Locked()`; from `NeedsLogin`/`Working`/`Error` → unchanged | `vault/ui/AppGate.kt` |
| `AppGates.initial(hasLocalVault, hasCredentials): AppGate` (used in `onCreate`, unchanged) | `vault/ui/AppGate.kt` |
| `KdbxVaultRepository.lock()` — empties the list synchronously, `dirty = false`, closes the engine in `scope.launch`, then `_lockEvents.tryEmit(Unit)` | `engine/KdbxVaultRepository.kt` (read, not edited) |
| `SettingsUiState(lockTimeout: String, lockTimeoutOptions: List<String>, ...)`; `SettingsCallbacks(onSelectLockTimeout: (String) -> Unit, ...)` | `vault/ui/SettingsScreen.kt` |
| `SystemClock.elapsedRealtime(): Long` (monotonic, unaffected by wall-clock changes) | android.os (platform; used exactly as the card specifies) |
| `Context.getSharedPreferences(name: String, mode: Int): SharedPreferences`; `SharedPreferences.getString` / `edit().putString(...).apply()` (the pattern the existing stores use) | `koofr/KoofrCredentialStore.kt` (pattern read from source) |
| `SyncController.onForeground()` (kept as-is in `onStart`) | `MainActivity.kt` (existing call, signature read in place) |

## Verified (commands run, honestly)

- Real Kotlin 2.0.0 compiler (GitHub release) + real JUnit 4.13.2 + Hamcrest 1.3 + coroutines jar, on this session's machine: compiled `VaultRepository.kt` (the pure types), `LockPolicy.kt`, `ForegroundLock.kt` and `ForegroundLockTest.kt` — **exit 0**. `JUnitCore ForegroundLockTest`: **OK (6 tests)**.
- Proved the tests bite, both mutations:
  - Mutation 1 (the card's exact one) — dropped the `leftAtElapsed == null -> false` guard in `ForegroundLock.shouldLock` in a scratch copy: `noRecordedBackgroundingNeverLocks` fails (1 of 6), exactly the test the card names.
  - Mutation 2 — flipped `skipOnce -> false` to `true` (the D22 guard): `skipOnceNeverLocksEvenImmediateEvenAfterADay` fails.
- `./gradlew testDebugUnitTest`: **not run** (no Android SDK). `SettingsStore.kt` and the `MainActivity.kt`/`SettingsScreen.kt` edits are **compile-unverified** (Compose, the engine stack and `SharedPreferences` all need the SDK; the engine stack's external `Native*` crypto AAR, `kotlinx-parcelize` and joda-time are not fetchable here — established in the 4A/4B sessions). Every signature they use was read from source (table above); braces/parentheses balanced; imports checked against usage (no unused ones added).
- Control characters: `grep -P '[\x00-\x08\x0B\x0C\x0E-\x1F]'` over every changed file — none. No `Log.*`, no `println` in the new code. No star-slash sequence inside any KDoc (the previous session's lesson, checked).
- Scope: `git status` at the end shows exactly the two edited files plus the new `unlock/` sources, the test and this report; the diff against `origin/de-google` touches nothing else. `vault/ui/LockPolicy.kt`, `AppGate.kt`, `KdbxVaultRepository.kt`, sync/Koofr/importer/engine files all untouched.

## Not done / next

- The clipboard 30 s clear still relies on the UI's `Handler`, which dies if the process is killed — unchanged in this card, per plan task 6 (it belongs to the later automation plan). Recorded here so it is not lost.

## Deviations from the card or plan

- None. The card's text is followed exactly: `ForegroundLock` is a wrapper, not a second policy; `SettingsStore` stores nothing but the lock timeout; `onStop` records only when `AppGate.Ready`; the D22 flag is set in `launchAegisPicker` immediately before the launch; `onStart` resets both flags always; a stored `"Never"` reads back as `Default`.

## Questions

1. **Should a "Never" option exist in Settings?** The card says to mention it: the owner has not asked for a "never lock" option, and the policy supports `LockTimeout.Never`. Options: (a) keep it out (as built — `optionLabels()` filters it; a stale stored `Never` also reads back as `Default`, so nothing can silently disable locking); (b) add it. Recommendation: (a) keep it out. Assumption used: (a).
2. **`onStop` while `AppGate.Unlocking`**: the card says record only when `AppGate.Ready`; an unlock in flight when the app is left means the engine may finish opening after `onStop`, and on return the vault would be open but never timed. With the card's rule (`Ready` only) `leftAtElapsed` stays null and the timeout does not apply to that return. The unlock-in-flight case is rare (Argon2 seconds) and the existing mid-unlock lock obligation in `onUnlock` covers the engine side. Options: (a) the card's rule as built; (b) also record when `Unlocking`. Recommendation: (a). Assumption used: (a).

## Owner actions needed

The card's four checks, after `./gradlew installDebug` **[OWNER]**:
1. Set "Immediate", press Home, come back: unlock screen, no flash of entries.
2. Set "1 min", Home, return after 20 s: still open; return after 70 s: locked.
3. Kill the app and reopen: the chosen option is still selected.
4. With "Immediate": Settings, Import Aegis JSON, pick a file: the import panel still appears (the picker's round trip did not lock the vault).
Also: `./gradlew testDebugUnitTest` (the new `ForegroundLockTest` plus the whole suite).
