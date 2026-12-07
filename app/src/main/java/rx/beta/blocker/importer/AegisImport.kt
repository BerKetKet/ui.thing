package rx.beta.blocker.importer

import java.io.InputStream
import java.util.Locale

/** Group that imported entries without a match are created in (D11 / Phase 4 task 4). */
const val AEGIS_IMPORT_GROUP = "2FA"

enum class AegisAlgorithm { SHA1, SHA256, SHA512 }

/**
 * One TOTP account from an Aegis export, validated but not yet turned into an engine `OtpModel`
 * (that needs `:database`, so the mapping lives with the engine code in Phase 4).
 * [secret] is normalized base32: uppercase, no spaces, no padding.
 */
data class AegisAccount(
    val issuer: String,
    val name: String,
    val secret: String,
    val algorithm: AegisAlgorithm,
    val digits: Int,
    val period: Int,
) {
    /** Never prints the secret, so an accidental log or exception message cannot leak it. */
    override fun toString() = "AegisAccount(issuer=$issuer, name=$name, secret=<redacted>)"
}

enum class AegisRejection { NOT_JSON, ENCRYPTED, UNSUPPORTED_FORMAT, TOO_LARGE }

sealed interface AegisParseResult {
    /**
     * @param ignored TOTP-unrelated entries that were skipped on purpose (hotp, steam, ...)
     * @param failed  `totp` entries that could not be used (bad secret, digits, algorithm, no label)
     */
    data class Ok(val accounts: List<AegisAccount>, val ignored: Int, val failed: Int) : AegisParseResult
    data class Rejected(val reason: AegisRejection) : AegisParseResult
}

/** Parser for the PLAIN Aegis JSON export only (D11). Encrypted exports are rejected. */
object AegisImport {

    /**
     * Largest import accepted, checked before any parsing. A real export of a few hundred
     * accounts is tens of KB; 5 MB leaves a wide margin and still bounds memory and time.
     */
    const val MAX_IMPORT_BYTES = 5 * 1024 * 1024

    /**
     * Reads at most [MAX_IMPORT_BYTES] + 1 bytes from [input] (it does not close it), so an
     * oversized file is rejected without being loaded whole. Use this from the file picker.
     */
    fun parseStream(input: InputStream): AegisParseResult {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(8192)
        while (buffer.size() <= MAX_IMPORT_BYTES) {
            val n = input.read(chunk, 0, minOf(chunk.size, MAX_IMPORT_BYTES + 1 - buffer.size()))
            if (n < 0) break
            buffer.write(chunk, 0, n)
        }
        return parse(buffer.toByteArray())
    }

    fun parse(bytes: ByteArray): AegisParseResult {
        if (bytes.size > MAX_IMPORT_BYTES) return AegisParseResult.Rejected(AegisRejection.TOO_LARGE)
        return parse(String(bytes, Charsets.UTF_8))
    }

    /** For a String the cap counts characters, which is never more than its UTF-8 byte size. */
    fun parse(json: String): AegisParseResult {
        if (json.length > MAX_IMPORT_BYTES) return AegisParseResult.Rejected(AegisRejection.TOO_LARGE)
        val text = json.removePrefix("\uFEFF") // some editors add a byte order mark
        val root = try { MiniJson.parse(text) } catch (e: JsonParseException) {
            return AegisParseResult.Rejected(AegisRejection.NOT_JSON)
        }
        val top = root as? Map<*, *> ?: return AegisParseResult.Rejected(AegisRejection.UNSUPPORTED_FORMAT)

        // Encrypted exports have header.slots set and `db` as a base64 string.
        val header = top["header"] as? Map<*, *>
        if (header != null && header["slots"] != null) return AegisParseResult.Rejected(AegisRejection.ENCRYPTED)
        val db = top["db"]
        if (db is String) return AegisParseResult.Rejected(AegisRejection.ENCRYPTED)

        val entries = (db as? Map<*, *>)?.get("entries") as? List<*>
            ?: return AegisParseResult.Rejected(AegisRejection.UNSUPPORTED_FORMAT)

        val accounts = ArrayList<AegisAccount>()
        var ignored = 0
        var failed = 0
        for (raw in entries) {
            val e = raw as? Map<*, *>
            if (e == null) { failed++; continue }
            val type = (e["type"] as? String)?.lowercase(Locale.ROOT)
            if (type != "totp") { ignored++; continue }
            val account = toAccount(e)
            if (account == null) failed++ else accounts.add(account)
        }
        return AegisParseResult.Ok(accounts, ignored, failed)
    }

