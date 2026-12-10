package rx.beta.blocker.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6B (D25): the matching rules, host JUnit. Every look-alike, direction and
 * scheme case from the card, plus the cap.
 */
class EntryMatcherTest {

    private fun web(domain: String, scheme: String? = "https") =
        FillTarget(packageName = "com.android.chrome", webDomain = domain, webScheme = scheme)

    private fun app(pkg: String) =
        FillTarget(packageName = pkg, webDomain = null, webScheme = null)

    private fun entry(url: String, title: String = "T", id: String = url) =
        UrlEntry(id = id, title = title, username = "u", url = url)

    // --- web: the happy path ---

    @Test fun exactHostMatches() {
        assertTrue(EntryMatcher.matches(web("example.com"), "https://example.com"))
        assertTrue(EntryMatcher.matches(web("example.com"), "https://example.com/"))
        assertTrue(EntryMatcher.matches(web("example.com"), "https://example.com/login?x=1#frag"))
    }

    @Test fun wwwStrippedOnEitherSide() {
        assertTrue(EntryMatcher.matches(web("www.example.com"), "https://example.com"))
        assertTrue(EntryMatcher.matches(web("example.com"), "https://www.example.com"))
        assertTrue(EntryMatcher.matches(web("www.example.com"), "https://www.example.com"))
        // www2 is NOT www, so it is not stripped — but www2.example.com is still a real
        // subdomain of example.com, so as a PAGE it matches the entry by the subdomain
        // rule (that is the point of D25: strip nothing that is not exactly "www.").
        assertTrue(EntryMatcher.matches(web("www2.example.com"), "https://example.com"))
        // And the reverse direction still refuses: an entry for www2.example.com
        // never matches the bare page example.com.
        assertFalse(EntryMatcher.matches(web("example.com"), "https://www2.example.com"))
    }

    @Test fun subdomainMatchesInOneDirectionOnly() {
        // The page is a subdomain of the entry: allowed.
        assertTrue(EntryMatcher.matches(web("login.example.com"), "https://example.com"))
        // The entry is for a subdomain and the page is the parent: refused.
        assertFalse(EntryMatcher.matches(web("example.com"), "https://login.example.com"))
    }

    @Test fun lookAlikesNeverMatch() {
        // The entry is a look-alike of the page: refused by the direction rule.
        val page = web("example.com")
        assertFalse(EntryMatcher.matches(page, "https://evilexample.com"))
        assertFalse(EntryMatcher.matches(page, "https://example.com.evil.com"))
        assertFalse(EntryMatcher.matches(page, "https://notexample.com"))
        assertFalse(EntryMatcher.matches(page, "https://example.com.evil.com/"))
        assertFalse(EntryMatcher.matches(page, "https://xevilexample.com"))
    }

    @Test fun lookAlikePagesNeverMatchTheRealEntry() {
        // The PAGE is the look-alike and the vault holds the real host: this is the
        // actual phishing direction, and the dot in ".entryHost" is what stops it.
        // A plain endsWith would match notexample.com against example.com.
        val entry = "https://example.com"
        assertFalse(EntryMatcher.matches(web("notexample.com"), entry))
        assertFalse(EntryMatcher.matches(web("evilexample.com"), entry))
        assertFalse(EntryMatcher.matches(web("example.com.evil.com"), entry))
        assertFalse(EntryMatcher.matches(web("www.notexample.com"), entry))
        // But the real subdomain still matches.
        assertTrue(EntryMatcher.matches(web("login.example.com"), entry))
    }

    @Test fun schemeRules() {
        assertTrue(EntryMatcher.matches(web("example.com", "https"), "https://example.com"))
        // http refused for a normal page, whatever the entry.
        assertFalse(EntryMatcher.matches(web("example.com", "http"), "http://example.com"))
        assertFalse(EntryMatcher.matches(web("example.com", "http"), "https://example.com"))
        // localhost over http is the one exception.
        assertTrue(EntryMatcher.matches(web("localhost", "http"), "http://localhost:8080/app"))
        assertTrue(EntryMatcher.matches(web("localhost", "https"), "https://localhost"))
        // A page that is NOT localhost over http never matches, even an entry that says localhost.
        assertFalse(EntryMatcher.matches(web("example.com", "http"), "http://localhost"))
    }

    @Test fun schemeCaseInsensitive() {
        assertTrue(EntryMatcher.matches(web("Example.COM", "HTTPS"), "https://example.com"))
        assertTrue(EntryMatcher.matches(web("example.com", "https"), "HTTPS://EXAMPLE.COM/LOGIN"))
    }

    @Test fun userinfoStrippedBeforeFirstDelimiter() {
        // The host is evil.com: the LAST @ before the first delimiter wins.
        assertTrue(EntryMatcher.matches(web("evil.com"), "https://example.com@evil.com/"))
        assertFalse(EntryMatcher.matches(web("example.com"), "https://example.com@evil.com/"))
        // A userinfo with an encoded @ in it still works: authority cuts at the last @.
        assertTrue(EntryMatcher.matches(web("host.test"), "https://user:pass%40x@host.test/path"))
        // Userinfo is not part of the identity: the host after the last @ decides, so
        // these match the page whose host they really are.
        assertTrue(EntryMatcher.matches(web("pass.com"), "https://user:pass@pass.com"))
        assertTrue(EntryMatcher.matches(web("user.com"), "https://user@user.com"))
        // But the page's own domain is never taken from an entry's userinfo.
        assertFalse(EntryMatcher.matches(web("pass.com"), "https://user:pass.com@other.test"))
    }

