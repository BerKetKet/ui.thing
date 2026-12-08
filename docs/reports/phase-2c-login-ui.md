# phase-2c-login-ui

Done: first-run login and restore, real sync status, and "Change Koofr app password". Branch `task/phase-2c-login-ui` created from `de-google` (0554547); the branch did not exist before this session (checked first, as ordered) so there was nothing to review against the card. One commit per finished file, committed via the GitHub API.

## Files (in commit order)

- `app/src/main/java/vault/ui/KoofrLoginPanel.kt` (new): password-only login panel (D13: no email field, no skip, no account switching; the email is never shown and this file never imports anything from `rx.beta.blocker`). Masked field (`KeyboardType.Password`: no autocorrect, no suggestions; no autofill/password-manager semantics set), `VaultActionButton` Accent "Connect" in the bottom thumb zone above the IME, error line from `AppGate.NeedsLogin.error` in `VaultColors.Danger`, same flat near-black/amber look as `UnlockScreen`. Callback `onConnect(password: CharArray)`: hands over `copyOf()`, then `fill('\u0000')` on its own array and clears the field — the exact `UnlockScreen` pattern. Empty password does not submit.
- `app/src/main/java/rx/beta/blocker/sync/SyncController.kt` (edited): `syncNow()` now returns the launched `Job` (so the activity can join the restore), `onAppStart()`/`onForeground()` return `Job` too, and a new `cancelPending()` drops a not-yet-started debounced run (used by the reset path). `onLoggedIn()` and `run()` unchanged; the controller is still built from the stored credentials per run, so a changed app password takes effect on the next run.
- `app/src/main/java/rx/beta/blocker/AppGateSync.kt` (new): the pure mapping the card asked for. `AppGateSync.loginEvent(KoofrLoginResult): AppEvent?` (Success -> null; Unauthorized -> `LoginFailed("Wrong Koofr password")`; RateLimited -> `LoginFailed("Koofr is rate limiting, try later")`; Offline -> `LoginFailed("Offline")`) and `AppGateSync.restoreFailedMessage() = "No vault on Koofr at " + DefaultDatabase.PATH` (the path string is built once from the D20 constant, never hardcoded twice). Pure Kotlin, no Android, no I/O.
- `app/src/test/java/rx/beta/blocker/AppGateSyncTest.kt` (new, UI-free): 6 JUnit tests covering every mapping, the fixed failure texts (no `/`, `.kdbx`, `@`, or network text), and that the restore message uses `DefaultDatabase.PATH` and never the real vault name.
- `app/src/main/java/rx/beta/blocker/MainActivity.kt` (edited):
  1. `SyncController` is built ALWAYS (no more `if (hasStoredCredentials)`); `hasStoredCredentials` became a function re-reading `KoofrCredentialStore.load()`.
  2. Startup uses only `AppGates.initial(hasLocalVault = vaultFile.exists(), hasCredentials = hasStoredCredentials())`; the old special-case missing-file branch (`Locked` with credentials, `Error("No vault file on this device.")` without) is deleted. NeedsLogin only happens when there is no local vault and no credentials.
  3. First-run restore: `onCreate`'s `onAppStart()` job is joined when the gate is `Working`; `vaultFile.exists()` then dispatches `RestoreDone` (gate `Locked`) else `RestoreFailed(AppGateSync.restoreFailedMessage())` (gate `Error`).
  4. Login: `NeedsLogin` -> panel `onConnect` -> `LoginSubmitted` -> `koofrLogin(String(password))`; on `Success(mountId)` -> `KoofrCredentialStore.save(...)`, `syncController.onLoggedIn().join()`, then `RestoreDone`/`RestoreFailed` from the disk. Failures map through `AppGateSync.loginEvent` to `LoginFailed` (the reducer takes the gate back to `NeedsLogin(error)`). No retry loops. The password `CharArray` is zeroed in a `finally`; the one `String` copy for `koofrLogin`/`save` is the documented UI-boundary limitation (ARCHITECTURE.md, constraint 5).
  5. Session expiry (D19): a collector over `syncController.coordinator.state` dispatches `SessionExpired` when the state is `Error("Wrong Koofr password")` and the gate is `Locked` or `Working`; while `Ready` nothing is dispatched (the status text alone reports it). The collector also feeds `syncStatus` (see 2 below).
  6. `onKoofrResetPassword`: `repository.lock()` first (locks the engine and wipes the entry list — the app-gate.md obligation for `CredentialsReset` from `Ready`), then `credentialStore.clear()`, `syncStateStore.clearBase()`, `syncController.cancelPending()`, `syncStatus.value = Offline("Not connected")`, then `CredentialsReset` (gate -> `NeedsLogin`). The local vault file is NOT deleted.
  7. Settings: `onKoofrAction` calls `syncController.syncNow()` (no more fake "Sync requested" status mutation). `settingsState.copy(koofrStatus = liveSyncStatus.text)` is passed to `VaultRoot`, where `liveSyncStatus` is the real collected state.
