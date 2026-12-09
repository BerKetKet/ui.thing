package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.element.Entry
import com.kunzisoft.keepass.model.DatabaseInfo
import com.kunzisoft.keepass.model.EntryInfo
import com.kunzisoft.keepass.otp.OtpEntryFields.parseOTPUri
import rx.beta.blocker.importer.AegisAccount
import rx.beta.blocker.importer.AegisImportAction
import rx.beta.blocker.importer.AegisImportPlan
import rx.beta.blocker.importer.ExistingEntry
import rx.beta.blocker.importer.OtpAuth
import java.io.IOException

/**
 * Phase 4B (plan section 6, task 4): applies a planned Aegis import to the open vault.
 * Engine side on purpose — this file imports the vendored database module, so it could
 * not live in `vault.ui` (constraint 3) and could not be host-tested either.
 *
 * How it shares code with [KdbxVaultRepository] (the card asked for a decision): the
 * importer HOLDS a repository reference and reuses its members made `internal` for this
 * purpose ([KdbxVaultRepository.updateEntryNode], [KdbxVaultRepository.findEntry],
 * [KdbxVaultRepository.visibleGroupPaths], [KdbxVaultRepository.ensureGroupAt]). That
 * keeps the diff small (visibility keywords and two hook methods, zero moved code), keeps
 * one copy of the update/group mechanics, and keeps Phase 3/4A behavior byte-identical:
 * the members are unchanged, only callable from the same module now. The alternative
 * (copying the sequences here) would duplicate every engine call order this project
 * carefully copied from the fork's runnables.
 *
 * The mutex: [existingEntries] does ONE [VaultEngine.read]; [apply] does ONE
 * [VaultEngine.write] around every action, so the whole import mutates and persists under
 * a single lock acquisition (constraint 6) and no sync or read can interleave. The
 * post-apply refresh and the debounced sync go through the repository's
 * [KdbxVaultRepository.onImportApplied], the same mechanism as a manual save.
 *
 * No logging, no secrets in any message or count, and no titles/issuers in
 * [AegisApplyResult] (counts only, the card's rule).
 */
