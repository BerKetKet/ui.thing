package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Review of [AegisImport.normalizeBase32] with letters that are not A-Z but become one when
 * upper-cased. A secret containing them is not base32, so accepting it silently produces a
 * different key than the one the user has (wrong codes, no error). Finding B1, fixed in
 * `importer-fixes`: only ASCII a-z is upper-cased.
 */
class Base32NonAsciiReviewTest {

    @Test fun lowerCaseAndSpacedAsciiIsStillAccepted() {
        assertEquals("JBSWY3DPEHPK3PXP", AegisImport.normalizeBase32("jbsw y3dp ehpk 3pxp"))
    }

    /** B1 */
    @Test fun nonAsciiLettersThatUpperCaseToAsciiAreRejected() {
        assertNull("long s", AegisImport.normalizeBase32("\u017FBSWY3DPEHPK3PXP"))
        assertNull("dotless i", AegisImport.normalizeBase32("\u0131BSWY3DPEHPK3PXP"))
        assertNull("sharp s (15 chars, becomes 16 after upper-casing)", AegisImport.normalizeBase32("JBSWY3DPEHPK3P\u00DF"))
    }
}
