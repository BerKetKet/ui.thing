package rx.beta.blocker.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6D (D28): the pure save decision, host JUnit. Every branch, look-alikes,
 * app targets, blank cases, non-https refusals, and the password-length clamp.
 */
class SaveDecisionTest {

    private fun web(domain: String, scheme: String = "https") =
        FillTarget(packageName = "com.android.chrome", webDomain = domain, webScheme = scheme)

    private fun app(pkg: String) =
        FillTarget(packageName = pkg, webDomain = null, webScheme = null)

    private fun captured(
        target: FillTarget,
        username: String = "owner@example.test",
        password: String = "s3cret!",
    ) = CapturedLogin(
        target = target,
        username = username,
        password = password.toCharArray(),
    )

    private fun existing(
        id: String,
        url: String,
        username: String = "owner@example.test",
        password: String = "s3cret!",
    ) = ExistingLogin(id = id, url = url, username = username, password = password.toCharArray())

    // --- entryUrlFor ---

    @Test fun webTargetHttpsUrl() {
        assertEquals("https://example.com", entryUrlFor(web("example.com")))
        assertEquals("https://example.com", entryUrlFor(web("www.example.com")))
        assertEquals("https://example.com", entryUrlFor(web("Example.COM")))
    }

    @Test fun nonHttpsNeverSaved() {
        assertNull(entryUrlFor(web("example.com", scheme = "http")))
        assertNull(entryUrlFor(web("example.com", scheme = "")))
        assertNull(entryUrlFor(web("example.com", scheme = "ftp")))
        // The fill path's localhost-over-http exception does NOT extend to saving.
        assertNull(entryUrlFor(web("localhost", scheme = "http")))
        // localhost over HTTPS is still https: saveable (the fill rules' localhost
        // exception is about http; saving simply follows the https rule).
        assertEquals("https://localhost", entryUrlFor(web("localhost", scheme = "https")))
    }

    @Test fun appTargetUrl() {
        assertEquals("androidapp://net.koofr.android.app", entryUrlFor(app("net.koofr.android.app")))
        assertNull(entryUrlFor(FillTarget(null, null, null)))
        assertNull(entryUrlFor(FillTarget(null, "", "")))
    }

    @Test fun ownPackageNeverSaved() {
        assertNull(entryUrlFor(app("rx.beta.blocker")))
    }

    // --- titleFor ---

    @Test fun titles() {
        assertEquals("example.com", titleFor(web("example.com"), appLabel = null))
        assertEquals("example.com", titleFor(web("www.example.com"), appLabel = null))
        assertEquals("Koofr", titleFor(app("net.koofr.android.app"), appLabel = "Koofr"))
        assertEquals("net.koofr.android.app", titleFor(app("net.koofr.android.app"), appLabel = null))
        assertEquals("net.koofr.android.app", titleFor(app("net.koofr.android.app"), appLabel = " "))
    }

    // --- plan: blank and silly cases ---

    @Test fun blankPasswordIsNothing() {
        assertEquals(SavePlan.SaveNothing, plan(captured(web("example.com"), password = ""), emptyList()))
    }

    @Test fun sillyLengthsAreNothing() {
        val target = web("example.com")
        assertTrue(plan(captured(target, password = "x".repeat(257)), emptyList()) is SavePlan.SaveNothing)
        // "shorter than 1" is 0 (the empty case); one character is a legal password.
        assertTrue(plan(captured(target, password = ""), emptyList()) is SavePlan.SaveNothing)
        assertTrue(plan(captured(target, password = "x"), emptyList()) is SavePlan.Create)
        // 256 exactly is allowed (D17's clamp boundary).
        assertTrue(plan(captured(target, password = "x".repeat(256)), emptyList()) is SavePlan.Create)
    }

    // --- plan: Create ---

    @Test fun newSiteCreates() {
        val result = plan(
            captured(web("example.com"), username = "new@example.test", password = "hunter2"),
            emptyList(),
        )
        assertTrue(result is SavePlan.Create)
        result as SavePlan.Create
        assertEquals("example.com", result.title)
        assertEquals("new@example.test", result.username)
        assertEquals("hunter2", String(result.password))
        assertEquals("https://example.com", result.url)
        assertEquals("Autofill", result.group)
    }

