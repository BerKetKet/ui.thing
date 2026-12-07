package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Tests for the importer-fixes task that are not the review's own bug tests: the edges of each
 * fix (so a half fix fails), and the H1 test per OTP form. All data is made up.
 */
class ImporterFixesTest {

    private fun acct(issuer: String, name: String, secret: String = "JBSWY3DPEHPK3PXP") =
        AegisAccount(issuer, name, secret, AegisAlgorithm.SHA1, 6, 30)

    private fun rejects(json: String) {
        try { fail("accepted $json as ${MiniJson.parse(json)}") } catch (e: JsonParseException) { /* expected */ }
    }

    // ---- A1 / D16 ----

    @Test fun threeAccountsOfOneIssuerOnOneEntryAreAllAmbiguous() {
        val p = AegisImportPlanner.plan(
            listOf(acct("Google", "a"), acct("Google", "b"), acct("Google", "c")),
            listOf(ExistingEntry("g", "Google", hasOtp = false)),
        )
        assertEquals(3, p.ambiguous); assertEquals(0, p.matched); assertEquals(0, p.skipped); assertEquals(0, p.created)
    }

    @Test fun twoAccountsOfDifferentIssuersOnOneEntryAreAmbiguousToo() {
        // issuer "" with name "Google" and issuer "Google": both match the entry titled "Google".
        val p = AegisImportPlanner.plan(
            listOf(acct("", "Google"), acct("Google", "alice")),
            listOf(ExistingEntry("g", "Google", hasOtp = false)),
        )
        assertEquals(2, p.ambiguous); assertEquals(0, p.matched)
    }

    @Test fun anAccountWithItsOwnEntryIsStillAttachedNextToAnAmbiguousPair() {
        val p = AegisImportPlanner.plan(
            listOf(acct("Google", "a"), acct("Google", "b"), acct("GitHub", "c")),
            listOf(ExistingEntry("g", "Google", false), ExistingEntry("h", "GitHub", false)),
        )
        assertEquals(listOf(true, true, false), p.actions.map { it is AegisImportAction.Ambiguous })
        assertEquals(AegisImportAction.AddOtp("h", acct("GitHub", "c")), p.actions[2])
    }

    @Test fun anEntryWithOtpBeforeTheRunStillSkipsEveryMatchingAccount() {
        val p = AegisImportPlanner.plan(
            listOf(acct("Google", "a"), acct("Google", "b")),
            listOf(ExistingEntry("g", "Google", hasOtp = true)),
        )
        assertEquals(2, p.skipped); assertEquals(0, p.ambiguous)
    }

    @Test fun theAccountThatCreatesAnEntryKeepsItsCreateAndLaterMatchesAreAmbiguous() {
        val p = AegisImportPlanner.plan(listOf(acct("GitHub", ""), acct("GitHub", "bob"), acct("GitHub", "carol")), emptyList())
        assertTrue(p.actions[0] is AegisImportAction.CreateEntry)
        assertTrue(p.actions[1] is AegisImportAction.Ambiguous)
        assertTrue(p.actions[2] is AegisImportAction.Ambiguous)
    }

    @Test fun planningAnAmbiguousRunAgainChangesNothingMore() {
        val accounts = listOf(acct("Google", "a"), acct("Google", "b"))
        val existing = listOf(ExistingEntry("g", "Google", hasOtp = false))
        val first = AegisImportPlanner.plan(accounts, existing)
        // nothing was applied, so the vault is unchanged and the second plan is identical
        assertEquals(first, AegisImportPlanner.plan(accounts, existing))
    }

    // ---- A2 ----

    @Test fun twentyThousandAccountsPlanInWellUnderASecond() {
        val accounts = (0 until 20_000).map { acct("Issuer$it", "n$it") }
        val existing = (0 until 20_000).map { ExistingEntry("e$it", "Existing $it", it % 2 == 0) }
        val t0 = System.nanoTime()
        val plan = AegisImportPlanner.plan(accounts, existing)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(20_000, plan.created)
        assertTrue("took $ms ms", ms < 1_000)
    }

    @Test fun twentyThousandAccountsAllMatchingExistingEntriesAlsoPlanFast() {
        val accounts = (0 until 20_000).map { acct("Issuer$it", "n$it") }
        val existing = (0 until 20_000).map { ExistingEntry("e$it", "Issuer$it", false) }
        val t0 = System.nanoTime()
        val plan = AegisImportPlanner.plan(accounts, existing)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(20_000, plan.matched)
        assertEquals("e19999", (plan.actions.last() as AegisImportAction.AddOtp).entryId)
        assertTrue("took $ms ms", ms < 1_000)
    }