    private fun toAccount(e: Map<*, *>): AegisAccount? {
        val issuer = (e["issuer"] as? String)?.trim().orEmpty()
        val name = (e["name"] as? String)?.trim().orEmpty()
        if (issuer.isEmpty() && name.isEmpty()) return null
        val info = e["info"] as? Map<*, *> ?: return null

        val secret = normalizeBase32(info["secret"] as? String ?: return null) ?: return null
        // Required, never guessed: a wrong default would silently produce wrong codes.
        val algorithm = when ((info["algo"] as? String)?.uppercase(Locale.ROOT)) {
            "SHA1" -> AegisAlgorithm.SHA1
            "SHA256" -> AegisAlgorithm.SHA256
            "SHA512" -> AegisAlgorithm.SHA512
            else -> return null
        }
        val digits = (info["digits"] as? Long)?.takeIf { it in MIN_DIGITS..MAX_DIGITS }?.toInt() ?: return null
        val period = (info["period"] as? Long)?.takeIf { it in MIN_PERIOD..MAX_PERIOD }?.toInt() ?: return null
        return AegisAccount(issuer, name, secret, algorithm, digits, period)
    }

    // Limits an imported account must satisfy. They are the intersection of what Aegis can export
    // and what the KeePassDX engine can use; outside them the engine silently falls back to a
    // default (period 30) or ends up with no secret, which would produce wrong codes without
    // any error. Sources:
    //  - Aegis digits 1..10: OtpInfo.java:95-97 (31-bit truncation); engine digits 4..18:
    //    database/.../otp/OtpElement.kt:238-239 (isValidDigits, :251)
    //  - engine period 1..900: OtpElement.kt:235-236 (isValidPeriod, :247); on violation the URI
    //    parser swallows the exception and keeps 30 s (OtpEntryFields.kt:227-234)
    internal const val MIN_DIGITS = 4
    internal const val MAX_DIGITS = 10
    internal const val MIN_PERIOD = 1
    internal const val MAX_PERIOD = 900

    /**
     * Normalizes a base32 secret exactly as strictly as the engine accepts it, or returns null.
     * Whitespace and lowercase are tolerated and '=' padding only at the end (engine regex,
     * OtpElement.kt:255-260, replaceBase32Chars :270-279). The engine regex also only allows
     * lengths whose remainder modulo 8 is 0, 2, 4, 5 or 7 (a 5-byte group never ends after
     * 1, 3 or 6 characters). An invalid secret inside an otpauth URI is only logged by the
     * engine (OtpEntryFields.kt:197-203), leaving an entry without a secret, so it is rejected here.
     *
     * ASCII only: `String.uppercase()` maps some non-ASCII letters to ASCII ones (U+017F to S,
     * U+0131 to I, U+00DF to SS), which would turn a non-base32 character into a valid one and
     * silently change the key. Only a-z is upper-cased; anything else non-ASCII stays and fails.
     */
    internal fun normalizeBase32(raw: String): String? {
        val sb = StringBuilder(raw.length)
        for (c in raw) {
            when {
                c.isWhitespace() -> Unit
                c in 'a'..'z' -> sb.append(c - ('a' - 'A'))
                else -> sb.append(c)
            }
        }
        var end = sb.length
        while (end > 0 && sb[end - 1] == '=') end--
        val s = sb.substring(0, end)
        if (s.isEmpty()) return null
        if (!s.all { it in 'A'..'Z' || it in '2'..'7' }) return null
        if (s.length % 8 !in VALID_BASE32_REMAINDERS) return null
        return s
    }

    private val VALID_BASE32_REMAINDERS = setOf(0, 2, 4, 5, 7)
}

/**
 * An entry already in the vault, as the matcher needs to see it. Recycle Bin/Templates excluded
 * by the caller. [hasOtp] must mean "the engine reads an OTP from this entry": build it with
 * [fromFieldNames] (or [OtpPresence.hasOtp]) from the entry's custom field names, not by looking
 * at the `otp` field alone (H1).
 */
data class ExistingEntry(val id: String, val title: String, val hasOtp: Boolean) {
    companion object {
        /** [hasOtp] is derived from every OTP form the engine reads, see [OtpPresence]. */
        fun fromFieldNames(id: String, title: String, fieldNames: Iterable<String>) =
            ExistingEntry(id, title, OtpPresence.hasOtp(fieldNames))
    }
}

sealed interface AegisImportAction {
    val account: AegisAccount

    /** Existing entry without OTP: attach this account's OTP to it. */
    data class AddOtp(val entryId: String, override val account: AegisAccount) : AegisImportAction

    /** No match: create a new entry (empty password) in [group]. */
    data class CreateEntry(val title: String, val group: String, override val account: AegisAccount) : AegisImportAction

    /** Matched an entry that had OTP before this run: leave it alone. */
    data class SkippedHasOtp(override val account: AegisAccount) : AegisImportAction

    /**
     * Cannot tell which entry this account belongs to (several candidate entries, or another
     * account of the same run matches the same entry): do nothing rather than guess (D16).
     */
    data class Ambiguous(override val account: AegisAccount) : AegisImportAction
}

