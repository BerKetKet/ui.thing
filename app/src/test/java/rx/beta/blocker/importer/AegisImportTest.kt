package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** All samples are made up. The only real-looking secret is the RFC 6238 test key. */
class AegisImportTest {

    private val rfcSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    private fun entry(
        type: String = "totp", issuer: String = "Example", name: String = "me@example.test",
        secret: String = rfcSecret, algo: String = "SHA1", digits: String = "6", period: String = "30",
    ) = """{"type":"$type","uuid":"u","name":"$name","issuer":"$issuer","note":"","favorite":false,
        |"info":{"secret":"$secret","algo":"$algo","digits":$digits,"period":$period},"groups":[]}""".trimMargin()

    private fun export(vararg entries: String, header: String = """{"slots":null,"params":null}""") =
        """{"version":1,"header":$header,"db":{"version":2,"entries":[${entries.joinToString(",")}],"groups":[]}}"""

    private fun ok(json: String) = AegisImport.parse(json) as AegisParseResult.Ok

    // Parser

    @Test fun parsesAPlainExport() {
        val r = ok(export(entry(), entry(issuer = "Other", name = "x", algo = "sha256", digits = "8", period = "60")))
        assertEquals(2, r.accounts.size)
        assertEquals(0, r.failed); assertEquals(0, r.ignored)
        assertEquals(AegisAccount("Example", "me@example.test", rfcSecret, AegisAlgorithm.SHA1, 6, 30), r.accounts[0])
        assertEquals(AegisAlgorithm.SHA256, r.accounts[1].algorithm)
        assertEquals(8, r.accounts[1].digits)
        assertEquals(60, r.accounts[1].period)
    }

    @Test fun ignoresNonTotpTypes() {
        val r = ok(export(entry(), entry(type = "hotp"), entry(type = "steam"), entry(type = "yandex")))
        assertEquals(1, r.accounts.size)
        assertEquals(3, r.ignored)
        assertEquals(0, r.failed)
    }

    @Test fun normalizesSecrets() {
        val r = ok(export(entry(secret = "gezd gnbv gy3t qojq gezd gnbv gy3t qojq====")))
        assertEquals(rfcSecret, r.accounts.single().secret)
    }

    @Test fun countsUnusableTotpEntriesAsFailed() {
        val r = ok(export(
            entry(),
            entry(secret = "not*base32!"),
            entry(secret = ""),
            entry(algo = "MD5"),
            entry(digits = "3"),
            entry(digits = "12"),
            entry(period = "0"),
            entry(issuer = "", name = ""),
            "42",
        ))
        assertEquals(1, r.accounts.size)
        assertEquals(8, r.failed)
    }

    @Test fun requiresInfoFieldsInsteadOfGuessingDefaults() {
        val noAlgo = """{"type":"totp","name":"n","issuer":"i","info":{"secret":"$rfcSecret","digits":6,"period":30}}"""
        assertEquals(1, ok(export(noAlgo)).failed)
    }

    @Test fun acceptsEntriesWithOnlyAnIssuerOrOnlyAName() {
        val r = ok(export(entry(name = ""), entry(issuer = "")))
        assertEquals(2, r.accounts.size)
    }

    @Test fun rejectsEncryptedExports() {
        val encrypted = """{"version":1,"header":{"slots":[{"type":1}],"params":{"nonce":"x"}},"db":"YmFzZTY0"}"""
        assertEquals(AegisParseResult.Rejected(AegisRejection.ENCRYPTED), AegisImport.parse(encrypted))
        assertEquals(
            AegisParseResult.Rejected(AegisRejection.ENCRYPTED),
            AegisImport.parse(export(entry(), header = """{"slots":[{}],"params":null}""")),
        )
    }

