# Task card: phase-5a-lock-timeout

You are a task session. Read `AGENTS.md`, `docs/WORKFLOW.md`, then `docs/EXECUTION-PLAN.md` section 0 (constraints), section 7 task 5 and task 7, and decisions D9 and D22. Then read the sources: `vault/ui/LockPolicy.kt` and `app/src/test/java/vault/ui/LockPolicyTest.kt` (the pure policy and the `LockTimeout` enum are ALREADY merged and tested: reuse them, never write a second one), `MainActivity.kt` (all of it: `setContent`, `onStart`, `dispatch`, `launchAegisPicker`, the `lockEvents` collector), `engine/KdbxVaultRepository.kt` (`lock()` only), `vault/ui/AppGate.kt` (`AppGates.reduce`, the `Lock` event), `vault/ui/SettingsScreen.kt`, and `docs/reports/phase-4b-aegis-import.md`. Read every signature from source; never guess.

Branch: `task/phase-5a-lock-timeout` from `de-google`. First check whether it already exists; if it does, review it against this card before writing anything. Commit after every finished file. Never push to `de-google` or `main`, never force-push, never print or store the token. You cannot compile: list every signature you rely on, with the file you read it in, in the report. Never write raw control characters into files; use escapes like `'\u0000'`. Never write `*` followed by `/` inside a KDoc comment (it ends the comment); say "any-type wildcard" in words.

At the end, do not summarise from memory: run a final check through the API that lists the branch's commits and changed file paths, and paste that list first in your final message. If the branch or a file is not there, say so plainly.

## Goal
The "Lock timeout" setting in Settings works and survives restarts. When the app is left and comes back after longer than the chosen time (or at all, for `Immediate`), the vault locks before the owner can see anything. No new dependency.

## Scope (files you may create or edit)
- NEW `unlock/ForegroundLock.kt` (package `rx.beta.blocker.unlock`), pure Kotlin, no Android imports:
  - `object ForegroundLock { fun shouldLock(timeout: LockTimeout, leftAtElapsed: Long?, nowElapsed: Long, skipOnce: Boolean): Boolean }` : false when `skipOnce` is true (D22); false when `leftAtElapsed == null` (the app was not left with the vault open, for example the first start; `vault.ui.LockPolicy.shouldLock` itself fails closed on null, so this wrapper is what keeps a cold start from locking); otherwise exactly `LockPolicy.shouldLock(timeout, leftAtElapsed, nowElapsed)`. Do not touch `vault/ui/LockPolicy.kt`.
  - `fun optionLabels(): List<String>` : the labels of `LockTimeout.entries` except `Never` (the owner has not asked for a "never lock" option; mention in the report as a question with recommendation "keep it out").
- NEW `unlock/SettingsStore.kt`: `class SettingsStore(context: Context)` over `SharedPreferences("settings")` with `var lockTimeout: LockTimeout` (reads `LockTimeout.fromLabel(stored label)`, which already falls back to `Default`; writes `.label`). A stored `"Never"` label (it cannot be chosen) is read as `Default`. Nothing else is stored here.
- EDIT `MainActivity.kt`:
  - `setContent`: the seeded `SettingsUiState.lockTimeout` and `lockTimeoutOptions` come from `SettingsStore` and `ForegroundLock.optionLabels()` (not the literals). `onSelectLockTimeout` also writes the store (`LockTimeout.fromLabel(option)`).
  - `private var leftAtElapsed: Long? = null`. `onStop`: if the vault is open (`gate.value == AppGate.Ready`), set it to `SystemClock.elapsedRealtime()`; else leave it null. `onStart` (existing override, keep `syncController.onForeground()`): read the setting, call `ForegroundLock.shouldLock(timeout, leftAtElapsed, SystemClock.elapsedRealtime(), skipNextLockCheck)`, then ALWAYS reset `leftAtElapsed = null` and `skipNextLockCheck = false`. When it says lock and the gate is `AppGate.Ready`: call `repository.lock()` (same path as the Lock button) AND `dispatch(AppEvent.Lock)` immediately, so the first frame after returning is the unlock screen and never the vault. The later `lockEvents` emission lands on an already-locked gate; check in `AppGates.reduce` that this is harmless and say so in the report.
  - D22: `private var skipNextLockCheck = false`. Set it to true in `launchAegisPicker()` right before `aegisPickerLauncher.launch`. In `onStart`, if it is true, set it to false, reset `leftAtElapsed = null`, and skip the check. (The picker's round trip then never locks; a plain Home press afterwards still does.)
  - Pending/in-flight work is not special-cased: `lock()` already coordinates through the engine mutex.
- EDIT `vault/ui/SettingsScreen.kt` (small): the Magic-link senders and Gmail IMAP password sections and the permission rows each get a one-line subtitle "Not connected yet" in the secondary text style already used in the file, so no placeholder row looks like it works. No new parameters, no behavior change. `vault.ui` must not import `rx.beta.blocker`.
- NEW tests (host JUnit, pure only) `unlock/ForegroundLockTest.kt`: `skipOnce = true` never locks (even `Immediate`, even long away); `leftAtElapsed = null` never locks; with a non-null time and no skip it agrees with `LockPolicy.shouldLock` for every option at under, exactly at, and over the threshold and for `now < left`; `optionLabels()` has exactly Immediate, 1 min, 5 min, 15 min, 30 min in that order. Prove the tests bite: break `ForegroundLock.shouldLock` (drop the null check) in a scratch copy and say in the report which test failed.
- Report: `docs/reports/phase-5a-lock-timeout.md` with the signature table, the exact order of calls in `onStart`, the check on the double `Lock` event, and what you could not verify without a compiler.

## Hard rules
- Do not edit `AppGate.kt`, `vault/ui/LockPolicy.kt`, `KdbxVaultRepository.kt`, `SyncController`, `sync/*`, `koofr/*`, `importer/*`, `engine/*`, `gradle/*`, `libs.versions.toml`, `AndroidManifest.xml`, `docs/EXECUTION-PLAN.md`, `docs/PROGRESS.md`.
- Never log. No `Log.*`, no `println`.
- D20: nothing about Koofr changes. Do not touch the real vault.

## Done when
Everything above exists, `git status` shows only files in scope, and the report is written.

## Owner checks after the build **[OWNER]**
1. Set "Immediate", press Home, come back: unlock screen, no flash of entries.
2. Set "1 min", Home, return after 20 s: still open; return after 70 s: locked.
3. Kill the app and reopen: the chosen option is still selected.
4. With "Immediate", Settings, Import Aegis JSON, pick a file: the import panel still appears (vault not locked by the picker).
