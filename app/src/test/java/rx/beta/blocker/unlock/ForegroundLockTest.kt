package rx.beta.blocker.unlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vault.ui.LockPolicy
import vault.ui.LockTimeout

/**
 * Phase 5A: the caller-facing wrapper around the merged [LockPolicy] (whose own boundary
 * cases are covered by `LockPolicyTest`). Pure, host-runnable, no Android imports.
 */
class ForegroundLockTest {

    private val min = 60_000L

    @Test fun skipOnceNeverLocksEvenImmediateEvenAfterADay() {
        for (t in LockTimeout.entries) {
            assertFalse(t.name, ForegroundLock.shouldLock(t, 1_000L, 1_000L + 24 * 60 * min, skipOnce = true))
        }
        // Also with nothing recorded: skip wins over everything.
        assertFalse(ForegroundLock.shouldLock(LockTimeout.Immediate, null, 5L, skipOnce = true))
    }

    @Test fun noRecordedBackgroundingNeverLocks() {
        for (t in LockTimeout.entries) {
            assertFalse(t.name, ForegroundLock.shouldLock(t, null, Long.MAX_VALUE / 2, skipOnce = false))
        }
    }

    @Test fun agreesWithLockPolicyForEveryOptionUnderAtAndOverTheThreshold() {
        val awayTimes = listOf(-1L, 0L, 1L, min - 1, min, min + 1)
        for (t in LockTimeout.entries) {
            for (away in awayTimes) {
                val left = 1_000_000L
                val expected = LockPolicy.shouldLock(t, left, left + away)
                val actual = ForegroundLock.shouldLock(t, left, left + away, skipOnce = false)
                assertEquals("timeout=${t.name} away=$away", expected, actual)
            }
        }
    }

    @Test fun agreesWithLockPolicyWhenNowIsEarlierThanLeft() {
        // The policy's fail-closed rule for uncomparable clocks survives the wrapper.
        for (t in LockTimeout.entries) {
            assertEquals(
                t.name,
                LockPolicy.shouldLock(t, 2_000L, 1_000L),
                ForegroundLock.shouldLock(t, 2_000L, 1_000L, skipOnce = false),
            )
        }
    }

    @Test fun optionLabelsAreTheFiveChoicesInOrderWithoutNever() {
        assertEquals(
            listOf("Immediate", "1 min", "5 min", "15 min", "30 min"),
            ForegroundLock.optionLabels(),
        )
    }

    @Test fun immediateLocksImmediatelyWithoutSkip() {
        assertTrue(ForegroundLock.shouldLock(LockTimeout.Immediate, 1_000L, 1_000L, skipOnce = false))
    }
}
