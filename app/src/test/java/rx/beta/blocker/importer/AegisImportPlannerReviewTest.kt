package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Review of [AegisImportPlanner]: properties over random inputs (what the existing example
 * tests cannot show) and the bugs A1 and A2, fixed in `importer-fixes` (D16 and the title map).
 * The main safety promise is "never overwrite an existing OTP".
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

    @Test fun aSkipOnlyEverComesFromOtpThatExistedBeforeTheRun() {
        // D16 as a property: whenever an account is reported SkippedHasOtp, at least one existing
        // entry with hasOtp = true matches one of its candidate titles.
        val rnd = Random(4242)
        repeat(5_000) {
            val accounts = randomAccounts(rnd, 1 + rnd.nextInt(10))
            val existing = randomExisting(rnd, accounts)
            val plan = AegisImportPlanner.plan(accounts, existing)
            for (a in plan.actions) if (a is AegisImportAction.SkippedHasOtp) {
                val acc = a.account
                val raw = when {
                    acc.issuer.isEmpty() -> listOf(acc.name)
                    acc.name.isEmpty() -> listOf(acc.issuer)
                    else -> listOf(acc.issuer, "${acc.issuer} (${acc.name})", "${acc.issuer}: ${acc.name}")
                }
                val candidates = raw.map { it.trim().lowercase() }.toSet()
                assertTrue(
                    "skipped without a pre-existing OTP entry: $acc",
                    existing.any { it.hasOtp && it.title.trim().lowercase() in candidates },
                )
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

    // Bugs, fixed

    /** A1: one entry "Google" without OTP, two different Google accounts in the file. */
    @Test fun aSkipIsNeverCausedByThisRunsOwnEarlierAttach() {
        val plan = AegisImportPlanner.plan(
            listOf(acct("Google", "alice@example.test", "JBSWY3DPEHPK3PXP"), acct("Google", "bob@example.test", "GEZDGNBVGY3TQOJQ")),
            listOf(ExistingEntry("g", "Google", hasOtp = false)),
        )
        val second = plan.actions[1]
        assertFalse("second account dropped as 'already has OTP': $second", second is AegisImportAction.SkippedHasOtp)
        // D16: both are Ambiguous, neither is attached.
        assertEquals(listOf(true, true), plan.actions.map { it is AegisImportAction.Ambiguous })
    }

    /** A1: same cause with an entry created earlier in the run: (GitHub, no name) then (GitHub, bob). */
    @Test fun aSkipIsNeverCausedByAnEntryCreatedEarlierInTheSameRun() {
        val plan = AegisImportPlanner.plan(listOf(acct("GitHub", ""), acct("GitHub", "bob")), emptyList())
        val second = plan.actions[1]
        assertFalse("second account dropped as 'already has OTP': $second", second is AegisImportAction.SkippedHasOtp)
        assertTrue("second account must be Ambiguous: $second", second is AegisImportAction.Ambiguous)
    }

    /** A2: the old quadratic scan needed 7.7 s for 20,000 accounts. */
    @Test fun planScalesToTheLargestAcceptedFile() {
        val accounts = (0 until 30_000).map { acct("Issuer$it", "n$it") }
        val t0 = System.nanoTime()
        val plan = AegisImportPlanner.plan(accounts, emptyList())
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(30_000, plan.created)
        assertTrue("took $ms ms", ms < 3_000)
    }
}
