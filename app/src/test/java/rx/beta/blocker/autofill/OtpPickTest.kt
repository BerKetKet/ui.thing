package rx.beta.blocker.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6E: the pure OTP candidate choice, host JUnit.
 */
class OtpPickTest {

    private fun entry(id: String, title: String = id) =
        UrlEntry(id = id, title = title, username = "", url = "")

    @Test fun keepsOnlyEntriesWithOtp() {
        val matches = listOf(entry("a"), entry("b"), entry("c"))
        val result = OtpPick.withOtp(matches, setOf("a", "c"))
        assertEquals(listOf("a", "c"), result.map { it.id })
    }

    @Test fun preservesTheCallersOrder() {
        val matches = listOf(entry("c"), entry("a"), entry("b"))
        val result = OtpPick.withOtp(matches, setOf("a", "b", "c"))
        assertEquals(listOf("c", "a", "b"), result.map { it.id })
        // And when the filter removes some, the survivors keep their relative order.
        assertEquals(
            listOf("a", "b"),
            OtpPick.withOtp(matches, setOf("b", "a")).map { it.id },
        )
    }

    @Test fun emptyOtpIdsYieldsEmptyList() {
        val matches = listOf(entry("a"), entry("b"))
        assertTrue(OtpPick.withOtp(matches, emptySet()).isEmpty())
    }

    @Test fun emptyMatchesYieldsEmptyList() {
        assertTrue(OtpPick.withOtp(emptyList(), setOf("a")).isEmpty())
    }

    @Test fun noOtpEntriesYieldsEmptyList() {
        val matches = listOf(entry("a"), entry("b"))
        assertTrue(OtpPick.withOtp(matches, setOf("x", "y")).isEmpty())
    }

    @Test fun allEntriesWithOtpKeepsEverything() {
        val matches = listOf(entry("a"), entry("b"))
        assertEquals(matches, OtpPick.withOtp(matches, setOf("a", "b", "extra")))
    }

    @Test fun idsNotInMatchesAreHarmless() {
        val matches = listOf(entry("a"))
        assertEquals(listOf("a"), OtpPick.withOtp(matches, setOf("a", "ghost")).map { it.id })
    }
}
