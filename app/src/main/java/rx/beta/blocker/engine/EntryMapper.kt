package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.element.Entry
import com.kunzisoft.keepass.database.element.Group
import com.kunzisoft.keepass.database.element.node.NodeIdUUID
import com.kunzisoft.keepass.model.DatabaseInfo
import com.kunzisoft.keepass.otp.OtpElement
import com.kunzisoft.keepass.otp.OtpType
import vault.ui.EntrySummary
import vault.ui.EntryDetail
import java.util.UUID

/**
 * Read-side mapping from the engine's [Entry] tree to the UI's [EntrySummary] and
 * [EntryDetail] (Phase 1 task 4, D4). Plain functions; the caller holds the engine mutex
 * while the database is open, per the engine's single-lock rule.
 *
 * Group strings use the already-merged pure rules in [EntryRules.kt]: paths are joined
 * with " / ", root-level entries show the root group's title, Recycle Bin and Templates
 * are skipped, and sorting is case-insensitive by title, then id.
 */
object EntryMapper {

    /** All visible entries as [EntrySummary], sorted by [sortEntries]. Recycle Bin and Templates excluded. */
    fun summaries(database: DatabaseInfo): List<EntrySummary> {
        val root = database.rootGroup ?: return emptyList()
        val rootTitle = root.title
        val summaries = mutableListOf<EntrySummary>()
        walkVisible(root, emptyList(), database) { entry, pathBelowRoot ->
            summaries.add(
                EntrySummary(
                    id = entry.nodeId.id.toString(),
                    title = entry.title,
                    username = entry.username,
                    group = groupLabel(pathBelowRoot, rootTitle),
                )
            )
        }
        return sortEntries(summaries)
    }

    /** The entry with [id] as [EntryDetail], or null when unknown or the vault is closed. */
    fun detail(database: DatabaseInfo, id: String): EntryDetail? {
        val uuid = try { UUID.fromString(id) } catch (e: IllegalArgumentException) { return null }
        val entryInfo = database.getEntryInfoById(NodeIdUUID(uuid), raw = false)
            ?: return null
        val entry = findEntry(database, id) ?: return null
        val root = database.rootGroup ?: return null
        return EntryDetail(
            id = id,
            title = entryInfo.title,
            username = entryInfo.username,
            password = String(entryInfo.password),
            url = entryInfo.url,
            notes = entryInfo.notes,
            // Phase 4 task 2 (read side): the base32 secret of a TOTP model, so the edit
            // panel can display and change it. Empty for no OTP, HOTP, or anything not a
            // TOTP. getEntryInfoFrom populates otpModel in BOTH raw flavors (the
            // assignment runs before the raw branch), so raw = false (the flavor detail
            // already used) is kept: it changes nothing about summaries and keeps the
            // Phase 3 read behavior. See the report for the raw decision.
            totpSecret = entryInfo.otpModel
                ?.takeIf { it.type == OtpType.TOTP }
                ?.let { model ->
                    val chars = OtpElement(model).getBase32Secret()
                    val base32 = String(chars)
                    chars.fill('\u0000') // wipe the temporary copy (constraint 5)
                    base32
                }
                .orEmpty(),
            group = groupLabel(pathBelowRootOf(database, entry), root.title),
        )
    }

    /**
     * Phase 6C (the one helper this card allows in this file): the autofill URL index
     * row. The same visible walk as [summaries] (Recycle Bin and Templates skipped by
     * [walkVisible]), but the URL comes straight from the entry node — `entry.url` —
     * instead of through [detail], because `detail` decodes the FULL entry info for
     * every entry: the password, the notes, the OTP model. The autofill index needs
     * none of that, and skipping it is both faster (no per-entry decode on the fill
     * path) and safer (no password is ever materialized for matching).
     */
    internal fun urlRows(database: DatabaseInfo): List<UrlRow> {
        val root = database.rootGroup ?: return emptyList()
        val rows = mutableListOf<UrlRow>()
        walkVisible(root, emptyList(), database) { entry, _ ->
            rows.add(
                UrlRow(
                    id = entry.nodeId.id.toString(),
                    title = entry.title,
                    username = entry.username,
                    url = entry.url,
                ),
            )
        }
        return rows
    }

    /**
     * Phase 6E (the one helper this card allows in this file): the ids of visible
     * entries that carry an OTP definition, for the autofill two-factor path.
     *
     * Cheap and secret-free by construction:
     * - it walks the same visible entries as [summaries] and [urlRows] (Recycle Bin
     *   and Templates skipped by [walkVisible]);
     * - an entry counts when its raw OTP fields parse into an [OtpElement] of type
     *   TOTP with a NON-NULL secret — exactly the definition `repository.totp(id)`
     *   uses before it starts emitting, so the ids here are precisely the ids that
     *   flow can emit a code for. HOTP entries and entries whose otp URI did not
     *   parse are excluded, exactly like the ticking flow;
     * - no password is decoded: `getOtpElement()` reads the OTP fields
     *   (`otp`, `TOTP Seed`, the KeePass2 `TimeOtp-*` set, ...) straight off the raw
     *   entry and never touches the password or notes. The returned set is ids only,
     *   so nothing secret can leak through it;
     * - the parsed element is `clear()`ed per entry (constraint 5: the decoded
     *   secret bytes are wiped, not left on the heap).
     */
    fun otpIds(database: DatabaseInfo): Set<String> {
        val root = database.rootGroup ?: return emptySet()
        val ids = mutableSetOf<String>()
        walkVisible(root, emptyList(), database) { entry, _ ->
            val element = entry.getOtpElement()
            if (element != null &&
                element.type == OtpType.TOTP &&
                element.secret != null
            ) {
                ids.add(entry.nodeId.id.toString())
            }
            element?.clear()
        }
        return ids
    }

    /** The autofill index row: exactly the fields the fill path reads, no password. */
    data class UrlRow(val id: String, val title: String, val username: String, val url: String)


    /**
     * Depth-first walk of [group]'s child entries, then child groups, skipping any group in
     * the Recycle Bin or Templates ([DatabaseInfo] inherits both checks from Database).
     */
    private fun walkVisible(
        group: Group,
        pathBelowRoot: List<String>,
        database: DatabaseInfo,
        visit: (Entry, List<String>) -> Unit,
    ) {
        group.getChildEntries().forEach { entry -> visit(entry, pathBelowRoot) }
        group.getChildGroups().forEach { child ->
            if (database.groupIsInRecycleBin(child) || database.groupIsInTemplates(child)) return@forEach
            walkVisible(child, pathBelowRoot + child.title, database, visit)
        }
    }

    /** Path of group titles below the root for the entry's parent group. */
    private fun pathBelowRootOf(database: DatabaseInfo, entry: Entry): List<String> {
        val path = mutableListOf<String>()
        var group = entry.parent
        while (group != null) {
            path.add(group.title)
            group = group.parent
        }
        // The last title added is the root's own; D4 wants only what is below it.
        if (path.isNotEmpty()) {
            path.removeAt(path.lastIndex)
        }
        return path.reversed()
    }

    /** Locate an entry by UUID string, anywhere in the visible tree. */
    private fun findEntry(database: DatabaseInfo, id: String): Entry? {
        val root = database.rootGroup ?: return null
        var found: Entry? = null
        walkVisible(root, emptyList(), database) { entry, _ ->
            if (found == null && entry.nodeId.id.toString() == id) found = entry
        }
        return found
    }
}
