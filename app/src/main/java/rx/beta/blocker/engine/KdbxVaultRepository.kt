package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.element.Entry
import com.kunzisoft.keepass.database.element.Group
import com.kunzisoft.keepass.database.element.node.NodeIdUUID
import com.kunzisoft.keepass.model.DatabaseInfo
import com.kunzisoft.keepass.model.EntryInfo
import com.kunzisoft.keepass.otp.OtpElement
import com.kunzisoft.keepass.otp.OtpEntryFields.isOTP
import com.kunzisoft.keepass.otp.OtpEntryFields.parseOTPUri
import com.kunzisoft.keepass.otp.OtpTokenType
import com.kunzisoft.keepass.otp.OtpType
import com.kunzisoft.keepass.otp.TokenCalculator
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import vault.ui.EntryDetail
import vault.ui.EntrySummary
import vault.ui.IncomingItem
import vault.ui.InvalidInputException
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

    /**
     * Phase 4B: the Aegis importer's post-apply hook, the same mechanism as [save]'s
     * success path — clear [dirty] (the import's single [VaultEngine.write] persisted),
     * rebuild the list and request one debounced sync through [onChanged]. The importer
     * takes the engine mutex exactly once, in its own `engine.write`; this runs after
     * that returns, so no second lock is ever taken (constraint 6).
     */
    internal suspend fun onImportApplied() {
        dirty = false
        refreshEntries()
        onChanged()
    }

    /**
     * Phase 4B: the importer's failure hook, the same rule as [save]'s catch-all: the
     * in-memory model already holds the applied changes, so they are KEPT and [dirty] is
     * set; the next successful save writes everything. Never roll back by reloading.
     */
    internal fun markImportDirty() {
        dirty = true
    }

    override fun entry(id: String): Flow<EntryDetail?> = flow {
        emit(engine.read { EntryMapper.detail(it, id) })
    }

    /**
     * Phase 3 (plan section 5, task 1). Create a new entry or edit an existing one.
     *
     * - Existing entry (id non-blank and found): starts from the entry's CURRENT raw
     *   [EntryInfo] and replaces ONLY title, username, password, url, notes (the card's
     *   edit rule) plus the TOTP field (Phase 4 task 2, below), so custom fields,
     *   attachments, icon, tags, expiry, custom data and history survive.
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
        } catch (e: InvalidInputException) {
            // Phase 4: rejected input (an impossible TOTP secret, an unparsable URI).
            // Classification runs before anything is mutated, so the entry is untouched:
            // no dirty state, and the reason (a fixed sentence) is shown by the UI.
            throw e
        } catch (e: Exception) {
            // Plan section 5 task 1: the in-memory model already holds the change. Keep it,
            // mark dirty so the next successful save writes everything, and let the fixed
            // IOException("Could not save vault") from saveLocked escape (never reload).
            dirty = true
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
     *
     * `internal` since Phase 4B: the Aegis importer's AddOtp path reuses this exact
     * sequence so an imported OTP goes through the same update mechanics as an edit.
     */
    internal fun updateEntryNode(database: DatabaseInfo, oldEntry: Entry, newEntry: Entry) {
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
     * template fields stay exactly as the engine stored them), replace only the editable
     * fields, and write it back through the fork's updateEntry sequence.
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
        // Phase 4: classify the TOTP field BEFORE anything is mutated, so an Invalid
        // verdict fails the save with nothing changed. currentBase32 is what the read
        // side shows: the base32 of a TOTP model, or null when the entry has no
        // displayable TOTP (no OTP, HOTP, or an unparseable arrangement).
        val currentBase32Chars = currentInfo.otpModel
            ?.takeIf { it.type == OtpType.TOTP }
            ?.let { OtpElement(it).getBase32Secret() }
        val currentBase32 = currentBase32Chars?.let { String(it) }?.takeIf { it.isNotEmpty() }
        currentBase32Chars?.fill('\u0000') // wipe the temporary copy (constraint 5)
        val totpVerdict = TotpEdit.classifyOrThrow(detail.totpSecret, currentBase32)

        // Only the six editable fields (Phase 3's five plus totpSecret, Phase 4 task 2).
        val newInfo = currentInfo.apply {
            title = detail.title
            username = detail.username
            password = detail.password.toCharArray()
            url = detail.url
            notes = detail.notes
        }
        applyTotpVerdict(newInfo, totpVerdict)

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
     * Phase 4 task 2, applied to the [EntryInfo] that is about to be saved. The verdict
     * was classified BEFORE any mutation, so by the time this runs it is one of the four
     * actionable ones.
     *
     * - [TotpInput.KeepExisting]: the model is nulled so `saveEntryInfo` does not rebuild
     *   the `otp` field from it; the raw OTP fields riding in `customFields` (raw = true)
     *   then pass through to the file byte-identical. Digits, period, algorithm, issuer
     *   and any legacy `TimeOtp-*` / `HmacOtp-*` fields are untouched.
     * - [TotpInput.Clear]: the model is nulled AND every raw OTP field is stripped from
     *   `customFields` (`Field.isOTP()` covers `otp`, `TOTP Seed`, `TOTP Settings` and
     *   all the `TimeOtp-*` / `HmacOtp-*` variants), so nothing OTP-related survives.
     * - [TotpInput.OtpAuthUri] / [TotpInput.Base32]: the old raw OTP fields are stripped
     *   (a stale legacy secret must not linger next to the new one) and the new model is
     *   set; `saveEntryInfo` then writes it as a fresh `otp` field via `setOtp`.
     *
     * Nothing here logs or copies the secret (constraint 1, 5).
     */
    private fun applyTotpVerdict(info: EntryInfo, verdict: TotpInput) {
        when (verdict) {
            TotpInput.KeepExisting -> info.otpModel = null
            TotpInput.Clear -> {
                info.otpModel = null
                info.customFields.removeAll { it.isOTP() }
            }
            is TotpInput.OtpAuthUri -> {
                val element = parseOTPUri(verdict.uri)
                if (element == null || element.otpModel.secret == null) {
                    // The engine's own parser rejected it (or the secret is unusable).
                    // Fixed sentence; the typed URI is never quoted or logged.
                    throw InvalidInputException(UNREADABLE_OTP_LINK)
                }
                info.customFields.removeAll { it.isOTP() }
                info.otpModel = element.otpModel
            }
            is TotpInput.Base32 -> {
                val element = try {
                    OtpElement().apply {
                        setBase32Secret(verdict.secret.toCharArray())
                        type = OtpType.TOTP // plan defaults: SHA1, 6 digits, 30 s
                    }
                } catch (e: IllegalArgumentException) {
                    // classifyTotpInput already validated the shape; this is the
                    // engine disagreeing. Fixed sentence, never the input.
                    throw InvalidInputException(UNUSABLE_SECRET)
                }
                info.customFields.removeAll { it.isOTP() }
                info.otpModel = element.otpModel
            }
            is TotpInput.Invalid ->
                // Unreachable through classifyOrThrow; kept total for safety.
                throw InvalidInputException(verdict.reason)
        }
    }

    /**
     * The create path: build an [EntryInfo] from [detail] (no TOTP in Phase 3, Phase 4
     * owns otpModel), place it in the group its string means (creating missing groups one
     * by one, D4) and run the AddEntryRunnable sequence.
     */
    private fun createNew(database: DatabaseInfo, detail: EntryDetail) {
        // Phase 4: a brand-new entry has no existing OTP, so blank means Clear and any
        // other input is validated the same way, before anything is created.
        val totpVerdict = TotpEdit.classifyOrThrow(detail.totpSecret, currentBase32 = null)
        val newInfo = EntryInfo().apply {
            title = detail.title
            username = detail.username
            password = detail.password.toCharArray()
            url = detail.url
            notes = detail.notes
        }
        applyTotpVerdict(newInfo, totpVerdict)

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
     *
     * `internal` since Phase 4B: the Aegis importer's CreateEntry path reuses it to put
     * new imported entries in the `2FA` group (creating it when missing), the same group
     * mechanics as a manual save.
     */
    internal fun ensureGroupAt(database: DatabaseInfo, placement: GroupPlacement, existingPaths: List<List<String>>): Group {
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

    /** Locate an entry by its UUID string, or null. `internal` since Phase 4B (importer reuse). */
    internal fun findEntry(database: DatabaseInfo, id: String): Entry? {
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

    /** Every group path below the root, minus Recycle Bin and Templates (entry-rules.md). `internal` since Phase 4B. */
    internal fun visibleGroupPaths(database: DatabaseInfo): List<List<String>> {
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

    /**
     * Phase 4 (plan section 6, task 1). Live TOTP for the entry panel.
     *
     * The entry's [OtpElement] is read ONCE, inside one [VaultEngine.read], when the flow
     * starts collecting — so the ticking loop below never touches the engine again and
     * never blocks on a save or sync. Entries without OTP, and HOTP entries, emit
     * nothing.
     *
     * Each tick reads the clock once and derives both the code and the seconds remaining
     * from that single read, so the code rolls over exactly when the countdown hits the
     * boundary (no drift between two separately-computed values). Steam tokens are shown
     * through the same path, because OtpElement.token handles them; no extra UI.
     *
     * Never touches the secret after the initial read: the element holds the decoded
     * bytes, the token CharArrays are wiped after each use (constraint 5), and nothing
     * is logged.
     */
    override fun totp(id: String): Flow<TotpState> = flow {
        // Read the element once, under the engine mutex; null means "no code to show".
        val element: OtpElement? = engine.read { database ->
            findEntry(database, id)?.let { entry -> entry.getOtpElement() }
        }
        if (element == null || element.type != OtpType.TOTP) return@flow
        // An otp URI whose secret did not parse leaves the element with no secret; there
        // is no honest code to show for it, so it emits nothing (rather than "000000").
        if (element.secret == null) return@flow

        while (true) {
            // ONE clock read per tick: both the code and the seconds remaining derive
            // from this value, so the code rolls over exactly when the countdown hits
            // the boundary (the card's rule). Steam has no fixed-time API in the
            // engine, so it alone uses element.token's own clock read (within
            // microseconds of `now`; a boundary race there lasts at most one tick).
            val now = System.currentTimeMillis() / 1000L
            val period = element.period
            val digits = element.digits
            val secondsRemaining = (period - (now % period)).toInt()

            val token: CharArray = when (element.tokenType) {
                OtpTokenType.STEAM -> element.token
                else -> TokenCalculator.formatTokenString(
                    // The engine's fixed-time vector API (the one the RFC 6238 test uses).
                    TokenCalculator.getTotpRfc6238Token(element.secret, period, now, digits, element.algorithm),
                    digits,
                )
            }
            val code = String(token)
            token.fill('\u0000') // wipe the temporary copy (constraint 5)
            emit(TotpState(code = code, secondsRemaining = secondsRemaining, periodSeconds = period))

            // Wait out the remainder of this second, so the next tick reads the clock
            // on the next whole second (and delay() is cancellable, so collect stops it).
            delay((1000L - (System.currentTimeMillis() % 1000L)).coerceAtLeast(1L))
        }
    }.flowOn(Dispatchers.Default) // ticking off the main thread (plan task 1)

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

        /** Phase 4 fixed sentences: safe to show, never contain the typed input. */
        private const val UNREADABLE_OTP_LINK =
            "That link could not be read. Check that it is a complete otpauth link."
        private const val UNUSABLE_SECRET =
            "That secret could not be used. Check it for typos."
    }
}
