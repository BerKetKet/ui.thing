package rx.beta.blocker.autofill

/**
 * Phase 6B (D25): what the autofilled screen is. Built by the Android layer from the
 * AssistStructure: the package of the activity that owns the screen, and, for a web
 * page inside a browser, the first non-blank web domain and its scheme.
 *
 * Pure data: no Android imports, so all matching logic runs in host JUnit tests.
 *
 * - [webDomain] not blank means a WEB target (a page in Chrome or another browser);
 *   [packageName] is then the browser's package and is deliberately ignored for
 *   matching (D25: matching by host, never by which browser it is).
 * - [webDomain] blank and [packageName] not blank means an APP target: only an entry
 *   whose URL is exactly `androidapp://<package>` matches.
 * - Both blank: nothing to match; the caller answers "no dataset".
 */
data class FillTarget(
    val packageName: String?,
    val webDomain: String?,
    val webScheme: String?,
)

/**
 * A vault entry as the matcher sees it: nothing but the URL, plus what a fill needs.
 * The Android layer builds these from the engine (title and username are shown in the
 * dataset presentation; the password is fetched only when a dataset is actually
 * applied, and never lives here). `url` is the entry's stored URL, which may be an
 * `https://host` web URL, an `androidapp://package` app URL, junk, or empty.
 */
data class UrlEntry(
    val id: String,
    val title: String,
    val username: String,
    val url: String,
)

/**
 * Phase 6B (D25): strict matching between a fill target and an entry URL.
 *
 * The one rule that trumps everything: a wrong match here sends a password to the
 * wrong site, so when in doubt, no match. Look-alikes must fail (`evilexample.com`,
 * `example.com.evil.com`, `notexample.com`), the direction never flips (an entry for
 * `login.example.com` does not match the page `example.com`), and only `https` is
 * trusted on the web, except `localhost` over `http` (a developer's local server).
 *
 * All host parsing is done by hand (no `java.net.URI`): entry URLs come straight from
 * a password database and can be anything, and URI throws on odd input. This parser is
 * total: any junk yields null and no match, never an exception.
 */
object EntryMatcher {

    /** The first of these characters ends the authority part of a URL. */
    private val hostDelimiters = charArrayOf('/', '?', '#')

    /** An `androidapp://` URL prefix, KeePassXC's convention for app credentials. */
    private const val ANDROIDAPP_PREFIX = "androidapp://"

    /** The exact rule count from D25, kept for the report and tests. */
    const val MAX_DATASETS = 20

    /** True when [entryUrl] is the right login for [target], per D25. Never loose. */
    fun matches(target: FillTarget, entryUrl: String): Boolean {
        val host = parseHost(entryUrl) ?: return false
        if (target.webDomain.isNullOrBlank()) {
            // APP target: only an exact androidapp://<package> URL matches.
            if (target.packageName.isNullOrBlank()) return false
            return isAndroidAppUrl(entryUrl, target.packageName)
        }
        // WEB target: an androidapp entry never matches, whatever its tail.
        if (isAndroidAppUrlPrefix(entryUrl)) return false
        // D25: https only, and fail closed. A browser that reports no scheme gets no fill;
        // if a browser you use needs it, relax this knowingly, not by default.
        val scheme = target.webScheme?.trim()?.lowercase() ?: return false
        val domain = stripWww(target.webDomain.trim().lowercase())
        if (domain.isBlank()) return false
        // https only, except the page itself is localhost over http (a developer's
        // local server; D25's one exception). The exception is about the PAGE, so
        // http is refused for every other page whatever the entry says.
        if (scheme != "https" && !(scheme == "http" && domain == "localhost")) {
            return false
        }
        return hostMatches(domain, host)
    }

