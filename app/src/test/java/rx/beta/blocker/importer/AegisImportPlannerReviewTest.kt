package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import java.util.Random

/**
 * Review of [AegisImportPlanner]: properties over random inputs (what the existing example
 * tests cannot show) and two bugs. The main safety promise is "never overwrite an existing OTP".
 */
class AegisImportPlannerReviewTest {

    private fun acct(issuer: String, name: String, secret: String = "JBSWY3DPEHPK3PXP") =
        AegisAccount(issuer, name, secret, AegisAlgorithm.SHA1, 6, 30)

    private val issuers = listOf("", "GitHub", "github", " GitHub ", "Google", "AWS", "Acme Corp", "\u0130stanbul", "X")
    private val names = listOf("", "alice", "Bob", "carol@example.test", "a (b)", "x: y", "alice")

    private fun randomAccounts(rnd: Random, n: Int): List<AegisAccount> {
        val out = ArrayList<AegisAccount>()
        while (out.size < n) {
            val i = issuers[rnd.nextInt(issuers.size)].trim(); val nm = names[rnd.nextInt(names.size)].trim()
            if (i.isEmpty() && nm.isEmpty()) continue
            out += acct(i, nm)
        }
        return out
    }

    private fun randomExisting(rnd: Random, accounts: List<AegisAccount>): List<ExistingEntry> {
        val titles = accounts.flatMap { listOf(it.issuer, "${it.issuer} (${it.name})", "${it.issuer}: ${it.name}", it.name) } +
            listOf("GITHUB", "unrelated", "  google  ", "")
        return (0 until rnd.nextInt(12)).map { ExistingEntry("id$it", titles[rnd.nextInt(titles.size)], hasOtp = rnd.nextBoolean()) }
    }

    @Test fun neverAttachesToAnEntryThatHasOtp_neverTargetsAnEntryTwice_andKeepsOneActionPerAccountInOrder() {
        val rnd = Random(2026)
        repeat(5_000) {
            val accounts = randomAccounts(rnd, 1 + rnd.nextInt(10))
            val existing = randomExisting(rnd, accounts)
            val plan = AegisImportPlanner.plan(accounts, existing)
            assertEquals(accounts.size, plan.actions.size)
            val targets = HashSet<String>()
            plan.actions.forEachIndexed { i, a ->
                assertEquals(accounts[i], a.account)
                if (a is AegisImportAction.AddOtp) {
                    val entry = existing.single { it.id == a.entryId }
                    assertFalse("attached to an entry that already has OTP: $entry", entry.hasOtp)
                    assertTrue("entry ${a.entryId} targeted twice", targets.add(a.entryId))
                }
                if (a is AegisImportAction.CreateEntry) {
                    assertEquals(AEGIS_IMPORT_GROUP, a.group)
                    assertTrue(a.title.isNotEmpty())
                }
            }
        }
    }

    @Test fun planningTheResultOfAPlanChangesNothing() {
        val rnd = Random(99)
        repeat(3_000) {
            val accounts = randomAccounts(rnd, 1 + rnd.nextInt(8))
            val existing = randomExisting(rnd, accounts)
            val first = AegisImportPlanner.plan(accounts, existing)
            val after = existing.toMutableList()
            first.actions.forEachIndexed { k, a ->
                when (a) {
                    is AegisImportAction.AddOtp -> after.replaceAll { if (it.id == a.entryId) it.copy(hasOtp = true) else it }
                    is AegisImportAction.CreateEntry -> after += ExistingEntry("created$k", a.title, true)
                    else -> Unit
                }
            }
            val second = AegisImportPlanner.plan(accounts, after)
            for (a in second.actions) {
                assertFalse("second run would create again: $a", a is AegisImportAction.CreateEntry)
                assertFalse("second run would attach again: $a", a is AegisImportAction.AddOtp)
            }
        }
    }

    @Test fun anAmbiguousAccountChangesNoEntry() {
        val existing = listOf(ExistingEntry("1", "GitHub", false), ExistingEntry("2", "github", false))
        val plan = AegisImportPlanner.plan(listOf(acct("GitHub", "alice"), acct("GitHub", "alice")), existing)
        assertEquals(listOf(true, true), plan.actions.map { it is AegisImportAction.Ambiguous })
    }

    @Test fun aRealisticallyLargeImportIsFast() {
        val accounts = (0 until 500).map { acct("Issuer$it", "user$it") }
        val existing = (0 until 2_000).map { ExistingEntry("e$it", "Entry number $it", it % 3 == 0) }
        val t0 = System.nanoTime()
        val plan = AegisImportPlanner.plan(accounts, existing)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(500, plan.created)
        assertTrue("took $ms ms", ms < 5_000)
    }

    // Bugs

    @Ignore("BUG A1: an account is reported SkippedHasOtp (\"already has OTP\") because of an entry THIS run just attached to a different account, so the second account is silently dropped")
    @Test fun aSkipIsNeverCausedByThisRunsOwnEarlierAttach() {
        // One entry "Google" without OTP, two different Google accounts in the file.
        val plan = AegisImportPlanner.plan(
            listOf(acct("Google", "alice@example.test", "JBSWY3DPEHPK3PXP"), acct("Google", "bob@example.test", "GEZDGNBVGY3TQOJQ")),
            listOf(ExistingEntry("g", "Google", hasOtp = false)),
        )
        val second = plan.actions[1]
        assertFalse("second account dropped as 'already has OTP': $second", second is AegisImportAction.SkippedHasOtp)
    }

    @Ignore("BUG A1: same cause with an entry created earlier in the run: (GitHub, no name) then (GitHub, bob) drops bob")
    @Test fun aSkipIsNeverCausedByAnEntryCreatedEarlierInTheSameRun() {
        val plan = AegisImportPlanner.plan(listOf(acct("GitHub", ""), acct("GitHub", "bob")), emptyList())
        val second = plan.actions[1]
        assertFalse("second account dropped as 'already has OTP': $second", second is AegisImportAction.SkippedHasOtp)
    }

    @Ignore("BUG A2: plan() is quadratic (every account scans and lower-cases the whole pool); 30,000 accounts, well under the 5 MiB cap, take far longer than 3 s")
    @Test fun planScalesToTheLargestAcceptedFile() {
        val accounts = (0 until 30_000).map { acct("Issuer$it", "n$it") }
        val t0 = System.nanoTime()
        val plan = AegisImportPlanner.plan(accounts, emptyList())
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(30_000, plan.created)
        assertTrue("took $ms ms", ms < 3_000)
    }
}