data class AegisImportPlan(val actions: List<AegisImportAction>) {
    val matched get() = actions.count { it is AegisImportAction.AddOtp }
    val created get() = actions.count { it is AegisImportAction.CreateEntry }
    val skipped get() = actions.count { it is AegisImportAction.SkippedHasOtp }
    val ambiguous get() = actions.count { it is AegisImportAction.Ambiguous }
}

object AegisImportPlanner {

    /** Title for a newly created entry: `issuer (name)`, or whichever of the two is present. */
    fun newEntryTitle(a: AegisAccount): String = when {
        a.issuer.isNotEmpty() && a.name.isNotEmpty() -> "${a.issuer} (${a.name})"
        a.issuer.isNotEmpty() -> a.issuer
        else -> a.name
    }

    /**
     * Conservative matching (Phase 4 task 4): an existing entry matches only if its title equals,
     * case-insensitively, `issuer`, `issuer (name)` or `issuer: name` (just `name` when there is
     * no issuer). A matched entry gets the OTP only if it had none before the run.
     *
     * Rules (D16):
     *  - a match with an entry that had OTP BEFORE the run: [AegisImportAction.SkippedHasOtp]. A
     *    skip is never caused by this run's own actions;
     *  - no match at all: [AegisImportAction.CreateEntry];
     *  - exactly one entry without OTP matches and no other account of the run matches it:
     *    [AegisImportAction.AddOtp];
     *  - otherwise [AegisImportAction.Ambiguous]: several candidate entries, or the entry is also
     *    matched by another account of the same file (all of those accounts are ambiguous, none
     *    is attached), or the account matches an entry that an earlier account of this run is
     *    creating (the account that creates it keeps its CreateEntry).
     *
     * Importing the same file twice therefore creates and attaches nothing the second time.
     *
     * Runs in time linear in accounts + existing entries: titles are indexed once in a map.
     */
    fun plan(accounts: List<AegisAccount>, existing: List<ExistingEntry>): AegisImportPlan {
        // normalized title -> indices into [existing]
        val byTitle = HashMap<String, MutableList<Int>>(existing.size * 2)
        existing.forEachIndexed { i, e -> byTitle.getOrPut(norm(e.title)) { ArrayList(1) }.add(i) }

        // Pass 1: classify each account against the vault as it was before the run, plus the
        // titles this run creates for earlier accounts.
        val createdTitles = HashSet<String>()
        val claims = IntArray(existing.size) // how many accounts match each existing entry
        val rows = ArrayList<Row>(accounts.size)
        for (a in accounts) {
            val candidates = candidateTitles(a)
            val hits = ArrayList<Int>(2)
            for (c in candidates) byTitle[c]?.let { hits.addAll(it) }
            hits.sort()
            if (hits.any { existing[it].hasOtp }) {
                rows.add(Row(a, Kind.SKIP, hits, false))
                continue
            }
            val matchesCreated = candidates.any { it in createdTitles }
            if (hits.isEmpty() && !matchesCreated) {
                createdTitles.add(norm(newEntryTitle(a)))
                rows.add(Row(a, Kind.CREATE, hits, false))
            } else {
                for (h in hits) claims[h]++
                rows.add(Row(a, Kind.CLAIM, hits, matchesCreated))
            }
        }

        // Pass 2: an entry is attached only when exactly one account claims it.
        val actions = ArrayList<AegisImportAction>(accounts.size)
        for (r in rows) {
            actions.add(
                when (r.kind) {
                    Kind.SKIP -> AegisImportAction.SkippedHasOtp(r.account)
                    Kind.CREATE -> AegisImportAction.CreateEntry(newEntryTitle(r.account), AEGIS_IMPORT_GROUP, r.account)
                    Kind.CLAIM -> {
                        val only = r.hits.singleOrNull()
                        if (!r.matchesCreated && only != null && claims[only] == 1) {
                            AegisImportAction.AddOtp(existing[only].id, r.account)
                        } else {
                            AegisImportAction.Ambiguous(r.account)
                        }
                    }
                },
            )
        }
        return AegisImportPlan(actions)
    }

    private enum class Kind { SKIP, CREATE, CLAIM }

    private class Row(val account: AegisAccount, val kind: Kind, val hits: List<Int>, val matchesCreated: Boolean)

    private fun norm(s: String) = s.trim().lowercase(Locale.ROOT)

    private fun candidateTitles(a: AegisAccount): Set<String> {
        if (a.issuer.isEmpty()) return setOf(norm(a.name))
        val set = linkedSetOf(norm(a.issuer))
        if (a.name.isNotEmpty()) {
            set.add(norm("${a.issuer} (${a.name})"))
            set.add(norm("${a.issuer}: ${a.name}"))
        }
        return set
    }
}
