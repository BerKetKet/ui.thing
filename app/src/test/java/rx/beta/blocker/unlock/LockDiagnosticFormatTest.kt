package rx.beta.blocker.unlock

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Phase 6C (D27): the pure formatter for the one diagnostic line Settings shows.
 */
class LockDiagnosticFormatTest {

    // 2026-12-10 12:30:00 and 12:41:23 in a fixed zone, as epoch millis.
    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(hour: Int, minute: Int): Long =
        LocalDateTime.of(2026, 12, 10, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test fun lockAndProcessStart() {
        assertEquals(
            "Last lock: Timer, 12:41. Process started 12:30.",
            LockDiagnosticFormat.formatSummary(
                reason = LockDiagnosticFormat.Reason.Timer,
                lockedAtMillis = at(12, 41),
                processStartMillis = at(12, 30),
                zone = zone,
            ),
        )
    }

    @Test fun everyReasonWordAppears() {
        for (reason in LockDiagnosticFormat.Reason.entries) {
            val line = LockDiagnosticFormat.formatSummary(
                reason = reason,
                lockedAtMillis = at(12, 41),
                processStartMillis = at(12, 30),
                zone = zone,
            )
            assertEquals("Last lock: ${reason.word}, 12:41. Process started 12:30.", line)
        }
    }

    @Test fun noLockYetShowsOnlyTheProcessStart() {
        assertEquals(
            "Process started 12:30.",
            LockDiagnosticFormat.formatSummary(
                reason = null,
                lockedAtMillis = null,
                processStartMillis = at(12, 30),
                zone = zone,
            ),
        )
        // A reason with no time is treated as "no lock": the time is the fact that
        // makes a lock real in the line.
        assertEquals(
            "Process started 12:30.",
            LockDiagnosticFormat.formatSummary(
                reason = LockDiagnosticFormat.Reason.Button,
                lockedAtMillis = null,
                processStartMillis = at(12, 30),
                zone = zone,
            ),
        )
    }

    @Test fun nullReasonWithALockBecomesUnknown() {
        assertEquals(
            "Last lock: Unknown, 12:41. Process started 12:30.",
            LockDiagnosticFormat.formatSummary(
                reason = null,
                lockedAtMillis = at(12, 41),
                processStartMillis = at(12, 30),
                zone = zone,
            ),
        )
    }

    @Test fun midnightWrapAround() {
        // 23:59 and 00:01 the next day: the formatter must not smear the two.
        val start = LocalDateTime.of(2026, 12, 9, 23, 59).atZone(zone).toInstant().toEpochMilli()
        val lock = LocalDateTime.of(2026, 12, 10, 0, 1).atZone(zone).toInstant().toEpochMilli()
        assertEquals(
            "Last lock: Button, 00:01. Process started 23:59.",
            LockDiagnosticFormat.formatSummary(
                reason = LockDiagnosticFormat.Reason.Button,
                lockedAtMillis = lock,
                processStartMillis = start,
                zone = zone,
            ),
        )
    }
}
