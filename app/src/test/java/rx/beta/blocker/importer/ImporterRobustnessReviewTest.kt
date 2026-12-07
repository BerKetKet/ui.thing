package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Random

/**
 * Adversarial inputs for the whole import path (MiniJson, AegisImport, planner, OtpAuth):
 * nothing may crash, hang, overflow the stack, or print a secret. All data is made up.
 */
class ImporterRobustnessReviewTest {

    private val secret = "MFRGGZDFMZTWQ2LK"   // made up, valid base32 (16 chars)

    private fun entry(type: String, name: String, issuer: String, secret: String = this.secret) =
        """{"type":"$type","uuid":"01234567-89ab-cdef-0123-456789abcdef","name":"$name","issuer":"$issuer","note":"","favorite":false,"icon":null,""" +
            """"info":{"secret":"$secret","algo":"SHA1","digits":6,"period":30}}"""

    private val export = """{"version":1,"header":{"slots":null,"params":null},"db":{"version":2,"entries":[""" +
        listOf(entry("totp", "alice", "Acme"), entry("hotp", "bob", "Hot"), entry("steam", "carol", "Steam"), entry("totp", "d\\u00e9j\\u00e0", "Caf\\u00e9")).joinToString(",") +
        """],"groups":[]}}"""

    private fun <T> within(limitMs: Long, what: String, block: () -> T): T {
        val t0 = System.nanoTime()
        val r = try { block() } catch (e: StackOverflowError) { fail("$what: StackOverflowError"); throw e }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("$what took $ms ms (limit $limitMs)", ms <= limitMs)
        return r
    }

    // Fuzzing

    @Test fun theBaselineExportParses() {
        val r = AegisImport.parse(export) as AegisParseResult.Ok
        assertEquals(2, r.accounts.size); assertEquals(2, r.ignored); assertEquals(0, r.failed)
    }

    @Test fun mutatedExportsNeverThrowAndEveryAcceptedAccountMapsToAValidUri() {
        val rnd = Random(20261207)
        val base = export.toByteArray(Charsets.UTF_8)
        val tokens = listOf("{", "}", "[", "]", "\"", "\\", ",", ":", "null", "true", "-", "e", "\\u0000", "\\ud800", "1e999", "99999999999999999999", "\u0000", "\uFEFF", "\u00e9", "\uD83D\uDE00")
            .map { it.toByteArray(Charsets.UTF_8) }
        val engineRegex = Regex("^otpauth://(totp|steam|hotp)/?(?:([^:?#]*): *)?([^:?#]*)\\?([^#]+)$")
        var ok = 0; var rejected = 0
        repeat(40_000) { iter ->
            var b = base.copyOf()
            repeat(1 + rnd.nextInt(4)) {
                if (b.isEmpty()) return@repeat
                val at = rnd.nextInt(b.size)
                b = when (rnd.nextInt(6)) {
                    0 -> b.also { it[at] = rnd.nextInt(256).toByte() }
                    1 -> b.copyOfRange(0, at) + b.copyOfRange(minOf(b.size, at + 1 + rnd.nextInt(30)), b.size)
                    2 -> b.copyOfRange(0, at) + b.copyOfRange(at, minOf(b.size, at + 1 + rnd.nextInt(60))) + b.copyOfRange(at, b.size)
                    3 -> b.copyOfRange(0, at) + tokens[rnd.nextInt(tokens.size)] + b.copyOfRange(at, b.size)
                    4 -> b.copyOfRange(0, at)
                    else -> b.also { it[at] = (it[at].toInt() xor (1 shl rnd.nextInt(8))).toByte() }
                }
            }
            val result = try { AegisImport.parse(b) } catch (t: Throwable) { fail("iteration $iter threw ${t.javaClass.name}"); return@repeat }
            when (result) {
                is AegisParseResult.Rejected -> rejected++
                is AegisParseResult.Ok -> {
                    ok++
                    for (a in result.accounts) {
                        val uri = OtpAuth.toOtpAuthUri(a)
                        assertNotNull("iteration $iter: accepted account cannot be mapped: $a", uri)
                        assertTrue("iteration $iter: engine regex rejects the URI", engineRegex.matches(uri!!))
                    }
                    assertEquals(result.accounts.size, AegisImportPlanner.plan(result.accounts, emptyList()).actions.size)
                }
            }
        }
        assertTrue("fuzz produced only $ok Ok and $rejected Rejected results", ok > 1_000 && rejected > 1_000)
    }

    // Pathological sizes and shapes

