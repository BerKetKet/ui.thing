package rx.beta.blocker.unlock

import android.content.Context
import vault.ui.LockTimeout

/**
 * Phase 5A (plan section 7, task 5, D9): the persisted app settings, over a private
 * `SharedPreferences("settings")`. Nothing else is stored here (one concern per store,
 * like `PrefsSyncStateStore` for the sync hashes).
 *
 * The lock timeout is stored as its Settings label and read back through
 * [LockTimeout.fromLabel], which falls back to [LockTimeout.Default] for anything unknown
 * or absent. A stored `Never` label (which Settings cannot offer, [ForegroundLock] keeps
 * it out) is read as `Default` too: a stale `Never` from a hypothetical older build must
 * not silently turn the vault-locking rule off.
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The chosen lock timeout; [LockTimeout.Default] (5 min) when nothing is stored. */
    var lockTimeout: LockTimeout
        get() {
            val stored = prefs.getString(KEY_LOCK_TIMEOUT, null)
            val parsed = LockTimeout.fromLabel(stored)
            // "Never" cannot be chosen (ForegroundLock keeps it out of the options); a
            // stored one is stale, and the safe reading is the default, not "never lock".
            return if (parsed == LockTimeout.Never) LockTimeout.Default else parsed
        }
        set(value) {
            prefs.edit().putString(KEY_LOCK_TIMEOUT, value.label).apply()
        }

    private companion object {
        const val KEY_LOCK_TIMEOUT = "lock_timeout"
    }
}
