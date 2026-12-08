package rx.beta.blocker.engine

import com.kunzisoft.keepass.database.element.Entry
import com.kunzisoft.keepass.database.element.Group
import com.kunzisoft.keepass.database.element.node.NodeIdUUID
import com.kunzisoft.keepass.model.DatabaseInfo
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
        val entryInfo = database.getEntryInfoById(NodeIdUUID(UUID.fromString(id)), raw = false)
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
            totpSecret = "", // Phase 4 fills this from otpModel.
            group = groupLabel(pathBelowRootOf(database, entry), root.title),
        )
()    }

    // --- internals: the group tree walk ---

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
        // This group may itself be the Recycle Bin or Templates, but callers only descend
        // into already-filtered children; entries directly here are visited.
        group.getChildEntries().forEach { entry -> visit(entry, pathBelowRoot) }
        group.getChildGroups().forEach { child ->
            if (database.groupIsInRecycleBin(child) || database.groupIsInTemplates(child)) return@forEach
            walkVisible(child, pathBelowRoot + child.title, database, visit)
        }
    }

    /** Path of group titles below the root for the entry's parent group. */
    private fun pathBelowRootOf(database: DatabaseInfo, entry: Entry): List<String> {
        val root = database.rootGroup ?: return emptyList()
        val path = mutableListOf<String>()
        var group = entry.parent
        while (group != null) {
            path.add(group.title)
            group = group.parent
        }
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