    @Test fun manyExistingEntriesWithTheSameTitleAreAmbiguousWithoutBlowingUp() {
        val existing = (0 until 5_000).map { ExistingEntry("e$it", "Google", false) }
        val p = AegisImportPlanner.plan(listOf(acct("Google", "a")), existing)
        assertEquals(1, p.ambiguous)
    }

    // ---- J1-J4: the grammar still accepts what JSON allows ----

    @Test fun validNumbersStillParse() {
        assertEquals(0L, MiniJson.parse("0"))
        assertEquals(0L, MiniJson.parse("-0"))
        assertEquals(-7L, MiniJson.parse("-7"))
        assertEquals(1234567890123L, MiniJson.parse("1234567890123"))
        assertEquals(0.5, MiniJson.parse("0.5"))
        assertEquals(-12.25, MiniJson.parse("-12.25"))
        assertEquals(100.0, MiniJson.parse("1e2"))
        assertEquals(100.0, MiniJson.parse("1E+2"))
        assertEquals(0.0015, MiniJson.parse("1.5e-3"))
        assertEquals(listOf<Any?>(10L, 0L), MiniJson.parse("[10,0]"))
    }

    @Test fun moreMalformedNumbersAreRejected() {
        for (bad in listOf("-", "--1", "1e", "1e+", "1.e3", "1..2", "1.2.3", "0x10", "1e2e3", "-+1", "+.5", "0.", "-0.", "00.5", "1-2", "\"a\":1")) rejects(bad)
    }

    @Test fun anIntegerTooBigForLongBecomesADoubleNotAnError() {
        assertEquals(1.0E19, MiniJson.parse("10000000000000000000"))
    }

    @Test fun unicodeEscapesAcceptEveryHexDigitInBothCases() {
        assertEquals("\u00e9", MiniJson.parse("\"\\u00E9\""))
        assertEquals("\u00e9", MiniJson.parse("\"\\u00e9\""))
        assertEquals("\uABCD", MiniJson.parse("\"\\uabCD\""))
        assertEquals("\u0000".length, (MiniJson.parse("\"\\u0000\"") as String).length)
    }

    @Test fun moreBadUnicodeEscapesAreRejected() {
        for (bad in listOf("\"\\u+0041\"", "\"\\u-041\"", "\"\\u 0041\"", "\"\\u004G\"", "\"\\u00\"", "\"\\u\"", "\"\\u004")) rejects(bad)
    }

    @Test fun nestingBoundaryIsExactlySixtyFourContainers() {
        MiniJson.parse("[".repeat(64) + "]".repeat(64))
        rejects("[".repeat(65) + "]".repeat(65))
        MiniJson.parse("[".repeat(63) + "0" + "]".repeat(63))
        // a mix of objects and arrays counts the same
        rejects("[{\"a\":".repeat(33) + "0" + "}]".repeat(33))
    }

    // ---- B1 ----

    @Test fun base32IsAsciiOnlyButStillTolerantOfSpacesCaseAndPadding() {
        assertEquals("MFRGGZDF", AegisImport.normalizeBase32(" mfrg gzdf "))
        assertEquals("MFRGG", AegisImport.normalizeBase32("mfrgg==="))
        assertNull(AegisImport.normalizeBase32("MFRGGZD\u00DF"))
        assertNull(AegisImport.normalizeBase32("\uFF2DFRGGZDF")) // full-width M
        assertNull(AegisImport.normalizeBase32("MFRGG\u017F"))
        assertNull(AegisImport.normalizeBase32("MFRG=GZDF"))
        assertNull(AegisImport.normalizeBase32("   "))
    }

    // ---- U1: straight on the URI text ----

    private fun pathOf(a: AegisAccount) = OtpAuth.toOtpAuthUri(a)!!.substringAfter("otpauth://totp/").substringBefore('?')

    @Test fun percent3AInNameOrIssuerNeverReachesThePathAsText() {
        for (text in listOf("a%3Ab", "a%3ab", "%3A", "%3a", "x%3A%3Ay")) {
            for (a in listOf(acct("Acme", text), acct(text, "bob"))) {
                val encoded = pathOf(a)
                // After the encoder, the only %3A left in the path is the separator.
                assertEquals(encoded, 1, Regex("%3A", RegexOption.IGNORE_CASE).findAll(encoded).count())
            }
        }
    }