- `app/src/main/java/vault/ui/SettingsScreen.kt` (edited): new `SettingsCallbacks.onKoofrResetPassword: () -> Unit`; new "Change Koofr app password" block under the Koofr section — danger-red "Change password" button (`ButtonStyle.Danger`), a confirm step (Cancel/Confirm pair, tags `settings_koofr_reset`, `settings_koofr_reset_cancel`, `settings_koofr_reset_confirm`), and one explanatory line ("The vault on this device is kept."). No other row changed. This is the only other constructor of `SettingsCallbacks` besides MainActivity (grepped all of `app/src`, tests included: MainActivity is the only one), so nothing else needed the fix.
- Status text (card item 2): the repository's `syncState` and Settings `koofrStatus` are now the same `MutableStateFlow syncStatus`, seeded `Offline("Not connected")`. A collector copies the coordinator's real `SyncState` into it while credentials exist. The old hardcoded `"Connected (last sync 2m ago)"` and the `"Sync requested"` fake mutation are gone. Before the first collector emission the flow still shows "Not connected", which is correct on a fresh install.

## Coordinator behaviour with `base == null` after a reset (card item 6, report-only)

Read-only analysis of `SyncCoordinator.runOnce`/`SyncPlanner.plan` with `base == null` and both files present (`mine != null`, `remote != null`), which is the post-reset state:

- If `remote == mine`: `RememberHash(mine)` — the coordinator records the local hash as the new base and reports `Synced`; nothing is uploaded. Correct.
- If `remote != mine`: planner row order gives `MergeThenUpload(expected = remote)` when unlocked, or `DeferMergeUntilUnlock` when locked (`ReplaceLocalFromRemote` only when `mine == base`, impossible with `base == null`, so a locked device defers the merge). So the first run after a reset either just adopts the current state or does a guarded merge; it never blindly uploads over a different remote, because every upload goes through `overwriteIfHash`. No coordinator change needed. Not verified on a device — the reasoning is from the merged planner table and coordinator source only.

## Signatures read from the source before use

