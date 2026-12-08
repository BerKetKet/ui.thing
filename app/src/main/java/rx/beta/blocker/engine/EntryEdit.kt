package rx.beta.blocker.engine

/*
 * Pure helpers for Phase 3's save (plan section 5, task 1). No engine, Android or I/O
 * imports, so everything here runs in host JUnit tests (the same bar as EntryRules.kt).
 *
 * The group walker implements D4 from the save side: the group string the user typed (or
 * picked) is resolved into a path of group titles below the root, split into the part
 * that already exists and the missing tail the repository must create group by group.
 */

/**
 * Where a save should put an entry. [startPath] is the deepest existing step of the
 * resolved path (the group to start descending from; empty means the root); [create]
 * are the titles still to create, outermost first, each a child of the previous one.
 */
data class GroupPlacement(
    val startPath: List<String>,
    val create: List<String>,
) {
    val isRoot: Boolean get() = startPath.isEmpty() && create.isEmpty()
}

/**
 * Resolve the group a save targets: the deepest existing path the label names, plus the
 * missing tail that has to be created group by group (D4; plan section 5 task 1).
 *
 * Resolution itself is the already-merged [resolveGroupPath] in EntryRules.kt:
 * - a blank label, or one equal to the root's title, means the root itself;
 * - an existing group whose label matches exactly wins, so a real group named "A / B"
 *   is never split into "A" then "B";
 * - only a label that matches no existing group is split on the D4 separator.
 *
 * @param label the group string shown/typed in the UI (EntryDetail.group)
 * @param rootTitle the root group's own title
 * @param existingPaths every group path below the root, as EntryMapper builds them.
 *   The caller must exclude the Recycle Bin and Templates trees (entry-rules.md: a typed
 *   label naming one of those would otherwise be split and created fresh).
 */
fun groupPlacementForSave(
    label: String,
    rootTitle: String,
    existingPaths: List<List<String>>,
): GroupPlacement {
    val resolved = resolveGroupPath(label, rootTitle, existingPaths)
    if (resolved.isEmpty()) return GroupPlacement(emptyList(), emptyList())

    // Longest existing path that is a prefix of the resolved one (an equal path counts):
    // the descent starts there and only the missing tail is created.
    val prefix = existingPaths
        .filter { it.size <= resolved.size }
        .filter { it == resolved.take(it.size) }
        .maxByOrNull { it.size }
        ?: emptyList()
    return GroupPlacement(startPath = prefix, create = resolved.drop(prefix.size))
}

/**
 * The path an existing entry should be moved to, or null when it should stay put.
 *
 * Comparing raw strings is not enough in the two ambiguous cases entry-rules.md documents
 * (a group literally titled "A / B" versus nested A / B), and entry-rules.md also says
 * never to resolve an UNCHANGED string (it can move an entry that should stay). So:
 * - the same trimmed string always means "no move", whatever it would resolve to;
 * - a changed string resolves through [resolveGroupPath] and moves only when the result
 *   differs from the entry's real current path.
 *
 * @param currentLabel the group string the entry was shown with (its current label, as
 *   EntryMapper.detail built it)
 * @param newLabel the group string the user submitted
 * @param rootTitle the root group's title
 * @param currentPath the entry's real parent path below the root (read from the database,
 *   not from the label), so a label that merely looks different means "no move"
 * @param existingPaths as in [groupPlacementForSave]
 * @return the target path below the root (empty list = the root), or null for "no move"
 */
fun moveTarget(
    currentLabel: String,
    newLabel: String,
    rootTitle: String,
    currentPath: List<String>,
    existingPaths: List<List<String>>,
): List<String>? {
    if (newLabel.trim() == currentLabel.trim()) return null
    val resolved = resolveGroupPath(newLabel, rootTitle, existingPaths)
    if (resolved == currentPath) return null
    return resolved
}
