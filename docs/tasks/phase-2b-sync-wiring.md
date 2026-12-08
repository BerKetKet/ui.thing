# Task card: phase-2b-sync-wiring

You are a task session. Read `AGENTS.md`, `docs/WORKFLOW.md`, then in `docs/EXECUTION-PLAN.md` sections 0 (constraints), 4 (Phase 2, tasks 4 and 7 only) and decisions D5, D10, D12, D13, D19, D20. Then read `docs/reports/sync-coordinator.md`, `docs/reports/phase-2a-koofr.md`, `app/src/main/java/rx/beta/blocker/sync/SyncCoordinator.kt`, `SyncProvider.kt`, `engine/VaultEngine.kt`, `engine/KdbxVaultRepository.kt`, `MainActivity.kt`.

Branch: `task/phase-2b-sync-wiring` from `de-google`. Commit often. Never push to `de-google` or `main`. You cannot compile: say so in the report and be extra careful with imports and signatures (check every engine/koofr signature by reading the file, not from memory).

## Goal
Give the already-merged pure `SyncCoordinator` its Android implementations and wire it, with NO new UI. After this card the app can sync once something calls `coordinator.sync()`, and `repository.syncState` shows the real state. Login UI comes in the next card (2C); until then nothing creates a provider, so the app behaves exactly as today when no Koofr credentials are stored.

## Scope (files you may create or edit)
- NEW `app/src/main/java/rx/beta/blocker/sync/AndroidSyncParts.kt`:
  - `class FileLocalVaultStore(localFile: File, tempFile: File) : LocalVaultStore` (MD5 hex via `SyncCoordinator.md5Hex`; `writeTemp`, `commitTemp` = `renameTo` with a clear failure if it returns false (throw IOException), `discardTemp`). Local file is `filesDir/master.keepass.kdbx`, temp is `filesDir/master.tmp` (D12).
  - `class PrefsSyncStateStore(prefs: SharedPreferences) : SyncStateStore` (keys `baseHash`, `conflictHash`; plain prefs are fine, they hold file hashes only). Add `fun clearBase()` used later by "Change Koofr app password".
  - `class SystemSyncClock : SyncClock` (`System.currentTimeMillis()`, `formatTime` = `HH:mm` in the device zone via `java.text.SimpleDateFormat` or `java.time` with desugaring check: minSdk is 23, so use `SimpleDateFormat`).
  - `class EngineVaultMerger(engine: VaultEngine) : VaultMerger` implementing `isUnlocked = engine.isOpen` and `mergeIntoOpenVault(incoming)` per plan section 4 task 4 (`database.mergeData(...)` exactly as written there, stream from the bytes, then `engine.save()`).
- EDIT `engine/VaultEngine.kt`: add `suspend fun save()` per plan task 4 "save()": `checkVersion()`, `saveData` into `filesDir/master.tmp` (temp target must be the SAME path `FileLocalVaultStore` uses, pass it in the constructor), rename over the real file, all under the engine mutex. On any failure leave the real file untouched and throw `IOException("Could not save vault")` (fixed text). Add an internal `saveLocked()` if `mergeIntoOpenVault` runs while the mutex is held; decide carefully to avoid a deadlock (Kotlin `Mutex` is not reentrant) and write the decision in the report.
- EDIT `engine/KdbxVaultRepository.kt`: `syncState` becomes the coordinator's `state` when a coordinator is supplied (constructor parameter `syncState: StateFlow<SyncState>` with the current `Local only` flow as default); after a merge or a replaced local file, expose `suspend fun refreshAfterSync()` that reloads the entry list from the open database (if unlocked). Do not touch editing.
- EDIT `MainActivity.kt`: build the parts and a `SyncController` (below) and hold it in the composition root; if no credentials are stored, do nothing new.
- NEW `app/src/main/java/rx/beta/blocker/sync/SyncController.kt`: owns a `CoroutineScope` (Dispatchers.Default + SupervisorJob), the coordinator, and the triggers. API: `requestSync()` (debounced 1.5 s, coalescing), `syncNow()`, `onAppStart()`, `onForeground()`, `onUnlocked()`, `onLoggedIn()`. Credentials come from `KoofrCredentialStore.load()`; `KoofrRestProvider` is created per run from the stored `KoofrCredentials` (so a changed password takes effect on the next run). The coordinator's `canSync` returns `store.load() != null`. Triggers per plan section 4 task 4: after login, app start, after unlock, onStart (foreground). No polling, no service. Use `DefaultDatabase.PATH` for the remote path. Keep the `VaultEngine` and `LocalVaultStore` access serialized by the engine mutex, not a second lock.
- NEW tests only if pure and feasible: a `SyncControllerDebounceTest` using `kotlinx-coroutines-test` ONLY if it is already a test dependency; otherwise skip tests and say so.
- Report: `docs/reports/phase-2b-sync-wiring.md` (template in WORKFLOW.md), including a table of every signature you relied on and the file you read it in.

## Hard rules
- `vault.ui` must not import `rx.beta.blocker`. No logging of secrets, hashes of secrets, entries or exception text; no `Log.*` calls in sync code at all.
- Never upload without the coordinator's guarded paths. Do not edit `SyncPlanner`, `SyncCoordinator`, `SyncProvider`, `koofr/*`, `docs/EXECUTION-PLAN.md`, `docs/PROGRESS.md`, `gradle/*`. If one of them must change, stop and say why in the report instead.
- Do not touch `libs.versions.toml` (last time an unrequested edit broke the Compose aliases).
- The real vault must never be involved: D20 path stays `/keepass/digitalis-test.kdbx`.

## Done when
All items above exist, imports are consistent, the report lists risks and anything you could not verify without a compiler, and `git status` shows only the files in scope.
