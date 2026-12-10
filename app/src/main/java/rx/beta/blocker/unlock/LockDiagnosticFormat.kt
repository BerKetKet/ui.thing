package rx.beta.blocker.unlock

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Phase 6C (D27): the pure formatter for the lock diagnostic line. One fixed-format
 * line, no secrets, no URLs, no identifiers:
 * `Last lock: Timer, 12:41. Process started 12:30.`
 * When no lock was ever recorded (a fresh process that only started):
 * `Process started 12:30.`
 *
 * Pure Kotlin (java.time only), host-tested. The Android wrapper ([LockDiagnostics])
 * supplies the times; this function turns them into the one line Settings shows.
 */
object LockDiagnosticFormat {

    /** The closed set of reasons (the card's enum, as plain words for the line). */
    enum class Reason(val word: String) {
        Button("Button"),
        Timer("Timer"),
        Immediate("Immediate"),
        ReturnedAfterTimeout("Returned after timeout"),
        AppStart("App start"),
        Unknown("Unknown"),
    }

    private val TIME = DateTimeFormatter.ofPattern("HH:mm")

    /**
     * The one line. [lockedAtMillis] null means "no lock was recorded since the
     * process started", and the line then carries only the process start.
     */
    fun formatSummary(
        reason: Reason?,
        lockedAtMillis: Long?,
        processStartMillis: Long,
        zone: ZoneId,
    ): String {
        val start = TIME.format(Instant.ofEpochMilli(processStartMillis).atZone(zone))
        val lockPart = lockedAtMillis?.let { millis ->
            val reasonWord = reason?.word ?: Reason.Unknown.word
            val time = TIME.format(Instant.ofEpochMilli(millis).atZone(zone))
            "Last lock: $reasonWord, $time. "
        }.orEmpty()
        return "${lockPart}Process started $start."
    }
}
