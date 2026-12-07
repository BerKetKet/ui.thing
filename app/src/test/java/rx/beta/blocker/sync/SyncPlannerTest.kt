package rx.beta.blocker.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPlannerTest {

    private fun plan(mine: String?, base: String?, remote: String?, unlocked: Boolean) =
        SyncPlanner.plan(mine = mine, base = base, remote = remote, unlocked = unlocked)

    // Row 1: no local file

    @Test fun noLocalFile_downloadsFresh_whateverElseIsTrue() {
        for (base in listOf(null, "a")) for (remote in listOf(null, "a", "b")) for (unlocked in listOf(false, true)) {
            assertEquals(SyncPlan.DownloadFresh, plan(null, base, remote, unlocked))
        }
    }

    // Row 2: remote == mine

    @Test fun sameOnBothSides_baseStale_remembersHash() {
        assertEquals(SyncPlan.RememberHash("m"), plan("m", "old", "m", unlocked = false))
        assertEquals(SyncPlan.RememberHash("m"), plan("m", "old", "m", unlocked = true))
    }

    @Test fun sameOnBothSides_noBaseYet_remembersHash() {
        assertEquals(SyncPlan.RememberHash("m"), plan("m", null, "m", unlocked = false))
    }

    // Row 3 and 4: remote missing

    @Test fun remoteMissing_neverSynced_createsRemote() {
        assertEquals(SyncPlan.CreateRemote, plan("m", null, null, unlocked = false))
        assertEquals(SyncPlan.CreateRemote, plan("m", null, null, unlocked = true))
    }

    @Test fun remoteMissing_hadSynced_reportsMissing_neverUploads() {
        assertEquals(SyncPlan.MissingRemote, plan("m", "b", null, unlocked = false))
        assertEquals(SyncPlan.MissingRemote, plan("m", "b", null, unlocked = true))
        assertEquals(SyncPlan.MissingRemote, plan("b", "b", null, unlocked = true))
    }

    // Row 5: everything agrees (mine == base == remote)

    @Test fun allThreeEqual_nothingToDo() {
        assertEquals(SyncPlan.NothingToDo, plan("h", "h", "h", unlocked = false))
        assertEquals(SyncPlan.NothingToDo, plan("h", "h", "h", unlocked = true))
    }

    // Row 6: only we changed

    @Test fun onlyLocalChanged_uploadsGuardedByBase() {
        assertEquals(SyncPlan.Upload("b"), plan("m", "b", "b", unlocked = false))
        assertEquals(SyncPlan.Upload("b"), plan("m", "b", "b", unlocked = true))
    }

    // Row 7: only remote changed, locked

    @Test fun onlyRemoteChanged_locked_replacesLocal() {
        assertEquals(SyncPlan.ReplaceLocalFromRemote, plan("b", "b", "r", unlocked = false))
    }

    // Row 8: both changed, locked

    @Test fun bothChanged_locked_defersMerge() {
        assertEquals(SyncPlan.DeferMergeUntilUnlock, plan("m", "b", "r", unlocked = false))
    }

    // Row 9: remote changed, unlocked

    @Test fun bothChanged_unlocked_mergesGuardedByRemote() {
        assertEquals(SyncPlan.MergeThenUpload("r"), plan("m", "b", "r", unlocked = true))
    }

    @Test fun onlyRemoteChanged_unlocked_stillMerges_neverSwapsFileUnderOpenVault() {
        // The open database must not have its file replaced under it; merging a vault with
        // no local edits is harmless and keeps one code path while unlocked.
        assertEquals(SyncPlan.MergeThenUpload("r"), plan("b", "b", "r", unlocked = true))
    }

    // Edge: base == null with a remote present and files differing (e.g. after "Change Koofr app password")

    @Test fun noBase_remotePresent_differs_locked_defersMerge() {
        assertEquals(SyncPlan.DeferMergeUntilUnlock, plan("m", null, "r", unlocked = false))
    }

    @Test fun noBase_remotePresent_differs_unlocked_merges() {
        assertEquals(SyncPlan.MergeThenUpload("r"), plan("m", null, "r", unlocked = true))
    }

    // Safety property over the whole input space

    @Test fun neverUploadsOverANewerRemoteWithoutAGuard() {
        val hashes = listOf(null, "a", "b", "c")
        for (mine in hashes) for (base in hashes) for (remote in hashes) for (unlocked in listOf(false, true)) {
            val p = plan(mine, base, remote, unlocked)
            when (p) {
                is SyncPlan.Upload -> {
                    // Guarded by a real remote hash that equals the last-synced base, and local differs.
                    assertEquals(remote, p.expected)
                    assertEquals(base, p.expected)
                    assertTrue(mine != remote)
                }
                is SyncPlan.MergeThenUpload -> {
                    assertEquals(remote, p.expected)
                    assertTrue(unlocked)
                }
                is SyncPlan.CreateRemote -> assertTrue(remote == null && base == null)
                is SyncPlan.ReplaceLocalFromRemote -> {
                    // Only ever when we hold no edits and the vault is locked.
                    assertEquals(base, mine)
                    assertFalse(unlocked)
                }
                is SyncPlan.DeferMergeUntilUnlock -> assertFalse(unlocked)
                else -> Unit
            }
            if (p is SyncPlan.MissingRemote) assertTrue(remote == null && base != null)
        }
    }
}
