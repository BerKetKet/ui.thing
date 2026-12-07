package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.net.URLDecoder

class OtpAuthTest {

    private val rfcSecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
    private val rfcBytes = "12345678901234567890".toByteArray()

    /** Engine REGEX_OTP_AUTH, OtpEntryFields.kt:61-63. */
    private val engineRegex = Regex("^otpauth://(totp|steam|hotp)/?(?:([^:?#]*): *)?([^:?#]*)\\?([^#]+)$")

    private fun acct(
        issuer: String = "Example", name: String = "me@example.test", secret: String = rfcSecret,
        algo: AegisAlgorithm = AegisAlgorithm.SHA1, digits: Int = 6, period: Int = 30,
    ) = AegisAccount(issuer, name, secret, algo, digits, period)

    private fun uri(a: AegisAccount) = OtpAuth.toOtpAuthUri(a)!!

    // An independent reader, written differently from the production code (bit strings instead of
    // a rolling buffer, URLDecoder instead of the encoder's inverse), standing in for the engine's parser.
    private class Parsed(val authority: String, val pathIssuer: String, val pathName: String, val query: Map<String, String>)

    private fun readBack(uri: String): Parsed {
        val m = Regex("^otpauth://(totp)/([^:?#]*)%3A([^:?#]*)\\?([^#]+)$").matchEntire(uri)
            ?: throw AssertionError("not in the expected layout")
        val q = m.groupValues[4].split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        return Parsed(
            m.groupValues[1],
            URLDecoder.decode(m.groupValues[2].replace("+", "%2B"), "UTF-8"),
            URLDecoder.decode(m.groupValues[3].replace("+", "%2B"), "UTF-8"),
            q,
        )
    }

    private fun base32Bytes(s: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val bits = s.map { Integer.toBinaryString(alphabet.indexOf(it)).padStart(5, '0') }.joinToString("")
        return bits.chunked(8).filter { it.length == 8 }.map { it.toInt(2).toByte() }.toByteArray()
    }

    // Exact output

    @Test fun exactUriForTheRfcSample() {
        assertEquals(
            "otpauth://totp/Example%3Ame%40example.test?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ" +
                "&period=30&digits=6&issuer=Example&algorithm=SHA1",
            uri(acct()),
        )
    }

    @Test fun exactUriWithEscapingAndUnicode() {
        // Expected text produced independently with Python urllib.parse.quote(safe="_-!.~'()*").
        val a = acct(
            issuer = "Bank \"Prime\" \\ Co/Ltd", name = "\u00fcn\u00ef\u00a9ode \u2615 \ud83d\ude00",
            secret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA====",
            algo = AegisAlgorithm.SHA256, digits = 8, period = 60,
        )
        assertEquals(
            "otpauth://totp/Bank%20%22Prime%22%20%5C%20Co%2FLtd%3A%C3%BCn%C3%AF%C2%A9ode%20%E2%98%95%20%F0%9F%98%80" +
                "?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQGEZA&period=60&digits=8" +
                "&issuer=Bank%20%22Prime%22%20%5C%20Co%2FLtd&algorithm=SHA256",
            uri(a),
        )
    }

    @Test fun reservedCharactersAreEncodedInTheAccountName() {
        val u = uri(acct(name = "a+b&c=d#e?f%g"))
        assertTrue(u, u.startsWith("otpauth://totp/Example%3Aa%2Bb%26c%3Dd%23e%3Ff%25g?secret="))
        assertTrue(engineRegex.matches(u))
    }

    @Test fun uriEncodeMatchesAndroidUriEncodeForEveryPrintableAsciiCharacter() {
        // Expected text generated independently: Python quote(all printable ASCII, safe="_-!.~'()*").
        val all = (32..126).map { it.toChar() }.joinToString("")
        assertEquals(
            "%20!%22%23%24%25%26'()*%2B%2C-.%2F0123456789%3A%3B%3C%3D%3E%3F%40ABCDEFGHIJKLMNOPQRSTUVWXYZ%5B%5C%5D%5E_%60abcdefghijklmnopqrstuvwxyz%7B%7C%7D~",
            OtpAuth.uriEncode(all),
        )
        // The characters Android leaves alone, besides letters and digits.
        assertEquals("_-!.~'()*", OtpAuth.uriEncode("_-!.~'()*"))
    }