    /**
     * The entries that match [target], in a stable order: title (case-insensitive)
     * then id, capped at [MAX_DATASETS] (the framework's dataset guideline).
     */
    fun pickMatches(target: FillTarget, entries: List<UrlEntry>): List<UrlEntry> =
        entries
            .filter { matches(target, it.url) }
            .sortedWith(
                compareBy<UrlEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.title }
                    .thenBy { it.id },
            )
            .take(MAX_DATASETS)

    /**
     * Phase 6C: [pickMatches]'s order with the [preferredId] entry moved to the front,
     * so the second page of a login flow offers the entry chosen on the first page
     * first. The preferred entry is only PROMOTED when it is already among the
     * matches: no entry is added, none is removed, no duplicates appear, and a null
     * or unknown preferredId leaves the list exactly as it was.
     */
    fun orderWithPreferred(matches: List<UrlEntry>, preferredId: String?): List<UrlEntry> {
        if (preferredId == null) return matches
        val preferred = matches.firstOrNull { it.id == preferredId } ?: return matches
        return listOf(preferred) + matches.filterNot { it.id == preferredId }
    }

    // --- host parsing, by hand ---

    /**
     * Extract the host from an entry URL, normalized (lowercase, no port, no userinfo,
     * no path, no leading `www.`), or null when it cannot be parsed at all.
     *
     * Steps (D25 rule 2):
     * 1. Strip one scheme: `https://`, `http://`, or none.
     * 2. Strip any userinfo: everything up to the LAST `@` before the first
     *    `/`, `?` or `#` — so `https://example.com@evil.com/` is `evil.com`.
     * 3. Strip path, query and fragment.
     * 4. Strip the port.
     * 5. Lowercase, and strip one leading `www.`.
     */
    private fun parseHost(rawUrl: String): String? {
        val url = rawUrl.trim()
        if (url.isEmpty()) return null
        var rest = url
        val schemeEnd = rest.indexOf("://")
        if (schemeEnd >= 0) {
            val scheme = rest.substring(0, schemeEnd).lowercase()
            if (scheme != "https" && scheme != "http" && scheme != "androidapp") {
                // otpauth:, ftp:, mailto:, junk: never a web or app host.
                return null
            }
            rest = rest.substring(schemeEnd + 3)
        }
        // Cut at the first '/', '?', '#'.
        val hostEnd = indexOfFirst(rest)
        val authority = if (hostEnd >= 0) rest.substring(0, hostEnd) else rest
        if (authority.isEmpty()) return null
        // Strip userinfo up to the LAST '@'.
        val at = authority.lastIndexOf('@')
        val hostPort = if (at >= 0) authority.substring(at + 1) else authority
        if (hostPort.isEmpty()) return null
        // Strip the port.
        val colon = hostPort.lastIndexOf(':')
        val host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
        if (host.isEmpty()) return null
        val lower = host.lowercase()
        // Strip one leading "www." from BOTH sides happens in the comparison, but
        // normalizing here too keeps hostMatches single-minded.
        return stripWww(lower)
    }

    /** True when the URL starts with the androidapp scheme. */
    private fun isAndroidAppUrlPrefix(url: String): Boolean =
        url.trim().lowercase().startsWith(ANDROIDAPP_PREFIX)

    /** True when the entry URL is exactly `androidapp://<package>` (trailing slash tolerated). */
    private fun isAndroidAppUrl(url: String, packageName: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith(ANDROIDAPP_PREFIX)) return false
        var rest = trimmed.substring(ANDROIDAPP_PREFIX.length)
        if (rest.endsWith("/")) rest = rest.dropLast(1)
        // Case-SENSITIVE on the package: package names are case-sensitive on Android.
        return rest == packageName
    }

    /**
     * Host equality, subdomain direction only: the page host equals the entry host, or
     * ends with `.` + entry host (the page is a subdomain of the entry). Never the
     * other direction, never a plain `endsWith` without the dot.
     */
    private fun hostMatches(domain: String, entryHost: String): Boolean {
        val page = stripWww(domain.lowercase())
        if (page == entryHost) return true
        return page.endsWith(".$entryHost")
    }

    /** Lowercase and strip one leading `www.` from one side of the comparison. */
    private fun stripWww(host: String): String =
        if (host.startsWith("www.")) host.drop(4) else host

    private fun indexOfFirst(s: String): Int {
        var best = -1
        for (c in hostDelimiters) {
            val i = s.indexOf(c)
            if (i >= 0 && (best < 0 || i < best)) best = i
        }
        return best
    }
}
