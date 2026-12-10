package rx.beta.blocker

import android.os.Handler
import android.os.Looper
import vault.ui.LockTimeout

/**
 * Phase 6A (D23): the process-wide idle lock for when no Digitalis screen is in front.
 *
 * Why it exists: the autofill service (Phase 6B) can unlock the vault while the app has
 * no window. The activity's own check (compare elapsed time on return, Phase 5A) never
 * runs in that case, so without a timer the vault would stay open in memory until the
 * owner next opened the app. This timer closes it after the chosen lock timeout.
 *
 * Rules:
 * - While the activity is started ([foreground] true) nothing is armed: the activity's own
 *   onStart check and the Lock button stay in charge.
 * - [arm] (activity left, or a fill finished) closes the vault [LockTimeout.millis] later.
 *   `Immediate` closes it at once (posted, so the current work finishes first). `Never`
 *   cannot be chosen in Settings and arms nothing.
 * - Each [arm] replaces the previous one, so the timeout counts from the LAST use.
 * - [disarm] cancels a pending lock (the activity came back to the front).
 *
 * A Handler timer does not run while the device is in deep sleep; the activity's elapsed
 * time check on return still covers that case, so both stay.
 */
class AutoLocker(private val lock: () -> Unit) {

    private val handler = Handler(Looper.getMainLooper())

    /**
     * Phase 6C (D27): the reason THIS timer was armed with (Timer or Immediate), and
     * the optional hook the app assigns at startup so the firing lock is recorded in
     * the diagnostic. AutoLocker knows which of the two it is firing, so it records
     * the reason itself; the hook exists because AppContainer (which builds this
     * class) is out of scope for this card and cannot build a LockDiagnostics.
     */
    @Volatile
    private var armedReason: String? = null

    /** Set by MainActivity once at startup: receives the reason word when the timer fires. */
    @Volatile
    var onLockFired: ((reason: String) -> Unit)? = null

    private val task = Runnable {
        val reason = armedReason ?: "Timer"
        onLockFired?.invoke(reason)
        lock()
    }

    /** True between the activity's onStart and onStop. Set by the activity only. */
    @Volatile
    var foreground: Boolean = false

    /**
     * Arm the idle lock. [reason] is the D27 word for the diagnostic when it fires
     * ("Timer" or "Immediate"); the card's rule is that AutoLocker records which one
     * it is, so the CALLER only passes the timeout — the reason is derived from it
     * (LockTimeout.Immediate is "Immediate", anything with a delay is "Timer").
     */
    fun arm(timeout: LockTimeout) {
        disarm()
        if (foreground) return
        val ms = timeout.millis ?: return
        armedReason = if (ms == 0L) "Immediate" else "Timer"
        handler.postDelayed(task, ms)
    }

    fun disarm() {
        handler.removeCallbacks(task)
    }
}