    @Test fun uriEncodeHandlesMultiByteAndLoneSurrogates() {
        assertEquals("%C3%BC%E2%98%95%F0%9F%98%80", OtpAuth.uriEncode("\u00fc\u2615\ud83d\ude00"))
        assertEquals("%3F", OtpAuth.uriEncode("\ud83d")) // UTF-8 encoder replacement, same as Android's getBytes
    }

    // Round trip of the four values the plan names

    @Test fun roundTripsSecretDigitsPeriodAndAlgorithm_overTheWholeGrid() {
        for (algo in AegisAlgorithm.values()) for (digits in 4..10) for (period in listOf(1, 15, 30, 60, 900)) {
            val p = readBack(uri(acct(algo = algo, digits = digits, period = period)))
            assertEquals("totp", p.authority)
            assertEquals(rfcSecret, p.query["secret"])
            assertEquals(rfcBytes.toList(), base32Bytes(p.query.getValue("secret")).toList())
            assertEquals(digits.toString(), p.query["digits"])
            assertEquals(period.toString(), p.query["period"])
            assertEquals(algo.name, p.query["algorithm"])
        }
    }

    @Test fun roundTripsIssuerAndNameIncludingUnicode() {
        val a = acct(issuer = "Bank \"Prime\" \\ Co/Ltd", name = "\u00fcn\u00ef\u00a9ode \u2615 \ud83d\ude00")
        val p = readBack(uri(a))
        assertEquals(a.issuer, p.pathIssuer); assertEquals(a.name, p.pathName)
        assertEquals(a.issuer, p.query["issuer"])
    }

    @Test fun parameterOrderIsSecretPeriodDigitsIssuerAlgorithm() {
        val keys = uri(acct()).substringAfter('?').split('&').map { it.substringBefore('=') }
        assertEquals(listOf("secret", "period", "digits", "issuer", "algorithm"), keys)
    }

    @Test fun everyProducedUriMatchesTheEnginesOwnRegex() {
        val sample = (32..126).map { it.toChar() }.joinToString("") + "\u00fc\u2615\ud83d\ude00\u00a0\t\r\n"
        for (c in sample) {
            val u = uri(acct(issuer = "I$c", name = "N$c"))
            assertTrue("char ${c.code}: $u", engineRegex.matches(u))
        }
        assertTrue(engineRegex.matches(uri(acct(issuer = "", name = ""))))
    }

    // Secret handling

    @Test fun secretIsWrittenInTheEnginesCanonicalForm() {
        // lowercase, spaces and padding are normalised; no padding is written
        assertEquals("JBSWY3DP", readBack(uri(acct(secret = "jbsw y3dp"))).query["secret"])
        assertEquals("MFRGG", readBack(uri(acct(secret = "MFRGG==="))).query["secret"])
        // "MB" has stray trailing bits; the engine decodes to one byte and re-encodes it as "MA"
        assertEquals("MA", readBack(uri(acct(secret = "MB"))).query["secret"])
        assertEquals("MA", readBack(uri(acct(secret = "MA"))).query["secret"])
    }

    @Test fun canonicalFormKeepsTheDecodedBytes() {
        for (len in listOf(2, 4, 5, 7, 8, 16, 32, 52)) {
            val secret = "ABCDEFGH".repeat(8).take(len)
            val canonical = OtpAuth.canonicalBase32(secret)!!
            assertEquals(base32Bytes(secret).toList(), base32Bytes(canonical).toList())
            assertEquals(canonical, OtpAuth.canonicalBase32(canonical)) // idempotent
        }
    }

