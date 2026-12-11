package rx.beta.blocker.autofill

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import rx.beta.blocker.AppContainer

/**
 * Phase 6D (D28): the ONE pending login the service parks when the vault is locked
 * at save time. Top-level object (like [AutofillFlow] and [AutofillIndex]): the
 * framework may destroy the service object between requests, and the save activity
 * must find the login on the other side of an unlock.
 *
 * Rules (the card's):
 * - ONE login at a time; a new one wipes the old one.
 * - Expires after 2 minutes: the expiry is checked on every access (the value is
 *   wiped on expiry, on use, and when a lock event arrives).
 * - The password lives only in the [CapturedLogin]'s CharArray and is wiped in
 *   every path out: taken, expired, replaced, lock, or a wiped clear.
 *
 * No file, no prefs: in memory only, and nothing here is a String password.
 */
object PendingSaveStore {

    /** The card's patience bound: an unlock through the save intent takes a moment. */
    private const val TTL_MILLIS = 120_000L

    @Volatile
    private var pending: CapturedLogin? = null

    @Volatile
    private var storedAt: Long = 0

    /** True while a login is parked (never says anything about it). */
    fun isPresent(now: Long = System.currentTimeMillis()): Boolean =
        peekLive(now) != null

    /**
     * Park [login] (wiping anything already parked). The store takes ownership of
     * the CharArray from here on.
     */
    fun park(login: CapturedLogin, now: Long = System.currentTimeMillis()) {
        pending?.wipe()
        pending = login
        storedAt = now
    }

    /**
     * Take the parked login (it leaves the store; the CALLER now owns the array and
     * must wipe it), or null when nothing is parked or it expired. An expired login
     * is wiped as part of the check.
     */
    fun take(now: Long = System.currentTimeMillis()): CapturedLogin? {
        val login = peekLive(now)
        pending = null
        storedAt = 0
        return login
    }

    /** Wipe and drop whatever is parked (a lock event, a cancel, a fresh start). */
    fun clear() {
        pending?.wipe()
        pending = null
        storedAt = 0
    }

    /** The live login, wiping it first when it expired. */
    private fun peekLive(now: Long): CapturedLogin? {
        val login = pending ?: return null
        if (now - storedAt > TTL_MILLIS) {
            // Expired: wipe on expiry, exactly as the card says.
            clear()
            return null
        }
        return login
    }

    /** Whether a lock observer has been started for this process (idempotent). */
    @Volatile
    private var observingLocks = false

    /**
     * Wipe the pending login whenever the vault locks (a lock between the save and
     * the save activity means the unlock path changed under us; the login stays only
     * when the process lives and the vault stays open, which is the state it was
     * captured in). Idempotent, like AutofillIndex.observeLocks.
     */
    fun observeLocks(container: AppContainer) {
        if (observingLocks) return
        synchronized(this) {
            if (observingLocks) return
            observingLocks = true
        }
        container.scope.launch {
            container.repository.lockEvents.collect {
                clear()
            }
        }
    }
}