    @Test fun rejectsNonAegisInput() {
        assertEquals(AegisParseResult.Rejected(AegisRejection.NOT_JSON), AegisImport.parse("hello"))
        assertEquals(AegisParseResult.Rejected(AegisRejection.UNSUPPORTED_FORMAT), AegisImport.parse("[]"))
        assertEquals(AegisParseResult.Rejected(AegisRejection.UNSUPPORTED_FORMAT), AegisImport.parse("""{"db":{}}"""))
    }

    @Test fun accountToStringNeverShowsTheSecret() {
        val a = ok(export(entry())).accounts.single()
        assertFalse(a.toString().contains(rfcSecret))
        assertTrue(a.toString().contains("redacted"))
    }

    // Matcher

    private fun acct(issuer: String = "GitHub", name: String = "bob") =
        AegisAccount(issuer, name, rfcSecret, AegisAlgorithm.SHA1, 6, 30)

    private fun plan(accounts: List<AegisAccount>, vararg existing: ExistingEntry) =
        AegisImportPlanner.plan(accounts, existing.toList())

    @Test fun matchesOnIssuerCaseInsensitively() {
        val p = plan(listOf(acct()), ExistingEntry("1", "github", hasOtp = false))
        assertEquals(listOf<AegisImportAction>(AegisImportAction.AddOtp("1", acct())), p.actions)
    }

    @Test fun matchesIssuerWithNameInBothForms() {
        for (title in listOf("GitHub (bob)", "GITHUB: BOB", "  github (Bob) ")) {
            val p = plan(listOf(acct()), ExistingEntry("1", title, hasOtp = false))
            assertEquals(title, 1, p.matched)
        }
    }

    @Test fun doesNotMatchLooseOrPartialTitles() {
        for (title in listOf("GitHub work", "My GitHub", "Git", "GitHub (alice)")) {
            val p = plan(listOf(acct()), ExistingEntry("1", title, hasOtp = false))
            assertEquals(title, 1, p.created)
            assertEquals(title, 0, p.matched)
        }
    }

    @Test fun matchedEntryThatAlreadyHasOtpIsSkippedNotOverwritten() {
        val p = plan(listOf(acct()), ExistingEntry("1", "GitHub", hasOtp = true))
        assertEquals(1, p.skipped); assertEquals(0, p.matched); assertEquals(0, p.created)
    }

    @Test fun unmatchedAccountBecomesANewEntryInTheImportGroup() {
        val p = plan(listOf(acct()), ExistingEntry("1", "Other", hasOtp = false))
        assertEquals(
            listOf<AegisImportAction>(AegisImportAction.CreateEntry("GitHub (bob)", "2FA", acct())),
            p.actions,
        )
    }

    @Test fun newEntryTitlesFollowWhatIsPresent() {
        assertEquals("GitHub (bob)", AegisImportPlanner.newEntryTitle(acct()))
        assertEquals("GitHub", AegisImportPlanner.newEntryTitle(acct(name = "")))
        assertEquals("bob", AegisImportPlanner.newEntryTitle(acct(issuer = "")))
    }

    @Test fun noIssuerMatchesOnNameOnly() {
        val p = plan(listOf(acct(issuer = "")), ExistingEntry("1", "bob", hasOtp = false))
        assertEquals(1, p.matched)
    }

    @Test fun severalMatchesWithoutOtpAreAmbiguousAndLeftAlone() {
        val p = plan(listOf(acct()), ExistingEntry("1", "GitHub", false), ExistingEntry("2", "github (bob)", false))
        assertEquals(1, p.ambiguous); assertEquals(0, p.matched); assertEquals(0, p.created)
    }

    @Test fun severalMatchesWhereOneHasOtpIsSkipped() {
        val p = plan(listOf(acct()), ExistingEntry("1", "GitHub", false), ExistingEntry("2", "GitHub (bob)", true))
        assertEquals(1, p.skipped)
    }

