package vault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockPolicyTest {
    private val min = 60_000L
    private fun lock(t: LockTimeout, away: Long, at: Long = 1_000_000L) =
        LockPolicy.shouldLock(t, backgroundedAt = at, now = at + away)

    @Test fun immediateLocksEvenWithZeroTimeAway() {
        assertTrue(lock(LockTimeout.Immediate, 0))
        assertTrue(lock(LockTimeout.Immediate, 1))
    }

    @Test fun oneMinuteBoundary() {
        assertFalse(lock(LockTimeout.OneMinute, min - 1))
        assertTrue(lock(LockTimeout.OneMinute, min))
        assertTrue(lock(LockTimeout.OneMinute, min + 1))
    }

    @Test fun eachTimeoutHasItsOwnBoundary() {
        val expected = mapOf(
            LockTimeout.FiveMinutes to 5 * min,
            LockTimeout.FifteenMinutes to 15 * min,
            LockTimeout.ThirtyMinutes to 30 * min,
        )
        for ((t, ms) in expected) {
            assertFalse(t.name, lock(t, ms - 1))
            assertTrue(t.name, lock(t, ms))
        }
    }

    @Test fun neverNeverLocks_evenAfterADay_evenWithNoRecordedBackgrounding() {
        assertFalse(lock(LockTimeout.Never, 24 * 60 * min))
        assertFalse(LockPolicy.shouldLock(LockTimeout.Never, null, 5L))
    }

    @Test fun clockMovingBackwardsLocksForEveryTimeoutExceptNever() {
        for (t in LockTimeout.entries) {
            val out = LockPolicy.shouldLock(t, backgroundedAt = 1_000_000L, now = 999_999L)
            assertEquals(t.name, t != LockTimeout.Never, out)
        }
    }

    @Test fun missingBackgroundTimestampLocksFailClosed() {
        for (t in LockTimeout.entries) {
            assertEquals(t.name, t != LockTimeout.Never, LockPolicy.shouldLock(t, null, 123L))
        }
    }

    @Test fun countsFromBackgroundingNotFromLastTouch() {
        // The function has no "last touch" input at all: only the two passed times matter.
        // Same away-time at different absolute times gives the same answer.
        assertEquals(lock(LockTimeout.OneMinute, min, at = 0L), lock(LockTimeout.OneMinute, min, at = 9_000_000_000L))
    }

    @Test fun extremeValuesDoNotOverflowIntoKeepingTheVaultOpen() {
        assertTrue(LockPolicy.shouldLock(LockTimeout.FiveMinutes, Long.MIN_VALUE, Long.MAX_VALUE))
        assertTrue(LockPolicy.shouldLock(LockTimeout.FiveMinutes, Long.MAX_VALUE, Long.MIN_VALUE))
    }

    @Test fun labelsMatchSettingsAndRoundTrip() {
        assertEquals(
            listOf("Immediate", "1 min", "5 min", "15 min", "30 min", "Never"),
            LockTimeout.entries.map { it.label },
        )
        for (t in LockTimeout.entries) assertEquals(t, LockTimeout.fromLabel(t.label))
        assertEquals(LockTimeout.FiveMinutes, LockTimeout.fromLabel("garbage"))
        assertEquals(LockTimeout.FiveMinutes, LockTimeout.fromLabel(null))
    }
}
