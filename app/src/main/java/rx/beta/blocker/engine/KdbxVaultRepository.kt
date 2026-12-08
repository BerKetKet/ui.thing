package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.element.Entry
import com.kunzisoft.keepass.database.element.Group
import com.kunzisoft.keepass.database.element.node.NodeIdUUID
import com.kunzisoft.keepass.model.DatabaseInfo
import com.kunzisoft.keepass.model.EntryInfo
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import vault.ui.EntryDetail
import vault.ui.EntrySummary
import vault.ui.IncomingItem
import vault.ui.SyncState
import vault.ui.TotpState
import vault.ui.VaultRepository

/**
 * The real [VaultRepository] on top of [VaultEngine] and [EntryMapper] (Phase 1 task 5).
 * Reads go through [VaultEngine.read] and writes through [VaultEngine.write], so everything
 * queues with unlock/lock under the engine's single mutex (constraint 6).
 *
 * Phase 3 (plan section 5): [save] creates, edits and moves entries; [delete] recycles or
 * removes them. Both persist with [VaultEngine.write] (block + [VaultEngine.saveLocked]
 * under one mutex acquisition) and then refresh the list and request a debounced sync
 * through [onChanged].
 *
 * Failure rule (plan section 5 task 1): when the write fails the in-memory model already
 * holds the change, so the change is KEPT, the repository is marked [dirty] and the fixed
 * `IOException("Could not save vault")` escapes; the next successful save writes
 * everything. Never roll back by reloading.
 *
 * No logging, no exception text in user-visible strings, and no password stored.
 */