    @Test fun appTargetCreates() {
        val result = plan(
            captured(app("net.koofr.android.app"), username = "me", password = "p"),
            emptyList(),
        )
        assertTrue(result is SavePlan.Create)
        result as SavePlan.Create
        assertEquals("net.koofr.android.app", result.title)
        assertEquals("androidapp://net.koofr.android.app", result.url)
    }

    // --- plan: UpdatePassword ---

    @Test fun changedPasswordUpdates() {
        val existing = listOf(
            existing(id = "id-1", url = "https://example.com", password = "old"),
        )
        val result = plan(
            captured(web("example.com"), username = "owner@example.test", password = "new"),
            existing,
        )
        result as SavePlan.UpdatePassword
        assertEquals("id-1", result.entryId)
        assertEquals("new", String(result.password))
    }

    @Test fun samePasswordIsNothing() {
        val existing = listOf(
            existing(id = "id-1", url = "https://example.com", password = "same"),
        )
        assertEquals(
            SavePlan.SaveNothing,
            plan(captured(web("example.com"), password = "same"), existing),
        )
    }

    @Test fun usernameCaseRule() {
        val existing = listOf(existing(id = "id-1", url = "https://example.com", username = "Owner@Example.Test", password = "old"))
        // Emails (contain @) compare case-insensitively: an update, not a duplicate.
        assertTrue(
            plan(captured(web("example.com"), username = "owner@example.test", password = "new"), existing)
                is SavePlan.UpdatePassword,
        )
        // Site usernames without @ compare exactly: a different case is a NEW entry.
        val siteExisting = listOf(existing(id = "id-2", url = "https://example.com", username = "Bob", password = "old"))
        assertTrue(
            plan(captured(web("example.com"), username = "bob", password = "new"), siteExisting)
                is SavePlan.Create,
        )
        assertTrue(
            plan(captured(web("example.com"), username = "Bob", password = "new"), siteExisting)
                is SavePlan.UpdatePassword,
        )
    }

    // --- plan: matching reuses EntryMatcher's strictness ---

    @Test fun lookAlikesNeverMatchAnExistingEntry() {
        val existing = listOf(
            existing(id = "id-1", url = "https://example.com", password = "old"),
        )
        // The PAGE is the look-alike: a wrong match here would UPDATE the real
        // entry's password with the look-alike site's value.
        for (page in listOf("notexample.com", "evilexample.com", "example.com.evil.com")) {
            assertTrue(
                page,
                plan(captured(web(page), password = "new"), existing) is SavePlan.Create,
            )
        }
    }

    @Test fun appTargetOnlyMatchesExactPackageEntry() {
        val existing = listOf(
            existing(id = "id-1", url = "androidapp://net.koofr.android.app", password = "old"),
        )
        assertTrue(
            plan(captured(app("net.koofr.android.app"), password = "new"), existing)
                is SavePlan.UpdatePassword,
        )
        assertTrue(
            plan(captured(app("net.koofr.android.other"), password = "new"), existing)
                is SavePlan.Create,
        )
    }

    @Test fun subdomainPageUpdatesTheParentEntry() {
        // The same matching rules as the fill path: login.example.com matches an
        // entry for example.com, so a changed password there updates the entry.
        val existing = listOf(
            existing(id = "id-1", url = "https://example.com", password = "old"),
        )
        assertTrue(
            plan(captured(web("login.example.com"), password = "new"), existing)
                is SavePlan.UpdatePassword,
        )
    }

    // --- CapturedLogin.wipe ---

    @Test fun wipeZeroesThePassword() {
        val login = CapturedLogin(web("example.com"), "u", "secret".toCharArray())
        login.wipe()
        assertEquals(6, login.password.size)
        // All NUL bytes after the wipe (raw control characters stay out of source:
        // the comparison uses the code, not a literal).
        assertTrue(login.password.all { it == '\u0000' })
        // wipe is safe to repeat
        login.wipe()
        assertTrue(login.password.all { it == '\u0000' })
    }
}
