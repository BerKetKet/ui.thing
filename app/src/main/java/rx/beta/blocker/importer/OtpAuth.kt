package rx.beta.blocker.importer

/**
 * Pure mapping from an [AegisAccount] to what the KeePassDX engine stores for an entry's OTP.
 *
 * The engine keeps an OTP as ONE protected custom field named `otp` holding an `otpauth://`
 * URI, plus the tag `OTP` (database/src/main/java/com/kunzisoft/keepass/otp/OtpEntryFields.kt:
 * `OTP_FIELD` line 44, `OTP_TAG` line 45, `buildOtpField` lines 434-442, `EntryInfo.setOtp`
 * lines 444-463). This file reproduces the engine's serialisation rules so the result can be
 * built and tested on the host. It does NOT import the engine (it needs the Android SDK), so
 * these rules are DUPLICATED here: if the engine changes, this file must change with it. The
 * round trip engine-parse then engine-rebuild was NOT run (no Android SDK in the author's
 * environment); the rules were read from source, see the citations on each part.
 */
const val OTP_FIELD_NAME = "otp"
const val OTP_TAG = "OTP"

/** What goes into the entry: a protected custom field, and the tag [OTP_TAG] on the entry. */
data class OtpFieldValue(val name: String, val value: String, val protected: Boolean) {
    /** The value holds the secret, so it never appears in logs or messages. */
    override fun toString() = "OtpFieldValue(name=$name, value=<redacted>, protected=$protected)"
}

object OtpAuth {

    // Engine defaults for a missing issuer/name: OtpModel.kt:131-132 (DEFAULT_NAME, DEFAULT_ISSUER)
    private const val DEFAULT_NAME = "OTP"
    private const val DEFAULT_ISSUER = "None"

    // Engine validity (OtpElement.kt:235-239): period 1..900, digits 4..18. Outside these the
    // engine does not fail, it silently substitutes a default, so the mapping refuses instead.
    private const val ENGINE_MIN_PERIOD = 1
    private const val ENGINE_MAX_PERIOD = 900
    private const val ENGINE_MIN_DIGITS = 4
    private const val ENGINE_MAX_DIGITS = 18

    /**
     * Engine `StringUtil.removeLineChars` (utils/StringUtil.kt:6-8). Note the regex character
     * class is `[\r|\n|\t|\u00A0]`, which also deletes the `|` character; reproduced on purpose.
     */
    private val LINE_CHARS = Regex("[\\r|\\n|\\t|\\u00A0]+")

    /**
     * A literal `%3A` in a name or issuer, any case (D14 extended). The engine decodes the path
     * and then splits it on ':' AND on the text "%3A" (OtpEntryFields.kt:181-190), so the text
     * would cut the name short or shift the issuer/name split just like a colon does.
     */
    private val PERCENT_3A = Regex("%3A", RegexOption.IGNORE_CASE)

    /**
     * The field to store, or null when the engine could not represent the account faithfully
     * (digits or period outside its limits, or an invalid base32 secret).
     */
    fun toOtpField(account: AegisAccount): OtpFieldValue? =
        toOtpAuthUri(account)?.let { OtpFieldValue(OTP_FIELD_NAME, it, protected = true) }

