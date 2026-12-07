package rx.beta.blocker.engine

import java.util.Locale
import vault.ui.EntrySummary

/*
 * Pure rules for the entry-mapping code (D4, Phase 1 task 4, Phase 3 task 1, Phase 4 task 2).
 * No engine or Android imports, so everything here runs in host tests.
 */

private const val GROUP_SEPARATOR = " / "

/** A '/' with whitespace (or the end of the string) on both sides, so "TCP/IP" stays one title. */
private val SEPARATOR_SLASH = Regex("(?<=^|\\s)/(?=\\s|$)")

/** Titles of the groups below the root, outermost first, as the UI string. Empty list gives "". */
fun joinGroupPath(titles: List<String>): String = titles.joinToString(GROUP_SEPARATOR)

/** Inverse of [joinGroupPath] for typed text: parts are trimmed, empty ones dropped; empty list is the root. */
fun splitGroupPath(path: String): List<String> =
    path.split(SEPARATOR_SLASH).map { it.trim() }.filter { it.isNotEmpty() }

/** The group string an entry shows (D4): its path below the root, or the root's title at root level. */
fun groupLabel(pathBelowRoot: List<String>, rootTitle: String): String =
    if (pathBelowRoot.isEmpty()) rootTitle else joinGroupPath(pathBelowRoot)

/**
 * Which group a UI group string means, as titles below the root (empty list is the root).
 *
 * Blank or the root's title means the root. Otherwise an existing group whose label is exactly
 * [label] wins, which keeps a title containing " / " (or padded with spaces) pointing at the real
 * group. Only an unknown label is split into parts, some of which the caller may have to create.
 *
 * For an existing entry, call this only if the group string differs from the one it was shown
 * with; an unchanged string means "do not move".
 *
 * @param existingPaths the path below the root of every group an entry may be put in
 *   (Recycle Bin and Templates excluded by the caller).
 */
fun resolveGroupPath(label: String, rootTitle: String, existingPaths: List<List<String>>): List<String> {
    if (label.isBlank() || label.trim() == rootTitle.trim()) return emptyList()
    val split = splitGroupPath(label)
    val matches = existingPaths.filter { it.isNotEmpty() && joinGroupPath(it) == label }
    // ["A", "B"] and ["A / B"] look the same; prefer the genuinely nested one.
    return matches.firstOrNull { it == split } ?: matches.firstOrNull() ?: split
}

/** Case-insensitive by title, then by id, so the order never depends on how the vault was walked. */
fun sortEntries(entries: List<EntrySummary>): List<EntrySummary> =
    entries.sortedWith(
        compareBy<EntrySummary, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id },
    )

/** What the text in the Edit panel's TOTP field asks the engine to do. */
sealed interface TotpInput {
    /** Remove TOTP from the entry. */
    data object Clear : TotpInput

    /** Leave the stored OTP model untouched (keeps digits, period, algorithm, issuer). */
    data object KeepExisting : TotpInput

    /** An `otpauth://` URI for the engine to parse; the engine may still reject it. */
    data class OtpAuthUri(val uri: String) : TotpInput {
        override fun toString() = "OtpAuthUri(uri=<redacted>)"
    }

    /** A new base32 secret: uppercase, no whitespace, no padding. */
    data class Base32(val secret: String) : TotpInput {
        override fun toString() = "Base32(secret=<redacted>)"
    }

    /** [reason] is safe to show: it is one of a few fixed sentences and never quotes the input. */
    data class Invalid(val reason: String) : TotpInput
}

private const val OTPAUTH_PREFIX = "otpauth://"
private val BASE32_CHARS = Regex("[A-Za-z2-7]+")
private val VALID_BASE32_REMAINDERS = setOf(0, 2, 4, 5, 7)

/**
 * Phase 4 task 2, in the plan's order: blank, unchanged, URI, base32. "Unchanged" ignores
 * spaces, case and trailing `=` padding (D18).
 *
 * @param currentBase32 the entry's current secret, or null if it has no TOTP.
 */
fun classifyTotpInput(raw: String, currentBase32: String? = null): TotpInput {
    if (raw.isBlank()) return TotpInput.Clear
    val typed = comparable(raw)
    // A lone "=" is not "the same as" an empty secret, hence the emptiness check.
    if (currentBase32 != null && typed.isNotEmpty() && typed == comparable(currentBase32)) {
        return TotpInput.KeepExisting
    }

    // Case-sensitive on purpose: so is the engine's REGEX_OTP_AUTH (OtpEntryFields.kt).
    val trimmed = raw.trim()
    if (trimmed.startsWith(OTPAUTH_PREFIX)) return TotpInput.OtpAuthUri(trimmed)

    val secret = raw.filterNot { it.isWhitespace() }.trimEnd('=')
    return when {
        // Checked before uppercasing: some non-ASCII letters uppercase into A-Z.
        !BASE32_CHARS.matches(secret) ->
            TotpInput.Invalid("The secret may only contain the letters A-Z and the digits 2-7.")
        secret.length % 8 !in VALID_BASE32_REMAINDERS ->
            TotpInput.Invalid("The secret has an impossible length. Check for a missing or extra character.")
        else -> TotpInput.Base32(secret.uppercase(Locale.ROOT))
    }
}

private fun comparable(s: String) =
    s.filterNot { it.isWhitespace() }.trimEnd('=').uppercase(Locale.ROOT)
