# sync-coordinator

Done:
- `sync/SyncProvider.kt`: `SyncProvider` (`remoteVersion`, `download`, `upload(path, bytes, expectedVersion)`, `create`; all `suspend`, hashes lowercase hex MD5) and `sealed class SyncException` with `Conflict`, `Unauthorized`, `RateLimited`, `Offline`, `AlreadyExists`. Messages are fixed constants, so no network text can ride inside an exception.
- `sync/SyncCoordinator.kt`: `SyncCoordinator(provider, local, merger, clock, store, remotePath, canSync)` plus the small interfaces `LocalVaultStore`, `VaultMerger`, `SyncClock`, `SyncStateStore`. `sync()` and `onUnlocked()` run one plan from the untouched `SyncPlanner` under a single `Mutex`. `state: StateFlow<vault.ui.SyncState>` and `mergePending` are exposed.
  - DownloadFresh / ReplaceLocalFromRemote: download, check `md5(bytes) == remote`, `writeTemp`, then re-check that the local hash is unchanged **and** the vault is still locked, then `commitTemp` (rename). Any other exit discards the temp file. Remember `remote` as base.
  - Upload: bytes are read once, hashed, sent with `expectedVersion = expected`; the returned hash must equal our hash, then it becomes the base.
  - MergeThenUpload: download, md5 check, `merger.mergeIntoOpenVault`, read the merged file, upload guarded by the remote hash.
  - One retry (two attempts total) when the remote moved (`Conflict`, or `AlreadyExists` on create) or the local file or lock state changed during a replace. Every attempt re-plans from fresh hashes. After the second try: Error "Koofr changed while syncing, will retry".
  - DeferMergeUntilUnlock sets `mergePending`; `onUnlocked()` runs a sync, which now plans MergeThenUpload.
  - Failed merge (D10): uploads `/keepass/master.keepass.conflict-<ms>.kdbx` with the pre-merge local bytes, once per local hash (`conflictHash` in the store, recorded only after the upload succeeds); state is Error "Conflict: your version was saved as a copy on Koofr". Repeats report the same error without a second upload.
  - Errors: Offline gives `Offline("Offline")`, Unauthorized gives "Wrong Koofr password", RateLimited gives "Koofr is rate limiting, try later" (no retry), anything else gives "Sync failed". Exception text is never copied. Cancellation restores the previous state and is rethrown.
  - `canSync` (default true) false means the run does nothing, for "no stored credentials".
- Tests in `app/src/test/java/rx/beta/blocker/sync/`: `SyncCoordinatorTest` (41 tests) and `SyncFakes.kt` (in-memory provider, local store, merger, clock, state store, with hooks that change the world mid-run).

Verified:
- Compiled with the Kotlin 2.0.0 compiler (GitHub release zip) against `kotlinx-coroutines-core-jvm.jar` and `kotlin-stdlib.jar` from that zip, together with the real `SyncPlanner.kt` and `vault.ui/VaultRepository.kt` (for `SyncState`). JDK 21.
- Ran against a **stub JUnit** (my own `@Test`, `Assert`, and a reflection runner): `passed=41 failed=0`. Real JUnit and `./gradlew testDebugUnitTest` were **not run**. The tests use only `org.junit.Test` and `Assert.assertEquals/True/False/Null` plus `runBlocking`.
- Mutation checks on a scratch copy, each caught by at least one test: upload guarded by the wrong hash (5 tests fail), merge upload guarded by the wrong hash (3), skipped md5 check on download (2), skipped local-changed check (2), skipped unlocked check before the swap (1), conflict copy on every run (1), conflict hash never recorded (1), no retry (6), no mutex (1), raw exception text in state (1), skipped upload verification (1), skipped create verification (1), no lowercase normalising (1), `mergePending` never set (3), wrong base remembered (2), temp file never discarded (4). Two of my first mutants did not apply or survived (a wrong pattern, and a redundant discard in my own code); I fixed the code and tests and re-ran them, and all now die.
- Not run: anything on a device, against Koofr, or against the real engine.

Not done / next:
- The Android implementations of `LocalVaultStore` (files in `filesDir`, md5 of the file), `VaultMerger` (`mergeData` plus save, task 4 and phase 3), `SyncClock`, `SyncStateStore` (SharedPreferences `sync_state`), and the Koofr `SyncProvider`. The coordinator's blocking local-file calls should be made from `Dispatchers.IO` by the caller.
- Triggers (login, start, unlock, 1.5 s debounce after save, foreground) and wiring `state` into `VaultRepository.syncState`. The coordinator does not debounce.
- After a merge the repository must refresh its entry list (the merger or the caller does that).

Deviations from the card or plan:
- Uses `vault.ui.SyncState` (existing, four cases) instead of a second type. No fifth case, so a deferred merge is reported as `Synced("Koofr has changes, they will merge after unlock")`.
- Added `SyncException.AlreadyExists` (the fork has it, plan section 4 says to keep it) and a `canSync` parameter (plan: "if no credentials, does nothing").
- The retry covers every plan that can hit a moved remote (Upload, CreateRemote, Merge, and the replace race), not just MergeThenUpload. The plan text says "at most twice" for merge and the card says one retry; I followed the card.
- The planner's `CreateRemote` (local file, no base, no remote) is implemented with `provider.create`; D7 only rules out building a brand-new vault.

Questions:
- A deferred merge currently shows as `Synced(...)`, which is not red and not a spinner. Options: keep; or add `SyncState.Pending` in `vault.ui` (outside my scope). Recommendation: keep until the UI needs to tell them apart. Assumption used: keep.
- If a run is cancelled mid-way I restore the old state. Assumption used: that is what a user expects.

Owner actions needed: none for this task. When it is merged, run `./gradlew testDebugUnitTest` once, since I could only use a stub JUnit.