| Symbol | Source | Signature |
|---|---|---|
| `AppGate.NeedsLogin` | `vault/ui/AppGate.kt` | `data class NeedsLogin(val error: String? = null) : AppGate` |
| `AppGate.Working` | `vault/ui/AppGate.kt` | `data class Working(val message: String)` |
| `AppGate.Error` | `vault/ui/AppGate.kt` | `data class Error(val message: String)` |
| `AppGates.initial` | `vault/ui/AppGate.kt` | `fun initial(hasLocalVault: Boolean, hasCredentials: Boolean): AppGate` |
| `AppGates.reduce` | `vault/ui/AppGate.kt` | `fun reduce(gate: AppGate, event: AppEvent): AppGate` |
| `AppEvent.*` | `vault/ui/AppGate.kt` | `LoginSubmitted`, `LoginFailed(String)`, `RestoreDone`, `RestoreFailed(String)`, `SessionExpired(String)`, `CredentialsReset` (others unchanged) |
| `KoofrLoginPanel` (new) | `vault/ui/KoofrLoginPanel.kt` | `@Composable fun KoofrLoginPanel(error: String?, onConnect: (CharArray) -> Unit)` |
| `VaultActionButton` | `vault/ui/VaultPrimitives.kt` | `@Composable fun VaultActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, style: ButtonStyle = ButtonStyle.Secondary, enabled: Boolean = true, tag: String = "")` |
| `ButtonStyle` | `vault/ui/VaultPrimitives.kt` | `internal enum class ButtonStyle { Accent, Secondary, Danger }` |
| `VaultColors` | `vault/ui/Colors.kt` | `object VaultColors { Background, Panel, Divider, Text, TextSecondary, Accent, TextOnAccent, Danger, Scrim }` |
| `SettingsCallbacks` | `vault/ui/SettingsScreen.kt` | now `data class SettingsCallbacks(onKoofrAction, onKoofrResetPassword, onAddMagicLinkSender, onRemoveMagicLinkSender, onSaveGmailImapPassword, onPermissionClick, onSelectLockTimeout)` |
| `SettingsUiState` | `vault/ui/SettingsScreen.kt` | `data class SettingsUiState(koofrStatus, magicLinkSenders, gmailImapPassword, permissions, lockTimeout, lockTimeoutOptions)` |
| `koofrLogin` | `koofr/KoofrLogin.kt` | `suspend fun koofrLogin(appPassword: String): KoofrLoginResult` |
| `KoofrLoginResult` | `koofr/KoofrLogin.kt` | `sealed interface { Success(mountId: String), Unauthorized, RateLimited, Offline }` |
| `KoofrCredentialStore.save` | `koofr/KoofrCredentialStore.kt` | `fun save(appPassword: String, mountId: String)` |
| `KoofrCredentialStore.load` | `koofr/KoofrCredentialStore.kt` | `fun load(): KoofrCredentials?` |
| `KoofrCredentialStore.clear` | `koofr/KoofrCredentialStore.kt` | `fun clear()` |
| `DefaultDatabase.PATH` | `koofr/DefaultDatabase.kt` | `const val PATH = "/keepass/digitalis-test.kdbx"` (D20) |
| `PrefsSyncStateStore.clearBase` | `sync/AndroidSyncParts.kt` | `fun clearBase()` |
| `SyncController.syncNow` | `sync/SyncController.kt` (edited) | `fun syncNow(): Job` |
| `SyncController.onAppStart` | `sync/SyncController.kt` (edited) | `fun onAppStart(): Job` |
| `SyncController.onForeground` | `sync/SyncController.kt` (edited) | `fun onForeground(): Job` |
| `SyncController.onLoggedIn` | `sync/SyncController.kt` | `fun onLoggedIn(): Job` (unchanged `= syncNow()`) |
| `SyncController.cancelPending` (new) | `sync/SyncController.kt` (edited) | `fun cancelPending()` |
| `SyncCoordinator.state` | `sync/SyncCoordinator.kt` | `val state: StateFlow<SyncState>` |
| `SyncState` | `vault/ui/VaultRepository.kt` | `sealed interface SyncState { val text: String; Synced(text), Syncing(text), Offline(text), Error(text) }` |
| `KdbxVaultRepository.lock` | `engine/KdbxVaultRepository.kt` | `override fun lock()` (clears the list, locks in scope, emits `lockEvents`) |
| `KdbxVaultRepository.unlock` | `engine/KdbxVaultRepository.kt` | `suspend fun unlock(password: CharArray): VaultEngine.UnlockResult` |
| `KdbxVaultRepository.refreshAfterSync` | `engine/KdbxVaultRepository.kt` | `suspend fun refreshAfterSync()` |
| `VaultEngine.lock` | `engine/VaultEngine.kt` | `suspend fun lock()` |
| `VaultRoot` | `vault/ui/VaultRoot.kt` | `@Composable fun VaultRoot(repository, settingsState, settingsCallbacks, onCopyText, onOpenLink, onCopyLink, onFill, modifier)` |

