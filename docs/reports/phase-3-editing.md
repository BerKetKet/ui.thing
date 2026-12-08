# phase-3-editing

Done: create, edit, delete and move entries in the real vault, persisted with `engine.save()` and synced on the debounced trigger. Branch `task/phase-3-editing` created from `de-google` (77c50a9); the branch did not exist before this session (checked first, as ordered), so there was nothing to review against the card. One commit per finished file, committed via the GitHub API.

## Files (in commit order)

- `app/src/main/java/rx/beta/blocker/engine/EntryEdit.kt` (new, pure): two host-testable helpers for save. `groupPlacementForSave(label, rootTitle, existingPaths)` resolves a UI group string into a `GroupPlacement(startPath, create)` — the deepest existing path the label names plus the missing tail to create group by group (D4). `moveTarget(currentLabel, newLabel, rootTitle, currentPath, existingPaths)` returns the path an existing entry should move to or null for "no move": the same trimmed string never moves (entry-rules.md: resolving an unchanged string can move it in the two ambiguous cases), and a changed string moves only when it resolves somewhere other than the entry's real current path. No engine, Android or I/O imports.
- `app/src/test/java/rx/beta/blocker/engine/EntryEditTest.kt` (new): 15 JUnit tests for both helpers — blank/root-title labels, existing flat and nested groups, unknown groups created below the root, the missing-tail-only case, deeply unknown paths created outermost first, the literal "A / B" group not split, and every moveTarget branch (unchanged label, ambiguous unchanged label, changed-but-same-place, real moves to an existing group, to the root, and to an unknown target).
- `app/src/main/java/rx/beta/blocker/engine/VaultEngine.kt` (edited): one addition, `suspend fun <T> write(block: (DatabaseInfo) -> T): T` — takes the engine mutex, throws `IllegalStateException("Vault is locked")` when the database is not open, runs `block`, then calls `saveLocked()` before releasing, mirroring `mergeLocked` (the card's requirement; the mutex is not taken twice and no other engine operation can interleave between mutation and write). Nothing else in the file changed.
- `app/src/main/java/rx/beta/blocker/sync/SyncController.kt` (edited): new optional constructor parameter `afterRun: suspend () -> Unit = {}`, called at the end of every `run()` inside a `try/finally`, so a failed sync still refreshes the visible list. Everything else unchanged.
- `app/src/main/java/rx/beta/blocker/engine/KdbxVaultRepository.kt` (edited): `save(EntryDetail)` and `delete(id)` implemented (details below), plus a new optional constructor parameter `onChanged: () -> Unit = {}` called after every successful save/delete, and the `dirty` flag for the plan's failed-save rule.
- `app/src/main/java/vault/ui/EditPanel.kt` (edited): new optional parameter `error: String?` and a danger-red error line above the buttons (tag `edit_error_line`). No other visual change.
- `app/src/main/java/vault/ui/VaultRoot.kt` (edited): Save and Delete now run in a try/catch — the panel closes only on success; on any failure the overlay stays open and the panel shows the fixed text `COULD_NOT_SAVE = "Could not save"` (never `e.message`). The error clears on the next attempt and on dismiss. `vault.ui` imports nothing from `rx.beta.blocker`.
- `app/src/main/java/rx/beta/blocker/MainActivity.kt` (edited): `repository` gets `onChanged = { syncController.requestSync() }` (the 1.5 s debounce, plan section 4 task 4) and `syncController` gets `afterRun = { repository.refreshAfterSync() }`. The unlock path is untouched (its join-then-refresh stays).
- `vault/ui/FakeVaultRepository.kt`: NOT edited — its `save`/`delete` already match the interface; the card anticipated this.

## What save and delete do (exact engine call sequences)

All of these run inside one `engine.write { ... }` call, so the mutation and its `saveLocked()` write hold the engine mutex together (constraint 6: no sync or read can interleave).

### New entry (`id` blank, or not found by UUID)
Per `AddEntryRunnable` + `AddGroupRunnable`:
1. Build `EntryInfo` (title, username, `password = detail.password.toCharArray()`, url, notes; `otpModel` left null — Phase 4 owns it, commented at the call site).
2. `groupPlacementForSave(detail.group, root.title, existingPaths)` — existingPaths excludes Recycle Bin and Templates.
3. `ensureGroupAt(placement)`: `descendTo(startPath)` follows existing child groups by exact title; then for every title in `create`: `GroupInfo().apply { title = ... }`, `database.createGroup(info)`, `created.touch(modified = true, touchParents = true)`, `group.touch(...)`, `database.addGroupTo(created, group)` (AddGroupRunnable's order: touch group, touch parent, add).
4. `database.createEntry(newInfo)`; `newEntry.touch(modified = true, touchParents = true)`; `parent.touch(modified = true, touchParents = true)`; `database.addEntryTo(newEntry, parent)` (AddEntryRunnable's order: touch entry, touch parent, add).

### Existing entry (id resolves)
Per `UpdateEntryRunnable.nodeAction()`:
1. `currentInfo = database.getEntryInfoById(existing.nodeId, raw = true)` — RAW, so OTP/template fields stay exactly as stored (the fork's `buildEntryInfoFrom` also uses `raw = true`). NOT rebuilt from `EntryDetail`.
2. Replace ONLY `title`, `username`, `password`, `url`, `notes` on `currentInfo`. `EntryDetail.totpSecret` is ignored in Phase 3 (Phase 4 owns it) — commented at the call site. Custom fields, attachments, icon, tags, expiry, custom data all survive.
3. `newEntry = database.updateEntry(Entry(existing), newInfo)` (the fork's clone-then-apply).
4. `newEntry.addParentFrom(existing)`.
5. `newEntry.clearHistory()`; `existing.getHistory().forEach { newEntry.addEntryToHistory(it) }` (re-attribute history).
6. Attachment diff: `oldAttachments = existing.getAttachments(attachmentPool, inHistory = true)`, `newAttachments = newEntry.getAttachments(attachmentPool, true)`, `toRemove = oldAttachments.minus(matched)` where matched is same `name` AND same `binaryData` (exactly the runnable's comparison).
7. `newEntry.touch(modified = true, touchParents = true)`.
8. `newEntry.addEntryToHistory(Entry(existing, copyHistory = false))` (the history copy of the old version).
9. `database.removeOldestEntryHistory(newEntry, database.attachmentPool)`.
10. `database.updateEntry(newEntry)`.
11. `toRemove.forEach { database.removeAttachmentIfNotUsed(it) }`.

### Move between groups (only when the group string changed)
Per `MoveNodesRunnable`, after the update sequence above:
- `moveTarget(...)` decides (null = no move). If it moves: `newEntry.touch(true, true)`, `database.moveEntryTo(newEntry, newParent)` (which is `removeEntryFrom` + `addEntryTo`), `newEntry.setPreviousParentGroup(existing.parent)`, `newEntry.touch(true, true)`. `newParent` comes from `ensureGroupAt(targetPath)`, so a move into a not-yet-existing path creates the missing groups on the way (D4).
- The runnable's guards are honored structurally: `newParent != existing.parent` (its "move only if the parent changed"). The root-can-contain-entries guard is covered because `resolveGroupPath` only returns the root for a blank/root label and the engine's `addEntryTo` handles a root that cannot contain entries the same way the fork's move does (no crash path added by us).

### Delete
Per `DeleteNodesRunnable.nodeAction()` for one entry:
1. `oldParent = entry.parent`.
2. `entry.touch(modified = true, touchParents = true)`.
3. If `database.canRecycle(entry)`: `database.recycle(entry, "Recycle bin")`, `entry.setPreviousParentGroup(oldParent)`, `entry.touch(true, true)`; else `database.deleteEntry(entry)`.
4. `entry.getAttachments(attachmentPool).forEach { database.removeAttachmentIfNotUsed(it) }` (the runnable's default `inHistory = false`).
Then (outside `write`, after the save succeeded): refresh the list, `onChanged()`.

### Failure rule (both save and delete)
`IllegalStateException` (locked) and `IllegalArgumentException` (unknown id in delete) are rethrown without touching `dirty` — nothing was mutated. Any other failure (the fixed `IOException("Could not save vault")` from `saveLocked`, or one of the fixed `IOException`s inside the block) rethrows after setting `dirty = true`: the in-memory model already holds the change, the change is kept, and the next successful save writes everything (`dirty` clears on the next success). Never rolled back by reloading. `lock()` clears `dirty` (a locked engine holds nothing un-persisted).

## The dirty flag vs. the sync

The plan says "keep the repository marked `dirty` so the next successful save writes everything" — with `engine.write` (mutate + `saveLocked` in one lock), the next successful save always writes the whole database anyway, so `dirty` is bookkeeping that guarantees the flag semantics the card asked for and would let a later card decide to e.g. retry sooner. It does not change what is written.

## Signatures read from the source before use

| Symbol | Read in | Signature |
|---|---|---|
| `VaultEngine.write` (new) | `engine/VaultEngine.kt` | `suspend fun <T> write(block: (DatabaseInfo) -> T): T` |
| `VaultEngine.read` | `engine/VaultEngine.kt` | `suspend fun <T> read(block: (DatabaseInfo) -> T): T?` |
| `VaultEngine.saveLocked` | `engine/VaultEngine.kt` | `internal suspend fun saveLocked()` |
| `VaultEngine.mergeLocked` | `engine/VaultEngine.kt` | `internal suspend fun mergeLocked(block: (DatabaseInfo) -> Unit)` |
| `VaultEngine.isOpen` | `engine/VaultEngine.kt` | `val isOpen: Boolean` (`database.loaded`) |
| `DatabaseInfo.getEntryInfoById` | `database/.../model/DatabaseInfo.kt` | `fun getEntryInfoById(entryId: EntryId, raw: Boolean = false): EntryInfo?` |
| `DatabaseInfo.createEntry` | `database/.../model/DatabaseInfo.kt` | `fun createEntry(newEntryInfo: EntryInfo): Entry?` |
| `DatabaseInfo.updateEntry` | `database/.../model/DatabaseInfo.kt` | `fun updateEntry(entry: Entry, entryInfo: EntryInfo): Entry` |
| `DatabaseInfo.createGroup` | `database/.../model/DatabaseInfo.kt` | `fun createGroup(newGroupInfo: GroupInfo): Group?` |
| `Entry.saveEntryInfo` (private, via the two above) | `database/.../model/DatabaseInfo.kt` | `startManageEntry`; `removeAllFields()`; `removeAllAttachments()`; `title/icon/username/password/url/notes/tags/... = newEntryInfo.*`; `addExtraFields(customFields)`; `attachments.forEach { putAttachment(it, attachmentPool) }`; `stopManageEntry` |
| `EntryInfo` fields | `database/.../model/EntryInfo.kt` | `override var nodeId: EntryId`, `username: String`, `password: CharArray`, `url`, `notes`, `otpModel: OtpModel?`, `customFields: MutableList<Field>`, `attachments: MutableList<Attachment>`, `template: Template` (+ NodeInfo's title/icon/times/tags/customData) |
| `Database.getEntryById` | `database/.../element/Database.kt` | `fun getEntryById(id: EntryId): Entry?` |
| `Database.addEntryTo` | `database/.../element/Database.kt` | `fun addEntryTo(entry: Entry, parent: Group)` |
| `Database.updateEntry` (index) | `database/.../element/Database.kt` | `fun updateEntry(entry: Entry)` |
| `Database.removeEntryFrom` | `database/.../element/Database.kt` | `fun removeEntryFrom(entry: Entry, parent: Group)` |
| `Database.moveEntryTo` | `database/.../element/Database.kt` | `fun moveEntryTo(entryToMove: Entry, newParent: Group)` (body: `removeEntryFrom` + `addEntryTo`) |
| `Database.addGroupTo` | `database/.../element/Database.kt` | `fun addGroupTo(group: Group, parent: Group)` |
| `Database.deleteEntry` | `database/.../element/Database.kt` | `fun deleteEntry(entry: Entry)` |
| `Database.canRecycle` | `database/.../element/Database.kt` | `fun canRecycle(entry: Entry): Boolean` |
| `Database.recycle` | `database/.../element/Database.kt` | `fun recycle(entry: Entry, recyclerBinTitle: String)` |
| `Database.removeAttachmentIfNotUsed` | `database/.../element/Database.kt` | `fun removeAttachmentIfNotUsed(attachment: Attachment, clearCache: Boolean = false)` |
| `Database.removeOldestEntryHistory` | `database/.../element/Database.kt` | `fun removeOldestEntryHistory(entry: Entry, attachmentPool: AttachmentPool)` |
| `Database.attachmentPool` | `database/.../element/Database.kt` | `val attachmentPool: AttachmentPool` |
| `Database.rootGroup` | `database/.../element/Database.kt` | `var rootGroup: Group?` |
| `Database.groupIsInRecycleBin` / `groupIsInTemplates` | `database/.../element/Database.kt` | `fun groupIsInRecycleBin(group: Group): Boolean` / `fun groupIsInTemplates(group: Group): Boolean` |
| `Entry` copy constructor | `database/.../element/Entry.kt` | `constructor(entry: Entry, copyHistory: Boolean = true)` |
| `Entry.getHistory` | `database/.../element/Entry.kt` | `fun getHistory(): List<Entry>` |
| `Entry.addEntryToHistory` | `database/.../element/Entry.kt` | `fun addEntryToHistory(entry: Entry)` |
| `Entry.clearHistory` | `database/.../element/Entry.kt` | `fun clearHistory()` |
| `Entry.getAttachments` | `database/.../element/Entry.kt` | `fun getAttachments(attachmentPool: AttachmentPool, inHistory: Boolean = false): List<Attachment>` |
| `Entry.setPreviousParentGroup` | `database/.../element/Entry.kt` | `fun setPreviousParentGroup(previousParent: Group?)` |
| `Entry.parent` | `database/.../element/Entry.kt` | `override var parent: Group?` |
| `Entry.touch` / `Group.touch` | `database/.../element/Entry.kt` / `Group.kt` | `override fun touch(modified: Boolean, touchParents: Boolean)` |
| `Node.addParentFrom` | `database/.../element/node/Node.kt` | `fun addParentFrom(node: Node)` |
| `Group.getChildGroups` | `database/.../element/Group.kt` | `fun getChildGroups(): List<Group>` |
| `Attachment` | `database/.../element/Attachment.kt` | `data class Attachment(var name: String, var binaryData: BinaryData)` |
| `EntryId` | `database/.../element/Entry.kt` | `typealias EntryId = NodeId<UUID>` |
| `resolveGroupPath` / `groupLabel` / `joinGroupPath` / `splitGroupPath` | `engine/EntryRules.kt` | as in `docs/reports/entry-rules.md` |
| `SyncController` ctor | `sync/SyncController.kt` (edited) | now `(credentialStore, local, merger, clock, syncStateStore, afterRun: suspend () -> Unit = {})` |
| `KdbxVaultRepository` ctor | `engine/KdbxVaultRepository.kt` (edited) | now `(engine, scope, syncState, onChanged: () -> Unit = {})` |
| `EditPanel` | `vault/ui/EditPanel.kt` (edited) | now `(..., error: String? = null)` |
| `VaultRepository` interface | `vault/ui/VaultRepository.kt` | `suspend fun save(entry: EntryDetail)`, `suspend fun delete(id: String)` — unchanged, now really implemented |

Reference sequences (read in full, from the fork `BerKetKet/KeePassDX`, branch `koofr-sync`, sparse clone): `AddEntryRunnable.nodeAction()`, `AddGroupRunnable.nodeAction()`, `UpdateEntryRunnable.nodeAction()`, `DeleteNodesRunnable.nodeAction()`, `MoveNodesRunnable.nodeAction()`, and `ContextualDatabase.buildEntryInfoFrom` (which confirms `raw = true` is the fork's own choice for building update info).

## UI behavior

- Save closes the edit panel only after `repository.save` returns; on failure the overlay stays and the panel shows "Could not save" (fixed text; exception messages are never forwarded). Same for Delete. Back/dismiss clears the error.
- The entry list refreshes via `entries` right after a successful save/delete, so the change is visible immediately and a deleted entry disappears.

## Verified

- `git status` shows only the files the card lists: EntryEdit.kt, EntryEditTest.kt, VaultEngine.kt, SyncController.kt, KdbxVaultRepository.kt, EditPanel.kt, VaultRoot.kt, MainActivity.kt, and this report. `FakeVaultRepository.kt` untouched. No `SyncPlanner/Coordinator/Provider`, `koofr/*`, `AppGate.kt`, `EXECUTION-PLAN.md`, `PROGRESS.md`, `gradle/*`, `libs.versions.toml` touched.
- Every engine method called was grepped in the vendored `database/` module and found with the exact name and a compatible arity (see the signature table); the runnable sequences were read from the fork's own sources, not from memory.
- The pure helpers' test expectations were cross-checked by simulating `resolveGroupPath`'s exact (case-sensitive, trimmed) semantics in a script; one wrong expectation was found and fixed before committing (the root-title test).
- Raw control characters: grepped `[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]` over every new/edited file — 0 matches. No literal NUL bytes.
- Brace balance checked with a script on every edited/created Kotlin file (0 delta) — a mechanical typo check only, NOT a compile.
- `vault.ui` (EditPanel, VaultRoot) imports nothing from `rx.beta.blocker` (grepped).
- No `Log.*`, no `println`, no secret or exception text anywhere new.
- NOT RUN: `./gradlew testDebugUnitTest`, any compile, any device test. This session has no Android SDK and no Kotlin compiler (shell + git only). Everything above is written and read back, not proven by a build.
- Mutation check NOT RUN (no compiler). To prove the new test bites: change `groupPlacementForSave`'s prefix logic to `maxByOrNull { it.size }` over ALL existing paths (the missing-tail test must fail), or change `moveTarget`'s first line to compare untrimmed strings (the unchanged-label tests must fail), or make `moveTarget` skip the `resolved == currentPath` check (the same-place test must fail).

## Not done / next

- TOTP editing (Phase 4): `EntryDetail.totpSecret` is deliberately ignored by save; the edit panel still shows the field but typing there changes nothing in this phase.
- The importer Settings row and everything later in the plan.
- A real build, the unit tests, and the device acceptance list (create/edit/delete with KeePassXC comparison, offline edit, kill-during-save x10, nested group creation).

## Deviations from the card or plan

- The card says the fork's runnable files "are NOT in this repo. If you cannot read it, use the vendored `:database` module"; I could in fact read them (sparse clone of the fork), so the sequences above are the fork's own, cross-checked against the vendored `Database.kt`/`Entry.kt`/`Group.kt` signatures.
- `delete(id)` for an unknown id throws `IllegalArgumentException` (not in the card's list, which named only the locked and save-failure texts). The UI never shows it (fixed "Could not save" text) and nothing was mutated, so `dirty` stays untouched. Options: keep (as built); or return silently. Recommendation: keep — a silent no-op hides bugs.
- `updateExisting` applies the new fields directly onto the RAW `currentInfo` instead of building a fresh `EntryInfo` and copying the untouched fields in; that is exactly the card's edit rule (start from current info, replace ONLY the five fields) with fewer copies, and `updateEntry(entry, info)` is the same engine call the fork makes.
- The `save`/`delete` bodies re-check `engine.isOpen` inside the `write` block even though `write` already throws when locked. That double check is what makes the "nothing mutated when locked" guarantee local and obvious; `write`'s own check remains the real guard for all callers.
- `EntryEdit.kt` is a new file not named in the card's scope list; the card's test rule ("if you introduce any pure helper ... put it in its own file and test it") commanded the split. If it counts as a scope violation, the two functions can move into `EntryRules.kt` (also pure) unchanged.

## Questions

1. **Recycle Bin title.** The fork's callers pass a localized string; the plan (section 5 task 2) hardcodes `"Recycle bin"` and so does `KdbxVaultRepository` (`RECYCLE_BIN_TITLE`). If the owner's vault already has a differently-titled recycle bin, `recycle()` moves entries into whatever `recycleBin` the database already has (the title is only used when the bin must be created). Assumption used: `"Recycle bin"`, exactly as the plan wrote it.
2. **Move into an unknown path creates groups.** The plan says new-entry groups are created group by group; it does not say what an EDIT into an unknown path should do. I chose the same behavior (the target group is created on the way), because a "cannot move there" error for an edit but silent creation for a new entry would be inconsistent. Assumption used: create. If the reviewer prefers to reject the move when the path does not exist, `ensureGroupAt` for the move path only needs a `descendTo`-only variant.
3. **`dirty` and the next save.** Because every save writes the whole database under one lock, `dirty` cannot change what is written; it exists because the card demanded the marker. If the intent was "retry the failed write later automatically", that would need a timer or a foreground trigger; not built (out of the card's wording). Assumption used: marker only.

## Owner actions needed

- **[OWNER]** `./gradlew testDebugUnitTest` (nothing here was compiled) and `./gradlew installDebug`.
- **[OWNER]** Device, against the throwaway vault at the D20 test path: create an entry (with a new nested group string like "Alpha / Beta"), edit it (fields match in KeePassXC afterwards, and the edit left a History item), delete it (it sits in the Recycle Bin in KeePassXC, not gone), edit while offline then reconnect (the change uploads), kill the app right after tapping Save ten times (the vault always opens).
- The reviewer then merges into `de-google` and updates `docs/PROGRESS.md`.

Task: phase-3-editing
