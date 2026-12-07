package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Ignore
import org.junit.Test

/**
 * Review of [MiniJson]. Its KDoc and D15 call it a "strict" reader. These tests check the
 * strictness claims at their edges. Each @Ignore'd test fails today; see
 * docs/reports/review-pure-code.md (findings J1 to J4) for evidence and a suggested fix.
 */
class MiniJsonStrictnessReviewTest {

    private fun rejects(json: String) {
        try {
            val v = MiniJson.parse(json)
            fail("accepted $json as $v")
        } catch (e: JsonParseException) {
            // expected
        }
    }

    // What already holds, pinned at the exact boundary

    @Test fun sixtyFourNestedLevelsAreAccepted() {
        assertTrue(MiniJson.parse("[".repeat(64) + "]".repeat(64)) is List<*>)
        assertTrue(MiniJson.parse("{\"a\":".repeat(64) + "0" + "}".repeat(64)) is Map<*, *>)
    }

    @Test fun surrogatePairsFromEscapesJoinIntoOneCharacter() {
        assertEquals("\uD83D\uDE00", MiniJson.parse("\"\\ud83d\\ude00\""))
    }

    @Test fun escapeSequencesNeedExactlyFourHexDigits() {
        for (bad in listOf("\"\\u41\"", "\"\\u004\"", "\"\\u 041\"", "\"\\u00g1\"", "\"\\u0x41\"")) rejects(bad)
    }

    // Bugs

    @Ignore("BUG J1: 65 nested levels are accepted although the documented limit is 64 (check is depth > MAX_DEPTH with the top value at depth 0)")
    @Test fun sixtyFiveNestedLevelsAreRejected() {
        rejects("[".repeat(65) + "]".repeat(65))
        rejects("{\"a\":".repeat(65) + "0" + "}".repeat(65))
    }

    @Ignore("BUG J2: \\u escapes accept a sign (toIntOrNull(16)): \\u+041 reads as 'A' and \\u-001 as U+FFFF")
    @Test fun unicodeEscapesWithASignAreRejected() {
        rejects("\"\\u+041\"")
        rejects("\"\\u-001\"")
    }

    @Ignore("BUG J3: numbers with leading zeros are accepted (01, -01, [01]); JSON forbids them")
    @Test fun numbersWithLeadingZerosAreRejected() {
        for (bad in listOf("01", "-01", "00", "[01]", "{\"digits\":06}")) rejects(bad)
    }

    @Ignore("BUG J4: numbers with a leading plus (+1) or without digits on one side of the dot (.5, 5.) are accepted; JSON forbids them")
    @Test fun numbersWithPlusOrBareDotAreRejected() {
        for (bad in listOf("+1", "[+1]", ".5", "5.", "-.5", "[5.]")) rejects(bad)
    }
}