    /**
     * Changed by importer-fixes (D16). Before: the second copy matched the entry the first one
     * had just created and was reported "skipped, already has OTP" (a false message: the OTP was
     * not there before the run). Now the first copy creates the entry and the second is
     * Ambiguous, so the owner is told about it. Nothing is created twice either way.
     */
    @Test fun duplicatesInsideOneFileDoNotCreateDuplicates() {
        val p = plan(listOf(acct(), acct()))
        assertEquals(1, p.created); assertEquals(1, p.ambiguous); assertEquals(0, p.skipped)
    }

    @Test fun reimportingTheSameFileCreatesNothingNew() {
        val accounts = listOf(acct(), acct("Google", "g@x.test"), acct("Bank", ""))
        val existing = mutableListOf(ExistingEntry("9", "Bank", hasOtp = false))
        val first = AegisImportPlanner.plan(accounts, existing)
        assertEquals(2, first.created); assertEquals(1, first.matched)

        // Apply the first plan to the vault, then import the same file again.
        for (action in first.actions) when (action) {
            is AegisImportAction.CreateEntry -> existing.add(ExistingEntry("n${existing.size}", action.title, hasOtp = true))
            is AegisImportAction.AddOtp -> {
                val i = existing.indexOfFirst { it.id == action.entryId }
                existing[i] = existing[i].copy(hasOtp = true)
            }
            else -> Unit
        }
        val second = AegisImportPlanner.plan(accounts, existing)
        assertEquals(0, second.created); assertEquals(0, second.matched); assertEquals(3, second.skipped)
    }

    // Size cap and input guards

    private fun padded(totalChars: Int): String {
        val head = export(entry())
        // Whitespace padding keeps it valid JSON, so only the size can cause the rejection.
        return head + " ".repeat(totalChars - head.length)
    }

    @Test fun acceptsAFileExactlyAtTheLimit() {
        assertTrue(AegisImport.parse(padded(AegisImport.MAX_IMPORT_BYTES)) is AegisParseResult.Ok)
    }

    @Test fun rejectsAStringOverTheLimitBeforeParsing() {
        assertEquals(
            AegisParseResult.Rejected(AegisRejection.TOO_LARGE),
            AegisImport.parse(padded(AegisImport.MAX_IMPORT_BYTES + 1)),
        )
    }

    @Test fun rejectsBytesOverTheLimit() {
        val bytes = padded(AegisImport.MAX_IMPORT_BYTES + 1).toByteArray(Charsets.UTF_8)
        assertEquals(AegisParseResult.Rejected(AegisRejection.TOO_LARGE), AegisImport.parse(bytes))
    }

    @Test fun byteLimitCountsBytesNotCharacters() {
        // Two-byte characters: half the limit in characters is the whole limit in bytes, plus one.
        val bytes = ByteArray(AegisImport.MAX_IMPORT_BYTES + 1) { 0x20 }
        assertEquals(AegisParseResult.Rejected(AegisRejection.TOO_LARGE), AegisImport.parse(bytes))
        assertTrue(AegisImport.parse(export(entry()).toByteArray(Charsets.UTF_8)) is AegisParseResult.Ok)
    }

    @Test fun streamIsReadOnlyUpToLimitPlusOneByte() {
        var served = 0L
        val endless = object : java.io.InputStream() {
            override fun read(): Int { served++; return 0x20 }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                java.util.Arrays.fill(b, off, off + len, 0x20.toByte()); served += len; return len
            }
        }
        assertEquals(AegisParseResult.Rejected(AegisRejection.TOO_LARGE), AegisImport.parseStream(endless))
        assertEquals((AegisImport.MAX_IMPORT_BYTES + 1).toLong(), served)
    }

    @Test fun streamParsesANormalFile() {
        val r = AegisImport.parseStream(export(entry()).byteInputStream())
        assertEquals(1, (r as AegisParseResult.Ok).accounts.size)
    }

    @Test fun toleratesAByteOrderMark() {
        assertTrue(AegisImport.parse("\uFEFF" + export(entry())) is AegisParseResult.Ok)
        assertTrue(AegisImport.parse(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + export(entry()).toByteArray()) is AegisParseResult.Ok)
    }
}