    /**
     * Same string the engine produces for a TOTP: `OtpEntryFields.buildOtpUri` (lines 246-286):
     *
     *     otpauth://totp/<issuer>%3A<name>?secret=<S>&period=<P>&digits=<D>&issuer=<issuer>&algorithm=<A>
     *
     * - `<issuer>`/`<name>`: line characters removed (`removeLineChars`, :288-290), then
     *   percent-encoded like Android's `Uri.encode` (UTF-8, everything except letters, digits
     *   and `_-!.~'()*`, upper-case hex). A blank one becomes "None" / "OTP" (OtpModel.kt:131-132).
     *   The `%3A` between them is literal (:274).
     * - `<S>`: base32 in the engine's canonical form, uppercase and without padding
     *   (`CodecUtil.encodeBase32` lines 86-105 applied to `decodeBase32`, lines 59-81), so a
     *   secret with stray trailing bits is normalised exactly as the engine would.
     * - `<A>`: `SHA1`, `SHA256` or `SHA512`, the enum name (TokenCalculator.kt:145-146).
     *
     * One deliberate difference (D14, extended 2026-12-08): the engine's parser decodes the path
     * and splits it on EVERY ':' and on the text "%3A" (OtpEntryFields.kt:181-190), so an issuer
     * or name containing ':' or a literal `%3A` (any case) would come back with the name cut
     * short. Both are therefore replaced by a space in the PATH only. The `issuer=` parameter,
     * which the parser prefers (:192-194), keeps the issuer exactly; only a colon or `%3A`
     * inside the NAME is lost.
     *
     * Contains the secret: treat the result as sensitive.
     */
    fun toOtpAuthUri(account: AegisAccount): String? {
        if (account.digits !in ENGINE_MIN_DIGITS..ENGINE_MAX_DIGITS) return null
        if (account.period !in ENGINE_MIN_PERIOD..ENGINE_MAX_PERIOD) return null
        val secret = canonicalBase32(account.secret) ?: return null

        val issuer = LINE_CHARS.replace(account.issuer, "").ifEmpty { DEFAULT_ISSUER }
        val name = LINE_CHARS.replace(account.name, "").ifEmpty { DEFAULT_NAME }
        val pathIssuer = uriEncode(forPath(issuer))
        val pathName = uriEncode(forPath(name))

        return "otpauth://totp/$pathIssuer%3A$pathName" +
            "?secret=${uriEncode(secret)}" +
            "&period=${account.period}" +
            "&digits=${account.digits}" +
            "&issuer=${uriEncode(issuer)}" +
            "&algorithm=${account.algorithm.name}"
    }

    /**
     * Text safe for the path part: every ':' and every `%3A` (any case) becomes one space. Done in
     * one pass over the already line-cleaned text; a replacement puts a space between its
     * neighbours, so it can never join two pieces into a new `%3A`.
     */
    private fun forPath(s: String): String = PERCENT_3A.replace(s.replace(':', ' '), " ")

    /** Android `Uri.encode(s)`: leaves letters, digits and `_-!.~'()*`; `%XX` (upper-case) per UTF-8 byte. */
    internal fun uriEncode(s: String): String {
        val sb = StringBuilder(s.length + 8)
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            if (cp < 128 && isUnreserved(cp.toChar())) {
                sb.append(cp.toChar())
            } else {
                for (b in String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)) {
                    val v = b.toInt() and 0xFF
                    sb.append('%').append(HEX[v shr 4]).append(HEX[v and 0x0F])
                }
            }
        }
        return sb.toString()
    }

    private fun isUnreserved(c: Char) =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "_-!.~'()*"

    private const val HEX = "0123456789ABCDEF"
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

    /** Normalizes with the import rules, then decode and re-encode as the engine does. Null if invalid. */
    internal fun canonicalBase32(raw: String): String? {
        val normalized = AegisImport.normalizeBase32(raw) ?: return null
        return encodeBase32(decodeBase32(normalized))
    }

    /** Same arithmetic as engine `CodecUtil.decodeBase32` (lines 59-81); input already validated. */
    internal fun decodeBase32(base32: String): ByteArray {
        val out = ByteArray(base32.length * 5 / 8)
        var buffer = 0
        var bitsLeft = 0
        var pos = 0
        for (c in base32) {
            buffer = ((buffer shl 5) or ALPHABET.indexOf(c)) and 0xFFF
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out[pos++] = (buffer shr (bitsLeft - 8)).toByte()
                bitsLeft -= 8
            }
        }
        return out
    }

    /** Same arithmetic as engine `CodecUtil.encodeBase32` (lines 86-105): uppercase, no padding. */
    internal fun encodeBase32(data: ByteArray): String {
        val sb = StringBuilder((data.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in data) {
            buffer = ((buffer shl 8) or (b.toInt() and 0xFF)) and 0xFFF
            bitsLeft += 8
            while (bitsLeft >= 5) {
                sb.append(ALPHABET[(buffer shr (bitsLeft - 5)) and 0x1F])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) sb.append(ALPHABET[(buffer shl (5 - bitsLeft)) and 0x1F])
        return sb.toString()
    }
}
