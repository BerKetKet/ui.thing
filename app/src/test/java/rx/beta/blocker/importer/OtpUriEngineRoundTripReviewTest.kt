package rx.beta.blocker.importer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Random

/**
 * Review of [OtpAuth] against a MODEL of the engine's reader.
 *
 * The existing OtpAuthTest reads the URI back with URLDecoder, which cannot show what the engine
 * itself would conclude. [EngineModel] re-implements, line for line, the parts of
 * `OtpEntryFields.parseOTPUri` (database/.../otp/OtpEntryFields.kt:150-243, 410-419) that decide
 * issuer, name, secret, digits, period and algorithm: the `isOTPUri` regex on the raw string,
 * `removeSpaceChars`, Android `Uri` semantics (authority, decoded path, query parameters with
 * '+' as space), `validateAndGetNameInPath`, `split(":", "%3A")`, `removeLineChars`.
 * It is a model, not the engine: nothing here has run against the real Android `Uri`. The U1
 * tests below therefore prove "the importer's output is safe for the engine AS MODELLED here",
 * not "for the real engine".
 */
class OtpUriEngineRoundTripReviewTest {

    class EngineView(val issuer: String?, val name: String?, val secret: String?, val digits: Int?, val period: Int?, val algorithm: String?)

    private object EngineModel {
        private val engineRegex = Regex("^otpauth://(totp|steam|hotp)/?(?:([^:?#]*): *)?([^:?#]*)\\?([^#]+)$")
        private val lineChars = Regex("[\\r|\\n|\\t|\\u00A0]+")          // StringUtil.removeLineChars
        private val spaceChars = Regex("[\\r|\\n|\\t|\\s|\\u00A0]+")     // StringUtil.removeSpaceChars

        /** Android Uri.decode: %XX as UTF-8 bytes; '+' only becomes a space when [plusIsSpace]. */
        fun pctDecode(s: String, plusIsSpace: Boolean): String {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                val hex = if (c == '%' && i + 2 < s.length + 0) s.substring(i + 1, i + 3) else null
                if (hex != null && hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                    out.write(hex.toInt(16)); i += 3
                } else if (c == '+' && plusIsSpace) { out.write(' '.code); i++ }
                else { out.write(c.toString().toByteArray(Charsets.UTF_8)); i++ }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }

        /** null when the engine would not even recognise the string as an OTP URI. */
        fun read(raw: String): EngineView? {
            if (!engineRegex.matches(raw)) return null
            val s = raw.replace(spaceChars, "")
            val afterSlashes = s.substringAfter("://")
            val authEnd = afterSlashes.indexOfFirst { it == '/' || it == '?' || it == '#' }
            val rest = afterSlashes.substring(authEnd)
            val query = rest.substringAfter('?', "").substringBefore('#')
            val path = pctDecode(rest.substringBefore('?').substringBefore('#'), false)
            fun param(key: String): String? =
                query.split('&').firstOrNull { pctDecode(it.substringBefore('='), true) == key }
                    ?.let { pctDecode(it.substringAfter('=', ""), true) }

            var issuer: String? = null
            var name: String? = null
            val nameParam = if (path.startsWith("/")) path.substring(1).trim { it <= ' ' }.ifEmpty { null } else null
            if (!nameParam.isNullOrEmpty()) {
                val parts = nameParam.split(":", "%3A")
                if (parts.size > 1) { issuer = parts[0].replace(lineChars, ""); name = parts[1].replace(lineChars, "") }
                else name = nameParam.replace(lineChars, "")
            }
            param("issuer")?.takeIf { it.isNotEmpty() }?.let { issuer = it.replace(lineChars, "") }
            return EngineView(issuer, name, param("secret"), param("digits")?.toIntOrNull(), param("period")?.toIntOrNull(), param("algorithm"))
        }

        /** OtpElement.isValidBase32 + replaceBase32Chars (OtpElement.kt:249-278), CharArrayUtil.removeSpaceChars. */
        fun isValidBase32(secret: String): Boolean {
            var s = secret.map { it.uppercaseChar() }.filter { it != ' ' && it != '\n' && it != '\r' && it != '\t' && it != '\u00A0' }.joinToString("")
            while (s.length % 8 != 0) s += '='
            return s.isNotEmpty() &&
                Regex("^(?:[A-Z2-7]{8})*(?:[A-Z2-7]{2}=*|[A-Z2-7]{4}=*|[A-Z2-7]{5}=*|[A-Z2-7]{7}=*)?$").matches(s)
        }

        /** CodecUtil.decodeBase32 (CodecUtil.kt:59-81), written with a bit string. */
        fun decodeBase32(secret: String): List<Int> {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
            val clean = secret.filter { it != '=' }.map { it.uppercaseChar() }
            val bits = clean.joinToString("") { Integer.toBinaryString(alphabet.indexOf(it)).padStart(5, '0') }
            return bits.chunked(8).filter { it.length == 8 }.map { it.toInt(2) }
        }
    }

    private fun acct(
        issuer: String = "Acme", name: String = "bob@example.test", secret: String = "JBSWY3DPEHPK3PXP",
        algo: AegisAlgorithm = AegisAlgorithm.SHA1, digits: Int = 6, period: Int = 30,
    ) = AegisAccount(issuer, name, secret, algo, digits, period)

    private fun engineView(a: AegisAccount): EngineView =
        assertNotNull("engine would not recognise the URI", EngineModel.read(OtpAuth.toOtpAuthUri(a)!!)).let { EngineModel.read(OtpAuth.toOtpAuthUri(a)!!)!! }

