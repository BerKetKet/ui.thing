package rx.beta.blocker.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Phase 6C: the flow memory (which entry was chosen on the previous page) and the
 * preferred ordering. Pure, host JUnit.
 */
class FlowMemoryTest {

    private fun entry(url: String, title: String = "T", id: String = url) =
        UrlEntry(id = id, title = title, username = "u", url = url)

    // --- FlowMemory ---

    @Test fun recallInsideTtl() {
        var clock = 0L
        val memory = FlowMemory(now = { clock })
        memory.remember("example.com", "id-1")
        clock = 299_999
        assertEquals("id-1", memory.recall("example.com"))
    }

    @Test fun recallExpiresAfterTtl() {
        var clock = 0L
        val memory = FlowMemory(now = { clock })
        memory.remember("example.com", "id-1")
        clock = 300_001
        assertNull(memory.recall("example.com"))
        // And the expired choice is gone, not just hidden.
        clock = 300_002
        assertNull(memory.recall("example.com"))
    }

    @Test fun overwriteReplacesAndResetsTheClock() {
        var clock = 0L
        val memory = FlowMemory(now = { clock })
        memory.remember("example.com", "id-1")
        clock = 200_000
        memory.remember("example.com", "id-2")
        clock = 480_000 // 280s after the second write, inside the ttl
        assertEquals("id-2", memory.recall("example.com"))
        clock = 520_000 // 320s after the second write, outside
        assertNull(memory.recall("example.com"))
    }

    @Test fun forgetDropsTheMemory() {
        val memory = FlowMemory(now = { 0L })
        memory.remember("example.com", "id-1")
        memory.forget("example.com")
        assertNull(memory.recall("example.com"))
        // Forgetting an absent key is fine too.
        memory.forget("never.remembered")
    }

    @Test fun separateKeysDoNotInterfere() {
        val memory = FlowMemory(now = { 0L })
        memory.remember("example.com", "id-1")
        memory.remember("other.test", "id-2")
        assertEquals("id-1", memory.recall("example.com"))
        assertEquals("id-2", memory.recall("other.test"))
        memory.forget("example.com")
        assertEquals("id-2", memory.recall("other.test"))
        assertNull(memory.recall("example.com"))
    }

    @Test fun emptyKeyBehavesLikeAnyOtherKey() {
        // The Android layer keys on domain or package; a blank key is still a key,
        // never a crash and never a cross-talk with real keys.
        val memory = FlowMemory(now = { 0L })
        memory.remember("", "id-1")
        assertEquals("id-1", memory.recall(""))
        assertNull(memory.recall("example.com"))
    }

    // --- orderWithPreferred ---

    private val matches = listOf(
        entry("https://example.com", title = "A", id = "1"),
        entry("https://example.com", title = "B", id = "2"),
        entry("https://example.com", title = "C", id = "3"),
    )

    @Test fun preferredIsPromotedToTheFront() {
        val ordered = EntryMatcher.orderWithPreferred(matches, "2")
        assertEquals(listOf("2", "1", "3"), ordered.map { it.id })
    }

    @Test fun unknownPreferredChangesNothing() {
        val ordered = EntryMatcher.orderWithPreferred(matches, "not-here")
        assertEquals(listOf("1", "2", "3"), ordered.map { it.id })
    }

    @Test fun nullPreferredChangesNothing() {
        assertEquals(matches, EntryMatcher.orderWithPreferred(matches, null))
    }

    @Test fun noDuplicatesNoAdditions() {
        val ordered = EntryMatcher.orderWithPreferred(matches, "3")
        assertEquals(3, ordered.size)
        assertEquals(listOf("3", "1", "2"), ordered.map { it.id })
        assertEquals(ordered.size, ordered.map { it.id }.toSet().size)
    }

    @Test fun alreadyFirstStaysFirst() {
        val ordered = EntryMatcher.orderWithPreferred(matches, "1")
        assertEquals(listOf("1", "2", "3"), ordered.map { it.id })
    }

    @Test fun emptyMatchesStayEmpty() {
        assertEquals(emptyList<UrlEntry>(), EntryMatcher.orderWithPreferred(emptyList(), "1"))
    }
}
