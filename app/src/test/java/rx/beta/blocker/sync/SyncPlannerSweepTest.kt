package rx.beta.blocker.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exhaustive safety sweep over every input combination of [SyncPlanner.plan].
 * Written by Selam (crew/Selam/sync-planner), ported by the reviewer onto Rediet's planner.
 */
class SyncPlannerSweepTest {

    private val a = "aaaa"
    private val b = "bbbb"
    private val c = "cccc"

    @Test fun invariantsHoldForEveryCombination() {
        val hashes = listOf(null, a, b, c)
        var combos = 0
        for (mine in hashes) for (base in hashes) for (remote in hashes) for (unlocked in listOf(false, true)) {
            combos++
            val plan = SyncPlanner.plan(mine, base, remote, unlocked)
            val ctx = "mine=$mine base=$base remote=$remote unlocked=$unlocked -> $plan"
            when (plan) {
                is SyncPlan.DownloadFresh -> assertEquals(ctx, null, mine)
                is SyncPlan.RememberHash -> {
                    assertEquals(ctx, mine, remote)
                    assertEquals(ctx, mine, plan.hash)
                    assertTrue(ctx, base != mine) // all-equal must be NothingToDo
                }
                is SyncPlan.CreateRemote -> assertTrue(ctx, mine != null && remote == null && base == null)
                is SyncPlan.MissingRemote -> assertTrue(ctx, mine != null && remote == null && base != null)
                is SyncPlan.NothingToDo -> assertTrue(ctx, mine != null && mine == base && base == remote)
                is SyncPlan.Upload -> {
                    // Only ever overwrite the exact remote version we last saw.
                    assertTrue(ctx, remote != null && remote == base)
                    assertEquals(ctx, remote, plan.expected)
                    assertTrue(ctx, mine != null && mine != base)
                }
                is SyncPlan.ReplaceLocalFromRemote -> {
                    // Never throw away local edits, never swap the file under an open vault.
                    assertFalse(ctx, unlocked)
                    assertTrue(ctx, mine != null && mine == base && remote != null && remote != base)
                }
                is SyncPlan.DeferMergeUntilUnlock -> {
                    assertFalse(ctx, unlocked)
                    assertTrue(ctx, mine != null && remote != null && remote != base && mine != base)
                }
                is SyncPlan.MergeThenUpload -> {
                    assertTrue(ctx, unlocked)
                    assertTrue(ctx, remote != null && remote != base && remote != mine)
                    assertEquals(ctx, remote, plan.expected)
                }
            }
            // Both sides changed: never choose a plan that drops local data.
            if (mine != null && remote != null && mine != base && remote != base && mine != remote) {
                assertTrue(ctx, plan is SyncPlan.DeferMergeUntilUnlock || plan is SyncPlan.MergeThenUpload)
            }
        }
        assertEquals(4 * 4 * 4 * 2, combos)
    }
}
