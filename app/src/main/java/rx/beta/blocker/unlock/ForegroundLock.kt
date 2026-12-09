package rx.beta.blocker.unlock

import vault.ui.LockPolicy
import vault.ui.LockTimeout

/**
 * Phase 5A (plan section 7, task 5, D9, D22): the caller-facing half of the lock timeout.
 * Pure Kotlin, no Android imports, so it runs in host tests next to [vault.ui.LockPolicy],
 * which stays the single source of the actual decision (never write a second policy).
 *
 * Why a wrapper at all: `LockPolicy.shouldLock` fails closed on a null backgrounding time
 * (null means "the clock and the values are unknown", which must lock). But `onStart` on a
 * cold start legitimately has no recorded backgrounding — the vault was never left open —
 * and locking there would demand a password for a vault the owner never opened this
 * session. This wrapper owns that distinction: null here means "the app was not left
 * with the vault open", so it does not lock. Everything else defers to the policy.
 */
object ForegroundLock {

    /**
     * True when the vault must lock on return to the foreground (D9).
     *
     * - [skipOnce] true (D22: the app opened a system screen itself, e.g. the Aegis file
     *   picker): never lock, whatever the timeout or the elapsed time.
     * - [leftAtElapsed] null (no backgrounding was recorded while the vault was open, e.g.
     *   a cold start): never lock.
     * - Otherwise exactly [LockPolicy.shouldLock], whose fail-closed rules (a now earlier
     *   than the recorded time, an uncomparable pair) still apply.
     *
     * Both clock values come from the same monotonic clock (the caller passes
     * SystemClock.elapsedRealtime() at both places); this function never reads a clock.
     */
    fun shouldLock(timeout: LockTimeout, leftAtElapsed: Long?, nowElapsed: Long, skipOnce: Boolean): Boolean =
        when {
            skipOnce -> false
            leftAtElapsed == null -> false
            else -> LockPolicy.shouldLock(timeout, leftAtElapsed, nowElapsed)
        }

    /**
     * The labels Settings offers for the lock timeout: every [LockTimeout] except `Never`
     * (the owner has not asked for a "never lock" option; see the report's question).
     */
    fun optionLabels(): List<String> =
        LockTimeout.entries.filter { it != LockTimeout.Never }.map { it.label }
}
