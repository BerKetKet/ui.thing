# phase-1-engine

Done: three new files on `task/phase-1-engine`, nothing else touched.
- `engine/LimitsProvider.kt`: `fun Context.databaseLimits(): Limits`, a port of the fork's AppUtil `getLimits` chain (getLimits, isMemorySufficient, getSafeMemoryLimit both overloads, getSafeParallelismLimit), behavior identical, only the entry point renamed.
- `engine/VaultEngine.kt`: `VaultEngine(localFile, binaryDir, limits)` holding one `DatabaseInfo` (D1: the model class extending Database, confirmed present at `database/src/main/java/com/kunzisoft/keepass/model/DatabaseInfo.kt`; the plain `Database` class has no `getEntryInfoById`, so DatabaseInfo it is) and one `Mutex` on every public call. `unlock(password: CharArray): UnlockResult` (Ok / WrongPassword / Failed) loads via `Database.loadData` with `challengeResponseRetriever` throwing, `readOnly=false`, `fixDuplicateUUID=false`, clears the credential in `finally`, closes the database on every failure, never keeps the password. `lock()` is `suspend` (justified inside the file: it must queue behind a slow Argon2 unlock rather than race it). `isOpen = database.loaded`. No logging anywhere.
- `engine/EntryMapper.kt`: `EntryMapper.summaries(database)` and `EntryMapper.detail(database, id)` reusing `EntryRules` `groupLabel` and `sortEntries` (not reimplemented); walks `rootGroup` via `getChildGroups()`/`getChildEntries()`, skipping Recycle Bin and Templates, `EntrySummary.id` is `entry.nodeId.id.toString()` (UUID), detail uses `getEntryInfoById(..., raw = false)` filling title, username, String(password), url, notes, group; `totpSecret` left `""` for phase 4; returns null for an unknown id.

Verified: **not compiled** — no Android SDK, no Kotlin compiler, no shell in this session; everything is source-level verification against the engine and fork code read through the GitHub API, plus one honest admission below. Every engine call used, with where I confirmed it:
- `Database.loadData(databaseStream, masterCredential, challengeResponseRetriever, readOnly, allowUserVerification, cacheDirectory, limits, fixDuplicateUUID, progressTaskUpdater)` — `database/element/Database.kt`, sets `loaded = true`, wraps non-Input exceptions in `DatabaseInputException`.
- `Database.clearAndClose(filesDirectory: File? = null)` — `Database.kt`, clears indexes/binaries/sensitive data and sets `loaded = false`.
- `Database.rootGroup: Group?` — `Database.kt`.
- `Database.groupIsInRecycleBin(group: Group): Boolean`, `Database.groupIsInTemplates(group: Group): Boolean` — `Database.kt`.
- `Database.loaded` (var, private set on loadTimestamp) — `Database.kt`.
- `MasterCredential(password: CharArray?, keyFileData: ByteArray?, hardwareKey: HardwareKey?)` and `MasterCredential.clear()` (clears password/keyFileData, nulls hardwareKey) — `element/MasterCredential.kt`.
- `Group.getChildGroups(): List<Group>`, `Group.getChildEntries(): List<Entry>` — `element/Group.kt`.
- `Entry.nodeId` (`EntryId = NodeId<UUID>`), `Entry.title`, `Entry.username`, `Entry.parent` — `element/Entry.kt`; `NodeId.id` — `element/node/NodeId.kt`.
- `InvalidCredentialsDatabaseException` and `NoMemoryDatabaseException` — `exception/DatabaseException.kt`.
- `Limits(isMemorySufficient: (ULong, LimitOperationType) -> Boolean, parallelism: Long)` — `crypto/kdf/Limits.kt`.
- `DatabaseInfo.getEntryInfoById(entryId: EntryId, raw: Boolean = false): EntryInfo?` — `model/DatabaseInfo.kt`; `EntryInfo` fields (username, password: CharArray, url, notes) — `model/EntryInfo.kt`.
- `EntryRules.groupLabel`, `EntryRules.sortEntries` — `engine/EntryRules.kt` (already merged).
Honest admission: in VaultEngine's first commit I wrote an internal `entryInfoById` helper with an import of `HardwareKey` I had not verified in this repo; the follow-up commit (a990784) removed it, and the final VaultEngine and EntryMapper contain no unverified engine references.

Not done / next: `KdbxVaultRepository` (plan task 5) and UI wiring (tasks 6-8) are not in this card's scope; `getEntryInfoById` is called with `raw = false` per plan; a device test of unlock with the real test vault is the owner's acceptance step.

Deviations from the card or plan: the card said "commit after each file" — there are two extra cleanup commits (VaultEngine cleanup a990784, EntryMapper typo fix bdaf165) because the first versions of both contained typos I caught only by rereading after committing (no compiler to catch them for me, which is exactly why the report insists "not compiled"); final versions compile by inspection. `lock()` is `suspend` rather than a tryLock-free trick; justification is in its KDoc. `EntryMapper` takes `database: DatabaseInfo` as a parameter instead of holding an engine reference, so it stays a plain object with no mutex of its own (caller holds it), as the card's "plain non-suspending functions" requires.

Questions:
1. `detail()` looks the entry up twice (once via `getEntryInfoById`, once by walking to find its group path). The walk can see an entry the info lookup misses only in impossible cases (duplicate UUIDs are tolerated since `fixDuplicateUUID=false`, so a duplicated UUID could theoretically return the wrong duplicate's group). Options: (a) keep as is; (b) have `detail()` return the group from the found `Entry` only, skipping the second lookup. Recommendation: (a) for phase 1; `fixDuplicateUUID=false` means duplicate UUIDs are preserved, and a duplicated-UUID vault is already broken data. Assumption: (a).
2. `summaries()` visits entries directly in the root group even though the root itself is never checked against Recycle Bin/Templates (it cannot be in either, by definition). Assumption: correct per D4.
3. `String(password)` in the mapper copies the password into a String — hard constraint 5 says the UI contract uses String and allows it "beyond the mapper" no further, so this is the one allowed copy. Flagged per the constraint's own wording.

Owner actions needed: review/merge `task/phase-1-engine`; `./gradlew installDebug` when convenient; then the device acceptance steps from the plan (wrong password stays locked, right password shows entries, lock button closes).