    @Test fun encoderAndDecoderAgreeWithAnIndependentImplementationOnRandomBytes() {
        val rnd = java.util.Random(42)
        repeat(500) {
            val bytes = ByteArray(1 + rnd.nextInt(64)).also { rnd.nextBytes(it) }
            val encoded = OtpAuth.encodeBase32(bytes)
            assertEquals(bytes.toList(), OtpAuth.decodeBase32(encoded).toList())
            assertEquals(bytes.toList(), base32Bytes(encoded).toList())
            // Independent encoding through BigInteger bit arithmetic
            val bits = bytes.joinToString("") { Integer.toBinaryString((it.toInt() and 0xFF) + 0x100).substring(1) }
            val padded = bits.padEnd((bits.length + 4) / 5 * 5, '0')
            val expected = padded.chunked(5).map { "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"[BigInteger(it, 2).toInt()] }.joinToString("")
            assertEquals(expected, encoded)
        }
    }

    // Name and issuer rules

    @Test fun blankIssuerAndNameBecomeTheEngineDefaults() {
        val p = readBack(uri(acct(issuer = "", name = "")))
        assertEquals("None", p.pathIssuer); assertEquals("OTP", p.pathName)
        assertEquals("None", p.query["issuer"])
    }

    @Test fun lineCharactersAndThePipeAreRemovedLikeTheEngine() {
        val p = readBack(uri(acct(issuer = "A|B\t\r\n\u00a0C", name = "x|y")))
        assertEquals("ABC", p.pathIssuer); assertEquals("xy", p.pathName); assertEquals("ABC", p.query["issuer"])
        // cleaned to empty: default applies
        assertEquals("None", readBack(uri(acct(issuer = "|||"))).pathIssuer)
    }

    @Test fun colonsDoNotBreakTheEnginesPathSplit() {
        val p = readBack(uri(acct(issuer = "Foo: Bar", name = "a:b")))
        assertFalse(p.pathIssuer.contains(':')); assertFalse(p.pathName.contains(':'))
        assertEquals("a b", p.pathName)             // known loss: colon in the NAME
        assertEquals("Foo: Bar", p.query["issuer"]) // issuer survives through the parameter the engine prefers
        // The engine splits the decoded path on ':'; exactly one separator must remain.
        assertEquals(2, (p.pathIssuer + ":" + p.pathName).split(":").size)
    }

    // Refusals

    @Test fun refusesWhatTheEngineWouldSilentlyDegrade() {
        assertEquals(null, OtpAuth.toOtpAuthUri(acct(period = 0)))
        assertEquals(null, OtpAuth.toOtpAuthUri(acct(period = 901)))
        assertEquals(null, OtpAuth.toOtpAuthUri(acct(digits = 3)))
        assertEquals(null, OtpAuth.toOtpAuthUri(acct(digits = 19)))
        assertEquals(null, OtpAuth.toOtpAuthUri(acct(secret = "")))
        assertEquals(null, OtpAuth.toOtpAuthUri(acct(secret = "ABC")))        // length 3: engine regex rejects
        assertEquals(null, OtpAuth.toOtpAuthUri(acct(secret = "NOT*BASE32")))
        assertTrue(OtpAuth.toOtpAuthUri(acct(period = 900, digits = 18)) != null) // engine's own limits are allowed
    }

    @Test fun everyAccountTheParserAcceptsCanBeMapped() {
        // The two sets of limits must not drift apart: parser output is always mappable.
        for (digits in 4..10) for (period in listOf(1, 900)) for (len in listOf(2, 4, 5, 7, 8, 16)) {
            val json = """{"db":{"entries":[{"type":"totp","name":"n","issuer":"i","info":{"secret":"${"A".repeat(len)}","algo":"SHA1","digits":$digits,"period":$period}}]}}"""
            val a = (AegisImport.parse(json) as AegisParseResult.Ok).accounts.single()
            assertTrue(OtpAuth.toOtpAuthUri(a) != null)
        }
    }

    // Field shape

    @Test fun fieldIsAProtectedCustomFieldNamedOtp() {
        val f = OtpAuth.toOtpField(acct())!!
        assertEquals("otp", f.name); assertEquals("OTP", OTP_TAG)
        assertTrue(f.protected)
        assertEquals(uri(acct()), f.value)
    }

    @Test fun nothingPrintsTheSecret() {
        val f = OtpAuth.toOtpField(acct())!!
        assertFalse(f.toString().contains(rfcSecret))
        assertFalse(acct().toString().contains(rfcSecret))
    }
}
