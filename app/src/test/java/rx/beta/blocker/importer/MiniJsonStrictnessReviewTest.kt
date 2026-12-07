package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Review of [MiniJson]. Its KDoc and D15 call it a "strict" reader. These tests check the
 * strictness claims at their edges. The four bugs found by the review (J1 to J4, see
 * docs/reports/review-pure-code.md) are fixed in `importer-fixes`; their tests are live now.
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

    // Bugs, fixed

    /** J1 */
    @Test fun sixtyFiveNestedLevelsAreRejected() {
        rejects("[".repeat(65) + "]".repeat(65))
        rejects("{\"a\":".repeat(65) + "0" + "}".repeat(65))
    }

    /** J2 */
    @Test fun unicodeEscapesWithASignAreRejected() {
        rejects("\"\\u+041\"")
        rejects("\"\\u-001\"")
    }

    /** J3 */
    @Test fun numbersWithLeadingZerosAreRejected() {
        for (bad in listOf("01", "-01", "00", "[01]", "{\"digits\":06}")) rejects(bad)
    }

    /** J4 */
    @Test fun numbersWithPlusOrBareDotAreRejected() {
        for (bad in listOf("+1", "[+1]", ".5", "5.", "-.5", "[5.]")) rejects(bad)
    }
}