    @Test fun theIssuerParameterStillCarriesTheOriginalText() {
        val uri = OtpAuth.toOtpAuthUri(acct("x%3Ay", "bob"))!!
        assertTrue(uri, uri.contains("&issuer=x%253Ay&"))
    }

    @Test fun percentSignsThatAreNotPercent3AAreKept() {
        assertTrue(pathOf(acct("Acme", "100%")).endsWith("%3A100%25"))
        assertTrue(pathOf(acct("Acme", "%41")).endsWith("%3A%2541"))
        assertTrue(pathOf(acct("Acme", "% 3A")).endsWith("%3A%25%203A"))
    }

    // ---- H1: every OTP form the engine reads counts as "has OTP" ----

    private val secretForms = listOf(
        "otp",
        "TimeOtp-Secret", "TimeOtp-Secret-Hex", "TimeOtp-Secret-Base32", "TimeOtp-Secret-Base64",
        "TOTP Seed",
        "HmacOtp-Secret", "HmacOtp-Secret-Hex", "HmacOtp-Secret-Base32", "HmacOtp-Secret-Base64",
    )

    @Test fun everyOtpFormTheEngineReadsCountsAsHavingOtp() {
        for (form in secretForms) {
            assertTrue("form '$form'", OtpPresence.hasOtp(listOf("Notes", form, "Other")))
            assertTrue("fromFieldNames '$form'", ExistingEntry.fromFieldNames("1", "t", listOf(form)).hasOtp)
        }
    }

    @Test fun theOtpFieldFormIsSkippedByThePlanner() = plannerSkips("otp")
    @Test fun timeOtpSecretFormIsSkippedByThePlanner() = plannerSkips("TimeOtp-Secret")
    @Test fun timeOtpHexFormIsSkippedByThePlanner() = plannerSkips("TimeOtp-Secret-Hex")
    @Test fun timeOtpBase32FormIsSkippedByThePlanner() = plannerSkips("TimeOtp-Secret-Base32")
    @Test fun timeOtpBase64FormIsSkippedByThePlanner() = plannerSkips("TimeOtp-Secret-Base64")
    @Test fun totpSeedFormIsSkippedByThePlanner() = plannerSkips("TOTP Seed")
    @Test fun hmacOtpSecretFormIsSkippedByThePlanner() = plannerSkips("HmacOtp-Secret")
    @Test fun hmacOtpHexFormIsSkippedByThePlanner() = plannerSkips("HmacOtp-Secret-Hex")
    @Test fun hmacOtpBase32FormIsSkippedByThePlanner() = plannerSkips("HmacOtp-Secret-Base32")
    @Test fun hmacOtpBase64FormIsSkippedByThePlanner() = plannerSkips("HmacOtp-Secret-Base64")

    private fun plannerSkips(field: String) {
        val entry = ExistingEntry.fromFieldNames("1", "GitHub", listOf("Username hint", field))
        val p = AegisImportPlanner.plan(listOf(acct("GitHub", "bob")), listOf(entry))
        assertEquals(field, listOf<AegisImportAction>(AegisImportAction.SkippedHasOtp(acct("GitHub", "bob"))), p.actions)
    }

    @Test fun anEntryWithoutAnyOtpFieldStillGetsTheOtp() {
        val entry = ExistingEntry.fromFieldNames("1", "GitHub", listOf("Recovery codes", "Security question"))
        assertFalse(entry.hasOtp)
        val p = AegisImportPlanner.plan(listOf(acct("GitHub", "bob")), listOf(entry))
        assertEquals(1, p.matched)
    }

    @Test fun parameterFieldsAloneAreNotAnOtpBecauseTheEngineNeedsASecret() {
        for (name in listOf("TimeOtp-Length", "TimeOtp-Period", "TimeOtp-Algorithm", "TOTP Settings", "HmacOtp-Counter", "OTP Token")) {
            assertFalse(name, OtpPresence.hasOtp(listOf(name)))
        }
        assertFalse(OtpPresence.hasOtp(emptyList()))
    }

    @Test fun theFormListIsPinned() {
        assertEquals(secretForms.toSet(), OtpPresence.SECRET_FIELD_NAMES)
    }

    @Test fun fieldNamesAreMatchedExactly() {
        assertFalse(OtpPresence.hasOtp(listOf("OTP")))          // the tag is not a field
        assertFalse(OtpPresence.hasOtp(listOf("otp ")))
        assertFalse(OtpPresence.hasOtp(listOf("timeotp-secret")))
    }
}
