package rx.beta.blocker.sync

/**
 * What a sync run should do, decided from three file hashes and the lock state.
 * Pure data: no I/O, no Android, no engine types, so it is unit-testable on the host.
 */
sealed interface SyncPlan {
    /** No local file yet: restore it from Koofr. */
    data object DownloadFresh : SyncPlan

    /** Local and remote already match: just store that hash as the new base. */
    data class RememberHash(val hash: String) : SyncPlan

    /** Koofr has no vault and we never synced: upload ours. */
    data object CreateRemote : SyncPlan

    /** Koofr lost a vault we had synced before. Report an error, never upload over it. */
    data object MissingRemote : SyncPlan

    /** Everything already agrees: do nothing. */
    data object NothingToDo : SyncPlan

    /** Only we changed: upload, guarded by the base hash (overwriteIfHash). */
    data class Upload(val expected: String) : SyncPlan

    /** Only Koofr changed and we hold no edits: replace the local file. */
    data object ReplaceLocalFromRemote : SyncPlan

    /** Both changed but the vault is locked, so no key for a merge: do it after unlock. */
    data object DeferMergeUntilUnlock : SyncPlan

    /** Both changed and the vault is unlocked: merge, save, upload guarded by the remote hash. */
    data class MergeThenUpload(val expected: String) : SyncPlan
}

object SyncPlanner {

    /**
     * @param mine     hash of the local file, or null if there is none
     * @param base     hash recorded at the last successful sync, or null if never synced
     * @param remote   hash of the file on Koofr, or null if it is missing
     * @param unlocked whether the vault is open in memory (a merge needs its key, see D5)
     *
     * Hashes are compared as exact strings: callers must pass them in one normal form
     * (lowercase hex MD5), otherwise equal files look different and trigger a needless merge.
     *
     * Rows are tried top to bottom, first match wins (EXECUTION-PLAN.md section 4, task 3).
     */
    fun plan(mine: String?, base: String?, remote: String?, unlocked: Boolean): SyncPlan = when {
        mine == null -> SyncPlan.DownloadFresh
        remote == mine ->
            // Same file on both sides. If the base already says so too, there is nothing to write.
            if (base == mine) SyncPlan.NothingToDo else SyncPlan.RememberHash(mine)
        remote == null && base == null -> SyncPlan.CreateRemote
        remote == null -> SyncPlan.MissingRemote
        // From here on: mine and remote are both present and different.
        remote == base -> SyncPlan.Upload(expected = remote)
        !unlocked && mine == base -> SyncPlan.ReplaceLocalFromRemote
        !unlocked -> SyncPlan.DeferMergeUntilUnlock
        else -> SyncPlan.MergeThenUpload(expected = remote)
    }
}