    @Test fun hugeAndDeepInputsAreRejectedQuicklyWithoutStackOverflow() {
        val mib5 = 5 * 1024 * 1024
        val cases = mapOf(
            "5 MiB of [" to "[".repeat(mib5),
            "1M nested objects" to "{\"a\":".repeat(1_000_000),
            "100k nested then closed" to "[".repeat(100_000) + "]".repeat(100_000),
            "5 MiB of quotes" to "\"".repeat(mib5),
            "5 MiB of backslashes" to "\"" + "\\".repeat(mib5 - 2) + "\"",
            "5 MiB of digits" to "1".repeat(mib5),
            "5 MiB of minus" to "-".repeat(mib5),
            "5 MiB of whitespace then {}" to " ".repeat(mib5 - 2) + "{}",
            "5 MiB single string" to "\"" + "a".repeat(mib5 - 2) + "\"",
        )
        for ((label, json) in cases) {
            val r = within(10_000, label) { AegisImport.parse(json) }
            assertTrue(label, r is AegisParseResult.Rejected)
        }
    }

    @Test fun wideInputsStayLinear() {
        val keys = "{\"db\":{\"entries\":[]},\"x\":{" + (0 until 150_000).joinToString(",") { "\"k$it\":$it" } + "}}"
        within(10_000, "150k keys") { assertTrue(AegisImport.parse(keys) is AegisParseResult.Ok) }
        val hotp = "{\"db\":{\"entries\":[" + (0 until 60_000).joinToString(",") { "{\"type\":\"hotp\"}" } + "]}}"
        val r = within(10_000, "60k ignored entries") { AegisImport.parse(hotp) as AegisParseResult.Ok }
        assertEquals(60_000, r.ignored)
    }

    @Test fun duplicateKeysCannotSmuggleInAnEncryptedOrPlainSwitch() {
        // last value wins in MiniJson; the check must look at the same value the parser used
        val r = AegisImport.parse("""{"db":{"entries":[]},"db":"AAAA"}""")
        assertEquals(AegisParseResult.Rejected(AegisRejection.ENCRYPTED), r)
        val r2 = AegisImport.parse("""{"db":"AAAA","db":{"entries":[]}}""")
        assertTrue(r2 is AegisParseResult.Ok)
    }

    @Test fun entriesOfTheWrongShapeCountAsFailedOrIgnoredNeverCrash() {
        val json = """{"db":{"entries":[1,"x",null,[],{},{"type":5},{"type":"totp"},{"type":"totp","name":"n","info":[]},{"type":"totp","name":"n","info":{"secret":5,"algo":"SHA1","digits":6,"period":30}},{"type":"totp","name":7,"issuer":null,"info":{}}]}}"""
        val r = AegisImport.parse(json) as AegisParseResult.Ok
        assertEquals(0, r.accounts.size)
        assertEquals(10, r.ignored + r.failed)
    }

    // Streams

    @Test fun aStreamThatDeliversOneByteAtATimeParses() {
        val bytes = export.toByteArray(Charsets.UTF_8)
        val slow = object : InputStream() {
            var i = 0
            override fun read(): Int = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
        }
        assertTrue(AegisImport.parseStream(slow) is AegisParseResult.Ok)
    }

    @Test fun aFailingStreamPropagatesItsExceptionInsteadOfHanging() {
        val broken = object : InputStream() { override fun read(): Int = throw IOException("disk gone") }
        try { AegisImport.parseStream(broken); fail("no exception") } catch (e: IOException) { assertEquals("disk gone", e.message) }
    }

    @Test fun anEmptyStreamIsNotJson() {
        assertEquals(AegisParseResult.Rejected(AegisRejection.NOT_JSON), AegisImport.parseStream(ByteArrayInputStream(ByteArray(0))))
    }

    // Secrets must not leak through toString or exception messages

    private fun assertNoSecret(label: String, text: String) =
        assertFalse("$label leaks the secret: $text", text.contains(secret, ignoreCase = true) || text.contains(secret.lowercase()))

    @Test fun noToStringOrExceptionMessageContainsTheSecret() {
        val ok = AegisImport.parse(export) as AegisParseResult.Ok
        assertNoSecret("Ok", ok.toString())
        for (a in ok.accounts) {
            assertNoSecret("AegisAccount", a.toString())
            assertNoSecret("AegisAccount.copy", a.copy(issuer = "x").toString())
            assertNoSecret("OtpFieldValue", OtpAuth.toOtpField(a)!!.toString())
            assertNoSecret("OtpFieldValue.copy", OtpAuth.toOtpField(a)!!.copy(name = "n").toString())
        }
        val plan = AegisImportPlanner.plan(ok.accounts, listOf(ExistingEntry("1", "Acme", false), ExistingEntry("2", "Caf\u00e9", true)))
        assertNoSecret("plan", plan.toString())
        for (a in plan.actions) assertNoSecret("action", a.toString())
        // truncated and corrupted copies of the export, which contain the secret in the broken text
        for (cut in listOf(40, 200, 330, export.length - 5)) {
            val broken = export.substring(0, cut)
            assertNoSecret("Rejected", AegisImport.parse(broken).toString())
            try { MiniJson.parse(broken); fail("parsed truncated input") } catch (e: JsonParseException) {
                assertNoSecret("JsonParseException.message", e.message ?: ""); assertNoSecret("JsonParseException.toString", e.toString())
                assertEquals(null, e.cause)
            }
        }
    }
}
