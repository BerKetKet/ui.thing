package rx.beta.blocker.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Review of [SyncPlanner]. The existing tests only check implications ("if the plan is X then
 * these facts hold") and use hashes "a".."c" or null. They never check the converse, and they
 * never use an empty string or hashes that differ only in case or whitespace. Mutation testing
 * (docs/reports/review-pure-code.md) showed three planner mutants surviving for that reason.
 *
 * This file is an independent oracle: the nine rows of EXECUTION-PLAN.md section 4.3, written
 * as an ordered list of (condition, result) rows in a different shape than the production
 * `when`, compared with the real function over a wider input domain.
 */
class SyncPlannerOracleReviewTest {

    private class Row(
        val name: String,
        val applies: (mine: String?, base: String?, remote: String?, unlocked: Boolean) -> Boolean,
        val result: (mine: String?, base: String?, remote: String?) -> SyncPlan,
    )

    /** Section 4.3, first match wins. */
    private val table = listOf(
        Row("1 DownloadFresh", { m, _, _, _ -> m == null }, { _, _, _ -> SyncPlan.DownloadFresh }),
        Row("2 NothingToDo", { m, b, r, _ -> r == m && b == m }, { _, _, _ -> SyncPlan.NothingToDo }),
        Row("3 RememberHash", { m, b, r, _ -> r == m && b != m }, { m, _, _ -> SyncPlan.RememberHash(m!!) }),
        Row("4 CreateRemote", { _, b, r, _ -> r == null && b == null }, { _, _, _ -> SyncPlan.CreateRemote }),
        Row("5 MissingRemote", { _, _, r, _ -> r == null }, { _, _, _ -> SyncPlan.MissingRemote }),
        Row("6 Upload", { m, b, r, _ -> r == b && m != b }, { _, b, _ -> SyncPlan.Upload(b!!) }),
        Row("7 ReplaceLocal", { m, b, r, u -> r != b && !u && m == b }, { _, _, _ -> SyncPlan.ReplaceLocalFromRemote }),
        Row("8 DeferMerge", { m, b, r, u -> r != b && !u && m != b }, { _, _, _ -> SyncPlan.DeferMergeUntilUnlock }),
        Row("9 MergeThenUpload", { _, b, r, u -> r != b && u }, { _, _, r -> SyncPlan.MergeThenUpload(r!!) }),
    )

    // null, empty, case variants and whitespace variants are all distinct hash strings.
    private val domain: List<String?> = listOf(null, "", "a", "A", "a ", "b")

    @Test fun realPlannerEqualsTheSection43TableOnEveryInput() {
        var checked = 0
        for (mine in domain) for (base in domain) for (remote in domain) for (unlocked in listOf(false, true)) {
            val row = table.firstOrNull { it.applies(mine, base, remote, unlocked) }
            val ctx = "mine=$mine base=$base remote=$remote unlocked=$unlocked"
            assertTrue("table has no row for $ctx", row != null)
            assertEquals(ctx + " (row ${row!!.name})", row.result(mine, base, remote), SyncPlanner.plan(mine, base, remote, unlocked))
            checked++
        }
        assertEquals(6 * 6 * 6 * 2, checked)
    }

    @Test fun everyOneOfTheNineOutcomesIsReachable() {
        val seen = HashSet<String>()
        for (mine in domain) for (base in domain) for (remote in domain) for (unlocked in listOf(false, true)) {
            seen += SyncPlanner.plan(mine, base, remote, unlocked)::class.simpleName!!
        }
        assertEquals(9, seen.size)
    }

    @Test fun everyRowOfTheTableIsTheWinnerForSomeInput() {
        val winners = HashSet<String>()
        for (mine in domain) for (base in domain) for (remote in domain) for (unlocked in listOf(false, true)) {
            winners += table.first { it.applies(mine, base, remote, unlocked) }.name
        }
        assertEquals(table.size, winners.size)
    }

    // The planner promises "exact string" comparison (KDoc: callers pass lowercase hex MD5).
    // These pin that promise, so nobody quietly adds ignoreCase/trim/isEmpty handling.

    @Test fun hashesThatDifferOnlyInCaseAreDifferentFiles() {
        assertEquals(SyncPlan.Upload("abc"), SyncPlanner.plan("ABC", "abc", "abc", unlocked = true))
        assertEquals(SyncPlan.ReplaceLocalFromRemote, SyncPlanner.plan("abc", "abc", "ABC", unlocked = false))
    }

    @Test fun anEmptyStringIsAHashNotAMissingFile() {
        assertEquals(SyncPlan.NothingToDo, SyncPlanner.plan("", "", "", unlocked = false))
        assertEquals(SyncPlan.MissingRemote, SyncPlanner.plan("m", "b", null, unlocked = true))
        assertEquals(SyncPlan.Upload(""), SyncPlanner.plan("m", "", "", unlocked = false))
    }
}