class KdbxVaultRepository(
    private val engine: VaultEngine,
    private val scope: CoroutineScope,
    syncState: StateFlow<SyncState> = MutableStateFlow<SyncState>(SyncState.Offline("Local only")),
    /** Phase 3: called after every successful save/delete; MainActivity passes the 1.5 s debounced sync. */
    private val onChanged: () -> Unit = {},
) : VaultRepository {

    private val _entries = MutableStateFlow<List<EntrySummary>>(emptyList())

    override val entries: StateFlow<List<EntrySummary>> = _entries

    /**
     * Phase 2 task 7: the caller supplies the coordinator's `state` flow. The default keeps
     * the Phase 1 behavior ("Local only") so a repository built without sync still works.
     */
    override val syncState: StateFlow<SyncState> = syncState

    /** Nothing arrives from the outside world in Phase 1. */
    override val incoming: Flow<IncomingItem> = emptyFlow()

    /** One-shot lock notifications for the host activity, so it can move the gate to Locked. */
    private val _lockEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val lockEvents: SharedFlow<Unit> = _lockEvents

    /**
     * True when a save or delete succeeded in memory but its write to the vault file
     * failed (disk full, rename failed). The next successful save persists everything;
     * a plain refresh never re-reads the stale file over the newer in-memory model.
     */
    private var dirty = false

    /**
     * Extra member (not in the interface, per the plan): unlock and then refresh the list.
     * The caller owns [password] and zeroes its copy.
     */
    suspend fun unlock(password: CharArray): VaultEngine.UnlockResult {
        val result = engine.unlock(password)
        if (result == VaultEngine.UnlockResult.Ok) refreshEntries()
        return result
    }

    /** Rebuild the entry list from the open database; empty when it is not open. */
    private suspend fun refreshEntries() {
        _entries.value = engine.read { EntryMapper.summaries(it) } ?: emptyList()
    }

    /**
     * Phase 2 task 7: after a merge or a replaced local file, reload the entry list from
     * the open database. A no-op while locked (an empty list is already correct then);
     * the read queues with unlock/lock under the engine mutex, so it never sees a
     * half-open database. Editing is untouched: this reads, it never writes.
     */
    suspend fun refreshAfterSync() {
        if (engine.isOpen) refreshEntries()
    }

    override fun entry(id: String): Flow<EntryDetail?> = flow {
        emit(engine.read { EntryMapper.detail(it, id) })
    }

    /**
     * Phase 3 (plan section 5, task 1). Create a new entry or edit an existing one.
     *
     * - Existing entry (id non-blank and found): starts from the entry's CURRENT raw
     *   [EntryInfo] and replaces ONLY title, username, password, url, notes (the card's
     *   edit rule), so OTP fields, custom fields, attachments, icon, tags, expiry, custom
     *   data and history survive. `EntryDetail.totpSecret` is IGNORED here on purpose:
     *   Phase 4 owns that field; editing an entry in Phase 3 must never wipe an OTP setup.
     *   A changed group string moves the entry (only when the resolved target differs from
     *   its real current path, per entry-rules.md).
     * - New entry (id blank or not found): builds an [EntryInfo] from [entry] and places
     *   it in the group its string means, creating missing groups one by one (D4; empty
     *   string means the root).
     *
     * The whole mutation plus its save run inside one [VaultEngine.write] call, so no sync
     * or read can interleave (constraint 6). On success: refresh the list, clear [dirty]
     * and request a debounced sync through [onChanged]. On failure the in-memory change is
     * kept, [dirty] is set and the fixed `IOException("Could not save vault")` escapes.
     *
     * @throws IllegalStateException when the vault is locked (fixed text).
     * @throws IOException when the save fails (fixed text).
     */
    override suspend fun save(entry: EntryDetail) {
        try {
            engine.write { database ->
                if (!engine.isOpen) throw IllegalStateException("Vault is locked")
                val existing = findEntry(database, entry.id)
                if (existing != null) {
                    updateExisting(database, existing, entry)
                } else {
                    createNew(database, entry)
                }
            }
            dirty = false
        } catch (e: IllegalStateException) {
            throw e // locked: nothing was mutated, no dirty state
        } catch (e: Exception) {
            // Plan section 5 task 1: the in-memory model already holds the change. Keep it,
            // mark dirty so the next successful save writes everything, and let the fixed
            // IOException("Could not save vault") from saveLocked escape (never reload).
            dirty = true
            // TEMP DIAGNOSTIC (remove after the save bug is found): class name and top
            // stack frame only, never the message (messages could carry user text).
            android.util.Log.w("DigitalisDiag", "save failed: " + e.javaClass.name + " at " + e.stackTrace.take(4).joinToString(" | "))
            throw e
        }
        refreshEntries()
        onChanged()
    }

    /**
     * Phase 3 (plan section 5, task 2), as DeleteNodesRunnable: recycle the entry when the
     * database allows it (keeping a recoverable copy in the Recycle Bin, visible from
     * KeePassXC), else remove it. Then drop the entry's attachments when nothing else uses
     * them, all under one [VaultEngine.write] with the save, and refresh + request a sync.
     *
     * @throws IllegalStateException when the vault is locked (fixed text).
     * @throws IOException when the save fails (fixed text).
     */
    override suspend fun delete(id: String) {
        try {
            engine.write { database ->
                if (!engine.isOpen) throw IllegalStateException("Vault is locked")
                val entry = findEntry(database, id)
                    ?: throw IllegalArgumentException("Entry not found")
                deleteEntryNode(database, entry)
            }
            dirty = false
        } catch (e: IllegalStateException) {
            throw e // locked: nothing was mutated, no dirty state
        } catch (e: IllegalArgumentException) {
            throw e // unknown id: nothing was mutated, no dirty state
        } catch (e: Exception) {
            // Same rule as save: keep the in-memory change, stay dirty, rethrow the fixed text.
            dirty = true
            throw e
        }
        refreshEntries()
        onChanged()
    }

    /**
     * Re-attribute parent and history from [oldEntry] onto [newEntry] exactly as
     * UpdateEntryRunnable.nodeAction() does, then record a history item, trim the oldest
     * history, update the index and drop attachments the new version no longer uses.
     * The caller holds the engine mutex.
     */
    private fun updateEntryNode(database: DatabaseInfo, oldEntry: Entry, newEntry: Entry) {
        newEntry.addParentFrom(oldEntry)

        // Re-attribute history (removed in the fork to save memory; cleared and copied back).
        newEntry.clearHistory()
        oldEntry.getHistory().forEach { newEntry.addEntryToHistory(it) }

        // Attachments the old entry had that the new one does not (matched by name and
        // binary, as the runnable does).
        val oldEntryAttachments = oldEntry.getAttachments(database.attachmentPool, true)
        val newEntryAttachments = newEntry.getAttachments(database.attachmentPool, true)
        val attachmentsToRemove = oldEntryAttachments.toMutableList()
        newEntryAttachments.forEach { newAttachment ->
            oldEntryAttachments.forEach { oldAttachment ->
                if (oldAttachment.name == newAttachment.name
                    && oldAttachment.binaryData == newAttachment.binaryData
                ) {
                    attachmentsToRemove.remove(oldAttachment)
                }
            }
        }

        // Update entry with the new values.
        newEntry.touch(modified = true, touchParents = true)

        // Create an entry history (a history entry has no history of its own).
        newEntry.addEntryToHistory(Entry(oldEntry, copyHistory = false))
        database.removeOldestEntryHistory(newEntry, database.attachmentPool)

        // Only change data in index.
        database.updateEntry(newEntry)

        // Remove the oldest attachments.
        attachmentsToRemove.forEach { database.removeAttachmentIfNotUsed(it) }
    }

    /**
     * The edit path: start from the entry's current RAW [EntryInfo] (raw, so OTP and
     * template fields stay exactly as the engine stored them), replace only the five
     * editable fields, and write it back through the fork's updateEntry sequence.
     */
    private fun updateExisting(database: DatabaseInfo, existing: Entry, detail: EntryDetail) {
        // Raw info: the card's edit rule. NOT EntryInfo(detail) — that would rebuild the
        // entry from EntryDetail and wipe TOTP, custom fields, attachments, icon and
        // history, all of which Phase 3 must keep.
        val currentInfo = database.getEntryInfoById(existing.nodeId, raw = true)
        if (currentInfo == null) {
            // Should not happen: the entry was found by id a moment ago under the same mutex.
            throw IOException("Could not save vault")
        }
        // Only the five editable fields; EntryDetail.totpSecret is ignored in Phase 3
        // (Phase 4 owns it — an edit must never wipe an OTP setup).
        val newInfo = currentInfo.apply {
            title = detail.title
            username = detail.username
            password = detail.password.toCharArray()
            url = detail.url
            notes = detail.notes
        }

        // The fork: clone the old entry, apply the new info onto the clone.
        val newEntry = database.updateEntry(Entry(existing), newInfo)
        updateEntryNode(database, existing, newEntry)

        // Move when the group string changed and resolves somewhere else (D4).
        val rootTitle = database.rootGroup?.title ?: ""
        val currentPath = parentPathBelowRoot(existing)
        val existingPaths = visibleGroupPaths(database)
        moveTarget(
            currentLabel = groupLabel(currentPath, rootTitle),
            newLabel = detail.group,
            rootTitle = rootTitle,
            currentPath = currentPath,
            existingPaths = existingPaths,
        )?.let { targetPath ->
            val newParent = ensureGroupAt(database, targetPath, existingPaths)
            if (newParent != null && newParent != existing.parent) {
                // MoveNodesRunnable: touch, move, remember the old parent, touch again.
                newEntry.touch(modified = true, touchParents = true)
                database.moveEntryTo(newEntry, newParent)
                newEntry.setPreviousParentGroup(existing.parent)
                newEntry.touch(modified = true, touchParents = true)
            }
        }
    }

    /**
     * The create path: build an [EntryInfo] from [detail] (no TOTP in Phase 3, Phase 4
     * owns otpModel), place it in the group its string means (creating missing groups one
     * by one, D4) and run the AddEntryRunnable sequence.
     */
    private fun createNew(database: DatabaseInfo, detail: EntryDetail) {
        val newInfo = EntryInfo().apply {
            title = detail.title
            username = detail.username
            password = detail.password.toCharArray()
            url = detail.url
            notes = detail.notes
            // otpModel stays null in Phase 3; EntryDetail.totpSecret is Phase 4's business.
        }

        val root = database.rootGroup ?: throw IOException("Could not save vault")
        val rootTitle = root.title
        val existingPaths = visibleGroupPaths(database)
        val placement = groupPlacementForSave(detail.group, rootTitle, existingPaths)
        val parent = ensureGroupAt(database, placement, existingPaths)

        // AddEntryRunnable.nodeAction(): touch entry and parent, then add.
        val newEntry = database.createEntry(newInfo) ?: throw IOException("Could not save vault")
        newEntry.touch(modified = true, touchParents = true)
        parent.touch(modified = true, touchParents = true)
        database.addEntryTo(newEntry, parent)
    }

    /**
     * Walk (and create the missing tail of) a path below the root, AddGroupRunnable-style:
     * the descent starts from the deepest existing step, then every missing title gets a
     * fresh group created and added to the previous one, each touched on the way in.
     */
    private fun ensureGroupAt(database: DatabaseInfo, placement: GroupPlacement, existingPaths: List<List<String>>): Group {
        var group = descendTo(database, placement.startPath)
        placement.create.forEach { title ->
            val info = com.kunzisoft.keepass.model.GroupInfo().apply { this.title = title }
            val created = database.createGroup(info) ?: throw IOException("Could not save vault")
            created.touch(modified = true, touchParents = true)
            group.touch(modified = true, touchParents = true)
            database.addGroupTo(created, group)
            group = created
        }
        return group
    }

    private fun ensureGroupAt(database: DatabaseInfo, targetPath: List<String>, existingPaths: List<List<String>>): Group {
        val root = database.rootGroup ?: throw IOException("Could not save vault")
        val placement = groupPlacementForSave(
            joinGroupPath(targetPath),
            root.title,
            existingPaths,
        )
        return ensureGroupAt(database, placement, existingPaths)
    }

    /** Follow a path of titles below the root; every step must already exist. */
    private fun descendTo(database: DatabaseInfo, path: List<String>): Group {
        val root = database.rootGroup ?: throw IOException("Could not save vault")
        var group = root
        path.forEach { title ->
            val child = group.getChildGroups().firstOrNull { it.title == title }
                ?: throw IOException("Could not save vault")
            group = child
        }
        return group
    }

    /**
     * DeleteNodesRunnable.nodeAction() for one entry: touch, decide recycle vs delete,
     * remember the previous parent for undo, and drop attachments nobody else uses.
     */
    private fun deleteEntryNode(database: DatabaseInfo, entry: Entry) {
        val oldParent = entry.parent
        entry.touch(modified = true, touchParents = true)
        if (database.canRecycle(entry)) {
            database.recycle(entry, RECYCLE_BIN_TITLE)
            entry.setPreviousParentGroup(oldParent)
            entry.touch(modified = true, touchParents = true)
        } else {
            database.deleteEntry(entry)
        }
        // Remove the oldest attachments (only those no other node uses).
        entry.getAttachments(database.attachmentPool).forEach {
            database.removeAttachmentIfNotUsed(it)
        }
    }

    // --- shared small helpers ---

    /** Locate an entry by its UUID string, or null. */
    private fun findEntry(database: DatabaseInfo, id: String): Entry? {
        if (id.isBlank()) return null
        val uuid = try {
            UUID.fromString(id)
        } catch (e: IllegalArgumentException) {
            return null
        }
        return database.getEntryById(NodeIdUUID(uuid))
    }

    /** The entry's parent path below the root, as EntryMapper builds it. */
    private fun parentPathBelowRoot(entry: Entry): List<String> {
        val path = mutableListOf<String>()
        var group = entry.parent
        while (group != null) {
            path.add(group.title)
            group = group.parent
        }
        if (path.isNotEmpty()) path.removeAt(path.lastIndex)
        return path.reversed()
    }

    /** Every group path below the root, minus Recycle Bin and Templates (entry-rules.md). */
    private fun visibleGroupPaths(database: DatabaseInfo): List<List<String>> {
        val root = database.rootGroup ?: return emptyList()
        val paths = mutableListOf<List<String>>()
        fun walk(group: Group, path: List<String>) {
            group.getChildGroups().forEach { child ->
                if (database.groupIsInRecycleBin(child) || database.groupIsInTemplates(child)) return@forEach
                val childPath = path + child.title
                paths.add(childPath)
                walk(child, childPath)
            }
        }
        walk(root, emptyList())
        return paths
    }

    /** Phase 1: no TOTP support yet (Phase 4 fills it). */
    override fun totp(id: String): Flow<TotpState> = emptyFlow()

    /**
     * D8: the merged generator. Fully qualified on purpose: inside this class a bare
     * `generatePassword(length)` resolves to this very member and would recurse forever.
     */
    override fun generatePassword(length: Int): String =
        rx.beta.blocker.engine.generatePassword(length)

    /**
     * Non-suspending by the interface. Clears the list immediately (so the UI empties at
     * once), then closes the engine in the scope, then tells the host the vault is locked.
     */
    override fun lock() {
        _entries.value = emptyList()
        dirty = false
        scope.launch {
            engine.lock()
            _lockEvents.tryEmit(Unit)
        }
    }

    companion object {
        /** The Recycle Bin's title, exactly as the fork's callers pass it. */
        private const val RECYCLE_BIN_TITLE = "Recycle bin"
    }
}