class AegisImporter(
    private val engine: VaultEngine,
    private val repository: KdbxVaultRepository,
) {

    /**
     * Every visible entry as the planner needs it, or null when the vault is locked.
     * One [VaultEngine.read]. Recycle Bin and Templates entries are excluded (H1 is
     * honored by building each [ExistingEntry] through [ExistingEntry.fromFieldNames]
     * with the entry's RAW custom field names — never by looking at the `otp` field alone).
     */
    suspend fun existingEntries(): List<ExistingEntry>? = engine.read { database ->
        val root = database.rootGroup ?: return@read emptyList()
        val out = mutableListOf<ExistingEntry>()
        walkVisible(database, root) { entry ->
            // raw = true (the Phase 3 edit rule): the custom fields exactly as stored, so
            // a legacy TimeOtp-*/HmacOtp-* secret counts as "has OTP" as truly as an `otp` URI.
            val info = database.getEntryInfoById(entry.nodeId, raw = true) ?: return@walkVisible
            out.add(
                ExistingEntry.fromFieldNames(
                    id = entry.nodeId.id.toString(),
                    title = entry.title,
                    fieldNames = info.customFields.map { it.name },
                ),
            )
        }
        out
    }

    /**
     * Apply every action of [plan] in ONE [VaultEngine.write] (one mutation batch, one
     * save, one sync request afterwards). Per action:
     *
     * - [AegisImportAction.AddOtp]: the entry's current RAW [EntryInfo] with only the OTP
     *   set (nothing stripped — the planner only attaches to entries that had no OTP in
     *   any form, and the raw custom fields ride along untouched), then the repository's
     *   exact update sequence. A null `toOtpAuthUri` or an engine parser rejection counts
     *   as failed and is skipped; the rest still apply.
     * - [AegisImportAction.CreateEntry]: a new entry in the `2FA` group (created when
     *   missing, D11/`AEGIS_IMPORT_GROUP`), empty username and password, OTP set the same
     *   way, through the repository's AddEntryRunnable sequence.
     * - [AegisImportAction.SkippedHasOtp], [AegisImportAction.Ambiguous]: nothing.
     *
     * On a save failure the Phase 3 rule applies: the in-memory changes are KEPT, the
     * repository is marked dirty, and the fixed `IOException("Could not save vault")`
     * escapes. On success the list refreshes and one debounced sync is requested.
     *
     * @throws IllegalStateException when the vault is locked (fixed text, nothing changed).
     * @throws IOException when the save fails (fixed text; changes kept in memory, dirty set).
     */
    suspend fun apply(plan: AegisImportPlan): AegisApplyResult {
        var matched = 0
        var created = 0
        var skipped = 0
        var ambiguous = 0
        var failed = 0
        try {
            engine.write { database ->
                if (!engine.isOpen) throw IllegalStateException("Vault is locked")
                for (action in plan.actions) {
                    when (action) {
                        is AegisImportAction.AddOtp -> {
                            if (addOtp(database, action.entryId, action.account)) matched++ else failed++
                        }
                        is AegisImportAction.CreateEntry -> {
                            if (createEntry(database, action.title, action.group, action.account)) {
                                created++
                            } else {
                                failed++
                            }
                        }
                        is AegisImportAction.SkippedHasOtp -> skipped++
                        is AegisImportAction.Ambiguous -> ambiguous++
                    }
                }
            }
            repository.onImportApplied()
        } catch (e: IllegalStateException) {
            throw e // locked: nothing was mutated, no dirty state
        } catch (e: Exception) {
            // Phase 3 rule (plan section 5 task 1): the in-memory model already holds
            // whatever actions completed before the failure. Keep them, mark dirty, and
            // let the fixed IOException("Could not save vault") escape.
            repository.markImportDirty()
            throw e
        }
        return AegisApplyResult(
            matched = matched,
            created = created,
            skipped = skipped,
            ambiguous = ambiguous,
            failed = failed,
        )
    }

    // --- internals: the two engine sequences ---

    /**
     * Build the OTP model for [account] through the pure URI builder and the engine's own
     * parser (exactly Phase 4A's `applyTotpVerdict` OtpAuthUri path), or null when either
     * refuses (null URI, unparsable, no usable secret). Never logs; the URI holds the
     * secret and dies with this call.
     */
    private fun otpModelFor(account: AegisAccount): com.kunzisoft.keepass.model.OtpModel? {
        val uri = OtpAuth.toOtpAuthUri(account) ?: return null
        val element = parseOTPUri(uri) ?: return null
        if (element.otpModel.secret == null) return null
        return element.otpModel
    }

    /**
     * AddOtp's engine sequence (Phase 4A's applyTotpVerdict OtpAuthUri case, minus the
     * stripping, plus the repository's update mechanics): start from the entry's current
     * RAW [EntryInfo], set ONLY `otpModel`, then the fork's updateEntry sequence through
     * the repository's [KdbxVaultRepository.updateEntryNode]. Returns false (failed) when
     * the entry cannot be found or the OTP cannot be built; the rest of the plan still runs.
     */
    private fun addOtp(database: DatabaseInfo, entryId: String, account: AegisAccount): Boolean {
        val existing = repository.findEntry(database, entryId) ?: return false
        val model = otpModelFor(account) ?: return false
        val currentInfo = database.getEntryInfoById(existing.nodeId, raw = true) ?: return false
        // Only the OTP is set: title, username, password, url, notes, custom fields,
        // attachments, icon, tags, expiry and history all stay exactly as stored. The
        // planner guarantees this entry had no OTP in any form, so nothing is stripped.
        val newInfo = currentInfo.apply { otpModel = model }
        val newEntry = database.updateEntry(Entry(existing), newInfo)
        repository.updateEntryNode(database, existing, newEntry)
        return true
    }

    /**
     * CreateEntry's engine sequence (the repository's createNew, adapted): a fresh
     * [EntryInfo] with title, empty username, empty password and the OTP model, placed in
     * the group the action names (the `2FA` group, created when missing through the Phase 3
     * [groupPlacementForSave] + [KdbxVaultRepository.ensureGroupAt]), then the
     * AddEntryRunnable sequence: touch entry, touch parent, add.
     */
    private fun createEntry(
        database: DatabaseInfo,
        title: String,
        group: String,
        account: AegisAccount,
    ): Boolean {
        val model = otpModelFor(account) ?: return false
        val root = database.rootGroup ?: return false
        val newInfo = EntryInfo().apply {
            this.title = title
            username = ""
            password = charArrayOf()
            otpModel = model
        }
        val existingPaths = repository.visibleGroupPaths(database)
        val placement = groupPlacementForSave(group, root.title, existingPaths)
        val parent = repository.ensureGroupAt(database, placement, existingPaths)
        // AddEntryRunnable.nodeAction(): touch entry and parent, then add.
        val newEntry = database.createEntry(newInfo) ?: return false
        newEntry.touch(modified = true, touchParents = true)
        parent.touch(modified = true, touchParents = true)
        database.addEntryTo(newEntry, parent)
        return true
    }

    /** Depth-first walk of visible entries (Recycle Bin and Templates skipped). */
    private fun walkVisible(
        database: DatabaseInfo,
        group: com.kunzisoft.keepass.database.element.Group,
        visit: (Entry) -> Unit,
    ) {
        // Not inline: Kotlin forbids recursive inline functions.
        group.getChildEntries().forEach { entry -> visit(entry) }
        group.getChildGroups().forEach { child ->
            if (database.groupIsInRecycleBin(child) || database.groupIsInTemplates(child)) return@forEach
            walkVisible(database, child, visit)
        }
    }
}