## Gate-flow table (state, event, source of the event)

| Gate before | Event | Source | Gate after |
|---|---|---|---|
| (process start, no local vault, no credentials) | — | `AppGates.initial` in `onCreate` | `NeedsLogin()` |
| (process start, no local vault, credentials stored) | — | `AppGates.initial` in `onCreate` | `Working("Restoring vault...")` |
| (process start, local vault exists) | — | `AppGates.initial` in `onCreate` | `Locked()` |
| `NeedsLogin` | `LoginSubmitted` | `MainActivity.onConnect` (panel submit) | `Working("Restoring vault...")` |
| `Working` | `LoginFailed("Wrong Koofr password" / rate-limit / Offline text)` | `MainActivity.onConnect` via `AppGateSync.loginEvent` | `NeedsLogin(error)` |
| `Working` | `RestoreDone` | `onConnect`/`onCreate` restore job after `join()` + `vaultFile.exists()` | `Locked()` |
| `Working` | `RestoreFailed("No vault on Koofr at /keepass/digitalis-test.kdbx")` | same, when no local file after the sync | `Error(message)` |
| `Locked` | `UnlockStarted` | `MainActivity.onUnlock` | `Unlocking` |
| `Unlocking` | `UnlockSucceeded` / `UnlockFailed` | repository `unlock` result | `Ready` / `Locked(error)` |
| `Ready` | `Lock` | `repository.lockEvents` (lock button, `KdbxVaultRepository.lock`) | `Locked()` |
| `Locked` / `Working` | `SessionExpired("Wrong Koofr password")` | coordinator state collector (`SyncState.Error` with that exact text) | `NeedsLogin(error)` |
| `Ready` | `SessionExpired` | same collector — dispatched only while `Locked`/`Working`; while `Ready` only the status text shows it | `Ready` (unchanged) |
| `Locked`/`Unlocking`/`Ready`/`NeedsLogin` | `CredentialsReset` | `MainActivity.onKoofrResetPassword` (Settings confirm) | `NeedsLogin()` |
| `Working`/`Error` | `CredentialsReset` | — (not dispatchable there: Settings is unreachable) | unchanged |

## Verified

- `git status` on the branch shows only files in the card's scope (KoofrLoginPanel.kt, AppGateSync.kt, AppGateSyncTest.kt, MainActivity.kt, SettingsScreen.kt, SyncController.kt, this report). No `gradle/`, `libs.versions.toml`, `koofr/*`, `AppGate.kt`, `SyncCoordinator/Planner/Provider`, `EXECUTION-PLAN.md` or `PROGRESS.md` touched.
- Grepped the new and edited files for raw control characters (`[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]`): 0 matches; NUL is written as the escape `'\u0000'`.
- `vault/ui/KoofrLoginPanel.kt` imports nothing from `rx.beta.blocker` or the engine (purity grepped).
- Brace balance checked with a script on every edited/created Kotlin file (0 delta each) — a mechanical typo check only, NOT a compile.
- NOT RUN: `./gradlew testDebugUnitTest`, any compile, any device/Koofr interaction. This session has no Android SDK and no Kotlin compiler (only a shell + git), so nothing was compiled or executed. Everything above is written and read back, not proven by a build. **[OWNER]** run the build and the unit tests, then the fresh-install device flow (wrong password once, then the real app password, restore, unlock), airplane-mode status, and the reset row with a re-login.
- Mutation check NOT RUN (no compiler). To prove the new test bites: change `AppGateSync.loginEvent`'s `Unauthorized` arm to `LoginFailed("bad")` (the fixed-text tests must fail), or change `restoreFailedMessage()` to a hardcoded path (the D20 test must fail).

## Not done / next