    @Test fun portsAndPaths() {
        assertTrue(EntryMatcher.matches(web("example.com"), "https://example.com:443/x"))
        // A page on a nonstandard port still matches: the port is not part of the identity.
        assertTrue(EntryMatcher.matches(web("example.com"), "https://example.com:8443/x"))
        assertFalse(EntryMatcher.matches(web("example.com:8443"), "https://evil.com"))
    }

    @Test fun blankAndGarbageEntryUrlsNeverMatch() {
        val page = web("example.com")
        for (url in listOf("", "   ", "not a url", ":::", "https://", "http://", "ftp://x.test", "otpauth://totp/secret", "mailto:a@b.test", "https://user@")) {
            assertFalse(url, EntryMatcher.matches(page, url))
        }
    }

    // --- app targets ---

    @Test fun appTargetExactPackageOnly() {
        val target = app("net.koofr.android.app")
        assertTrue(EntryMatcher.matches(target, "androidapp://net.koofr.android.app"))
        assertTrue(EntryMatcher.matches(target, "androidapp://net.koofr.android.app/"))
        assertFalse(EntryMatcher.matches(target, "androidapp://net.koofr.android.other"))
        assertFalse(EntryMatcher.matches(target, "androidapp://com.other.app"))
        assertFalse(EntryMatcher.matches(target, "https://net.koofr.android.app"))
        assertFalse(EntryMatcher.matches(target, "net.koofr.android.app"))
    }

    @Test fun appTargetPackageIsCaseSensitive() {
        assertFalse(EntryMatcher.matches(app("Net.Koofr.Android.App"), "androidapp://net.koofr.android.app"))
        assertTrue(EntryMatcher.matches(app("Net.Koofr.Android.App"), "androidapp://Net.Koofr.Android.App"))
    }

    @Test fun webEntryNeverMatchesAppTarget() {
        assertFalse(EntryMatcher.matches(app("net.koofr.android.app"), "https://net.koofr.android.app"))
    }

    @Test fun androidAppEntryNeverMatchesWebTarget() {
        assertFalse(EntryMatcher.matches(web("net.koofr.android.app"), "androidapp://net.koofr.android.app"))
    }

    @Test fun emptyTargetNeverMatches() {
        val nothing = FillTarget(packageName = null, webDomain = null, webScheme = null)
        assertFalse(EntryMatcher.matches(nothing, "https://example.com"))
        assertFalse(EntryMatcher.matches(nothing, "androidapp://x.y.z"))
    }

    // --- pickMatches: sorting and the cap ---

    @Test fun pickMatchesSortsByTitleThenId() {
        val target = web("example.com")
        val entries = listOf(
            entry("https://example.com", title = "Zeta", id = "1"),
            entry("https://example.com", title = "alpha", id = "2"),
            entry("https://example.com", title = "alpha", id = "10"),
            entry("https://example.com", title = "Beta", id = "3"),
            entry("https://evil.com", title = "AAA must not match", id = "4"),
        )
        val picked = EntryMatcher.pickMatches(target, entries)
        // Ids are strings, so the tiebreak is lexicographic ("10" before "2"), exactly
        // like the repository's own sortEntries.
        assertEquals(listOf("10", "2", "3", "1"), picked.map { it.id })
    }

    @Test fun pickMatchesCapsAtTwenty() {
        val target = web("example.com")
        val entries = (1..50).map { entry("https://example.com", title = "T%02d".format(it), id = it.toString()) }
        assertEquals(20, EntryMatcher.pickMatches(target, entries).size)
        // And the first twenty are the sorted ones, not the input order.
        assertEquals("T01", EntryMatcher.pickMatches(target, entries).first().title)
    }

    @Test fun wwwDomainTargetMatchesAfterStripping() {
        // The target's www. is stripped, so a plain entry host matches...
        assertTrue(EntryMatcher.matches(web("www.example.com"), "https://example.com"))
        // ...and the subdomain rule then applies to the STRIPPED hosts: the page
        // www.example.com (=> example.com) never matches an entry for the deeper
        // host login.example.com (reverse direction refused)...
        assertFalse(EntryMatcher.matches(web("www.example.com"), "https://login.example.com"))
        // ...while the page login.example.com DOES match an entry stored as
        // www.example.com: the www. is stripped from the entry too, leaving
        // example.com, and the page is a subdomain of it (the allowed direction).
        assertTrue(EntryMatcher.matches(web("login.example.com"), "https://www.example.com"))
        // A page that is a subdomain of the stripped target host still matches.
        assertTrue(EntryMatcher.matches(web("www.example.com"), "https://example.com"))
    }

    @Test fun aBrowserThatReportsNoSchemeNeverMatches() {
        // D25: https only, fail closed. A missing scheme is not "probably https".
        assertFalse(EntryMatcher.matches(web("example.com", scheme = null), "https://example.com"))
    }
}