    /** Importer cleaning that is documented: line chars and pipe removed, blank gives the engine default. */
    private fun cleaned(s: String, default: String) = s.replace(Regex("[\\r|\\n|\\t|\\u00A0]+"), "").ifEmpty { default }

    /**
     * The documented name change (D14 extended: ':' and a literal "%3A" of any case become a
     * space) plus the engine's own trailing trim.
     */
    private fun expectedEngineName(name: String) =
        cleaned(name, "OTP").replace(':', ' ').replace(Regex("%3A", RegexOption.IGNORE_CASE), " ").trimEnd { it <= ' ' }

    // Things that must keep working

    @Test fun engineReadsBackEveryFieldOverTheWholeGrid() {
        for (algo in AegisAlgorithm.values()) for (digits in 4..10) for (period in listOf(1, 30, 60, 900)) {
            val v = engineView(acct(algo = algo, digits = digits, period = period))
            assertEquals("JBSWY3DPEHPK3PXP", v.secret)
            assertEquals(digits, v.digits); assertEquals(period, v.period); assertEquals(algo.name, v.algorithm)
        }
    }

    @Test fun engineReadsBackAwkwardButSafeIssuersAndNames() {
        val awkward = listOf(
            "plain", "with space", "\u00fcn\u00ef\u00a9\u2615 \ud83d\ude00", "a/b?c#d", "q\"uote's", "100%", "%41", "%3a", "3A", "% 3A", "%", "a+b", "a&b=c",
            "x:y", "ends:", ":starts", "multi:colon:name", "tab\there", "pipe|here", "\u00a0nbsp", "'()*!~_-.",
            "100%3Adone", "a%3Ab", "%3A", "x%3A", "%3A%3A", "%%3A3A", "%3%3AA",
        )
        for (i in awkward) for (n in awkward) {
            val v = engineView(acct(issuer = i, name = n))
            assertEquals("issuer for ($i, $n)", cleaned(i, "None"), v.issuer)
            assertEquals("name for ($i, $n)", expectedEngineName(n), v.name)
        }
    }

    @Test fun everyAccountTheImporterAcceptsHasASecretTheEngineAcceptsAndDecodesTheSame() {
        val rnd = Random(7)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz234567 =\t\u00a0\u2003"
        var accepted = 0
        repeat(40_000) {
            val raw = String(CharArray(rnd.nextInt(45)) { alphabet[rnd.nextInt(alphabet.length)] })
            val normalized = AegisImport.normalizeBase32(raw) ?: return@repeat
            accepted++
            val uri = OtpAuth.toOtpAuthUri(acct(secret = raw))!!
            val v = EngineModel.read(uri)!!
            assertTrue("engine rejects the secret in $raw", EngineModel.isValidBase32(v.secret!!))
            // same bytes as the secret the importer validated (stray trailing bits are dropped by both)
            assertEquals(EngineModel.decodeBase32(normalized), EngineModel.decodeBase32(v.secret!!))
        }
        assertTrue("fuzz accepted only $accepted inputs, test is not exercising anything", accepted > 500)
    }

    @Test fun everyAsciiSecretTheEngineWouldAcceptIsAcceptedByTheImporter() {
        // Otherwise a good Aegis secret would be counted as "failed" for no reason.
        val rnd = Random(11)
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz234567 =\t\u00a0"
        var engineAccepted = 0
        repeat(60_000) {
            val raw = String(CharArray(rnd.nextInt(45)) { alphabet[rnd.nextInt(alphabet.length)] })
            if (!EngineModel.isValidBase32(raw)) return@repeat
            engineAccepted++
            assertNotNull("importer rejects what the engine accepts: '$raw'", AegisImport.normalizeBase32(raw))
        }
        assertTrue("fuzz hit only $engineAccepted engine-valid inputs", engineAccepted > 500)
    }

    // U1 (fixed): the engine splits the decoded path on "%3A" as well as ':'. D14 extended.

    @Test fun aNameContainingLiteralPercent3AIsNotCutShort() {
        // The "name" the engine reads is the importer's name with %3A turned into a space, never
        // a prefix of it: nothing after the %3A is lost.
        for (name in listOf("100%3Adone", "a%3Ab", "%3A", "x%3A", "100%3adone", "A%3aB")) {
            assertEquals("name '$name'", expectedEngineName(name), engineView(acct(name = name)).name)
        }
        assertEquals("100 done", engineView(acct(name = "100%3Adone")).name)
        assertEquals("100 done", engineView(acct(name = "100%3adone")).name)
    }

    @Test fun anIssuerContainingLiteralPercent3ADoesNotCorruptTheName() {
        for (issuer in listOf("x%3Ay", "%3A", "a%3A", "x%3ay", "%3a")) {
            assertEquals("issuer '$issuer'", "bob", engineView(acct(issuer = issuer, name = "bob")).name)
        }
    }

    @Test fun theIssuerParameterKeepsALiteralPercent3AUnchanged() {
        assertEquals("x%3Ay", engineView(acct(issuer = "x%3Ay", name = "bob")).issuer)
        assertEquals("x%3ay", engineView(acct(issuer = "x%3ay", name = "bob")).issuer)
    }

    @Test fun replacingPercent3ACanNeverCreateANewOne() {
        // "%%3A3A" and "%3%3AA" would contain "%3A" again if the replacement joined its neighbours.
        for (name in listOf("%%3A3A", "%3%3AA", "%%%3A3A3A")) {
            val uri = OtpAuth.toOtpAuthUri(acct(name = name))!!
            val path = uri.substringAfter("otpauth://totp/").substringBefore('?')
            // exactly one separator "%3A" in the path, the one between issuer and name
            assertEquals(path, 1, Regex("%3A", RegexOption.IGNORE_CASE).findAll(path).count())
        }
    }
}