- The app-gate.md "persist `LockTimeout.label` in SharedPreferences" obligation is still open (not this card's scope; `onSelectLockTimeout` still only mutates the local settings state).
- TOTP, editing and the importer Settings row remain Phases 3/4/5.
- Flip `DefaultDatabase.PATH` to the real vault only after the Phase 2 acceptance list passes and the owner has a separate backup (D20) — not done here.

## Deviations from the card or plan

- `KoofrLoginPanel` takes `(error, onConnect)` instead of the whole gate. `AppGate` lives in `vault.ui` so the gate could have been the parameter, but the panel is only ever shown for `NeedsLogin`, and passing just the error keeps the panel's surface minimal. The card's own sketch — `NeedsLogin(error)` plus separate `Working(message)` and `Error(message)` views — is what I built; behavior is identical and the callback signature `onConnect(password: CharArray)` is exactly as ordered. `Working` and `Error` keep `MainActivity`'s existing `GateText` (it already renders both in the right style with no buttons, so the card's "if `GateText` is not good enough" condition is false).
- The pure mapping lives in a NEW file `rx/beta/blocker/AppGateSync.kt` rather than inside `MainActivity.kt`: the card asked for a small pure function that can be tested, and `KoofrLoginResult` (in `rx.beta.blocker.koofr`) must not be imported by `vault.ui` (D3/constraint 3), so the mapping cannot sit next to the reducer. The card's scope list ("files you may create or edit") did not name it; I judged it inside the spirit of "MainActivity.kt (only what is needed)" and the hard rule "add UI-free tests only if cheap" — the test is the point. If this counts as a scope violation, merge the object into `MainActivity.kt` and drop the test; nothing else depends on it.
- `SyncController.syncNow/onAppStart/onForeground` gained `Job` returns and a `cancelPending()`: the card said "edit SyncController (only what is needed)", and joining the restore run plus dropping a pending debounce are both needed by items 3 and 6.
- `"Wrong Koofr password"` now appears as a literal in `MainActivity.kt` (session-expiry check) in addition to the coordinator's copy — the coordinator is off-limits, so the activity matches on the text. Flagged in Questions.

## Questions

1. **Session-expiry detection is string-matching the coordinator's state text.** The card forbids editing `SyncCoordinator`, so `MainActivity` compares `state.text == "Wrong Koofr password"`. If that literal ever changes in the coordinator the expiry check silently breaks. Options: (a) keep the string match and add a comment on both literals (done, as built); (b) the reviewer hoists the constant into a shared `sync/` file both import (a one-line coordinator change, out of my scope). Recommendation: (b) at the next review pass; assumption used: (a).
2. **`GateText` for `Working`/`Error`.** The card said to build panel views for them "if `GateText` is not good enough". `GateText` already shows the message in the right style with no buttons. Options: (a) keep `GateText` (as built); (b) a `KoofrWorkingPanel` with a spinner-free status line. Recommendation: (a); assumption used: (a).
3. **Reset while a sync is mid-flight.** `cancelPending()` only drops a run that has not started. A run already holding the coordinator mutex finishes (it may report "Wrong Koofr password" if the credentials were just cleared mid-run, which the collector would then turn into a `SessionExpired` while the gate is already `NeedsLogin` — the reducer ignores it, no harm). Options: (a) accept (as built); (b) cancel in-flight jobs too, which the card's "cancel/ignore pending sync" wording arguably allows. Recommendation: (a) — killing a run mid-download risks the temp-file path; the coordinator cleans up its temp file on any exception, but cancelling a coroutine in the `renameTo` window is exactly the kind of race constraint 6 exists to prevent. Assumption used: (a).

## Owner actions needed

- **[OWNER]** `./gradlew testDebugUnitTest` on the branch (nothing here was compiled) and `./gradlew installDebug`.
- **[OWNER]** Device: fresh install -> login panel appears (no email field) -> wrong password once -> "Wrong Koofr password" (no retry loop) -> real app password -> "Restoring vault..." -> unlock screen -> unlock; airplane mode shows "Offline"; Settings shows the real sync text; "Change Koofr app password" keeps the vault, clears the login, and a new password does not re-upload over a different remote.
- The reviewer then merges into `de-google` and updates `docs/PROGRESS.md`.

Task: phase-2c-login-ui
