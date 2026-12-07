package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Ignore
import org.junit.Test

/**
 * Review of [AegisImport.normalizeBase32] with letters that are not A-Z but become one when
 * upper-cased. A secret containing them is not base32, so accepting it silently produces a
 * different key than the one the user has (wrong codes, no error).
 */
class Base32NonAsciiReviewTest {

    @Test fun lowerCaseAndSpacedAsciiIsStillAccepted() {
        assertEquals("JBSWY3DPEHPK3PXP", AegisImport.normalizeBase32("jbsw y3dp ehpk 3pxp"))
    }

    @Ignore("BUG B1: String.uppercase() maps U+017F (long s) to S, U+0131 (dotless i) to I and U+00DF to SS, so non-base32 characters are accepted and rewritten")
    @Test fun nonAsciiLettersThatUpperCaseToAsciiAreRejected() {
        assertNull("long s", AegisImport.normalizeBase32("\u017FBSWY3DPEHPK3PXP"))
        assertNull("dotless i", AegisImport.normalizeBase32("\u0131BSWY3DPEHPK3PXP"))
        assertNull("sharp s (15 chars, becomes 16 after upper-casing)", AegisImport.normalizeBase32("JBSWY3DPEHPK3P\u00DF"))
    }
}
