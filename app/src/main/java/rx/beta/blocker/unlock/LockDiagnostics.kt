package rx.beta.blocker.unlock

import android.content.Context
import android.os.Process
import android.os.SystemClock
import java.time.ZoneId

/**
 * Phase 6C (D27): the lock diagnostic store. `SharedPreferences("lock_diag")` holding
 * exactly four facts about the LAST lock: the reason word, the wall-clock time, the
 * elapsed-realtime, and the process start's elapsed-realtime ([Process.getStartElapsedRealtime]).
 * The process start is also recorded once at process start (the "Process started
 * HH:mm" half of the line), so a process kill — the leading suspect of the
 * locks-too-often bug — shows up as a start time newer than the last unlock.
 *
 * No secrets, no URLs, no identifiers: the reasons come from the closed
 * [LockDiagnosticFormat.Reason] set and the times are clock values only.
 */
class LockDiagnostics(context: Context) {

    private val prefs = context.getSharedPreferences("lock_diag", Context.MODE_PRIVATE)

    /** The process start, in elapsed-realtime, recorded once per process. */
    private val processStartElapsed = Process.getStartElapsedRealtime()

    /**
     * Record a lock. [wallClockMillis] and [elapsedMillis] default to the current
     * clocks; the tests of the pure formatter cover the wording, and this wrapper
     * only supplies values.
     */
    fun record(
        reason: LockDiagnosticFormat.Reason,
        wallClockMillis: Long = System.currentTimeMillis(),
        elapsedMillis: Long = SystemClock.elapsedRealtime(),
    ) {
        prefs.edit()
            .putString(KEY_REASON, reason.word)
            .putLong(KEY_WALL, wallClockMillis)
            .putLong(KEY_ELAPSED, elapsedMillis)
            .putLong(KEY_PROCESS_START, processStartElapsed)
            .apply()
    }

    /**
     * Record the process start line (called once from the app's Application). This
     * also OVERWRITES any previous "last lock" whose process start does not match:
     * a new process means any old lock record belongs to a dead process, and the
     * visible line must not mix the two.
     */
    fun recordProcessStart(wallClockMillis: Long = System.currentTimeMillis()) {
        val stored = prefs.getLong(KEY_PROCESS_START, Long.MIN_VALUE)
        if (stored != processStartElapsed) {
            // First call in THIS process: any stored lock or start belongs to an older
            // (dead) process, so the whole record restarts with this process's own
            // start time. Later calls in the SAME process are no-ops, so the start
            // time never drifts to "now" however often a component re-records it
            // (the app AND the autofill service both record it).
            prefs.edit().clear().apply()
            prefs.edit()
                .putLong(KEY_PROCESS_START, processStartElapsed)
                .putLong(KEY_PROCESS_START_WALL, wallClockMillis)
                .apply()
        }
    }

    /** The one fixed-format line for Settings (D27). */
    fun summary(zone: ZoneId = ZoneId.systemDefault()): String {
        val processStartWall = prefs.getLong(KEY_PROCESS_START_WALL, 0L)
        val lockedAtWall = prefs.getLong(KEY_WALL, Long.MIN_VALUE)
        val reasonWord = prefs.getString(KEY_REASON, null)
        val storedProcessStart = prefs.getLong(KEY_PROCESS_START, Long.MIN_VALUE)
        // A lock record from an older process is not this process's story.
        if (storedProcessStart != processStartElapsed) {
            return LockDiagnosticFormat.formatSummary(null, null, processStartWall(zone), zone)
        }
        val reason = reasonWord?.let { word ->
            LockDiagnosticFormat.Reason.entries.firstOrNull { it.word == word }
        }
        return LockDiagnosticFormat.formatSummary(
            reason,
            if (lockedAtWall == Long.MIN_VALUE) null else lockedAtWall,
            processStartWall(zone),
            zone,
        )
    }

    /** The wall-clock time of this process's start, derived from the recorded clocks. */
    private fun processStartWall(zone: ZoneId): Long =
        prefs.getLong(KEY_PROCESS_START_WALL, 0L)

    private companion object {
        const val KEY_REASON = "reason"
        const val KEY_WALL = "wall"
        const val KEY_ELAPSED = "elapsed"
        const val KEY_PROCESS_START = "process_start"
        const val KEY_PROCESS_START_WALL = "process_start_wall"
    }
}
