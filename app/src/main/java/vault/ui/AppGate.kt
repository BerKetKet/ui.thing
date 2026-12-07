package vault.ui

/**
 * The app's front door: which full-screen state the user is in before (and after) the vault.
 * Pure data and a pure transition function. No Compose, no Android, no engine (D3).
 *
 * Messages are plain display text. A gate value never holds a password; passwords travel
 * through callbacks as CharArray and never touch this file.
 */
sealed interface AppGate {
    /** Needs the Koofr app password (first run, or after "Change Koofr app password"). */
    data class NeedsLogin(val error: String? = null) : AppGate

    /** Busy with something that has no input, e.g. "Restoring vault...". */
    data class Working(val message: String) : AppGate

    /** Vault file is on disk and closed. [error] is the last failed-unlock message, if any. */
    data class Locked(val error: String? = null) : AppGate

    /** An unlock attempt is running (Argon2 is slow). */
    data object Unlocking : AppGate

    /** Vault is open. Reachable only from [Unlocking] through [AppEvent.UnlockSucceeded]. */
    data object Ready : AppGate

    /** Dead end with a message and nothing to tap, e.g. no vault on Koofr (D7). */
    data class Error(val message: String) : AppGate
}

sealed interface AppEvent {
    /** The login panel was submitted. The password itself is not part of the event. */
    data object LoginSubmitted : AppEvent

    /** Login or restore was rejected by Koofr (wrong app password, rate limit, offline). */
    data class LoginFailed(val message: String) : AppEvent

    /** First-run restore finished and the vault file is now on disk. */
    data object RestoreDone : AppEvent

    /** Restore cannot continue and nothing can fix it from here (no vault on Koofr). */
    data class RestoreFailed(val message: String) : AppEvent

    data object UnlockStarted : AppEvent
    data object UnlockSucceeded : AppEvent
    data class UnlockFailed(val message: String) : AppEvent

    /** Lock button, lock timeout, or anything else that closes an open vault. */
    data object Lock : AppEvent

    /** Koofr rejected the stored app password after it used to work. */
    data class SessionExpired(val message: String) : AppEvent

    /** "Change Koofr app password" was confirmed in Settings. */
    data object CredentialsReset : AppEvent
}

object AppGates {
    const val RESTORING = "Restoring vault..."

    /** Gate at process start. Rules in order: a local vault file means Locked. */
    fun initial(hasLocalVault: Boolean, hasCredentials: Boolean): AppGate = when {
        hasLocalVault -> AppGate.Locked()
        hasCredentials -> AppGate.Working(RESTORING)
        else -> AppGate.NeedsLogin()
    }

    /**
     * Total: every (gate, event) pair has an answer. An event that makes no sense in the
     * current gate (a stale or duplicate one) returns the gate unchanged.
     *
     * Hard rules, all covered by tests:
     * - [AppGate.Ready] is produced only by UnlockSucceeded while Unlocking.
     * - Lock from any gate that holds a vault (Locked, Unlocking, Ready) ends in Locked,
     *   never NeedsLogin.
     */
    fun reduce(gate: AppGate, event: AppEvent): AppGate = when (event) {
        AppEvent.LoginSubmitted -> when (gate) {
            is AppGate.NeedsLogin -> AppGate.Working(RESTORING)
            else -> gate
        }

        is AppEvent.LoginFailed -> when (gate) {
            is AppGate.Working -> AppGate.NeedsLogin(event.message)
            else -> gate
        }

        AppEvent.RestoreDone -> when (gate) {
            is AppGate.Working -> AppGate.Locked()
            else -> gate
        }

        is AppEvent.RestoreFailed -> when (gate) {
            is AppGate.Working -> AppGate.Error(event.message)
            else -> gate
        }

        AppEvent.UnlockStarted -> when (gate) {
            is AppGate.Locked -> AppGate.Unlocking
            else -> gate
        }

        AppEvent.UnlockSucceeded -> when (gate) {
            AppGate.Unlocking -> AppGate.Ready
            else -> gate
        }

        is AppEvent.UnlockFailed -> when (gate) {
            AppGate.Unlocking -> AppGate.Locked(event.message)
            else -> gate
        }

        AppEvent.Lock -> when (gate) {
            is AppGate.Locked, AppGate.Unlocking, AppGate.Ready -> AppGate.Locked()
            // No vault is open here, so there is nothing to lock. Staying put matters:
            // jumping to Locked would show an unlock screen with no vault behind it.
            is AppGate.NeedsLogin, is AppGate.Working, is AppGate.Error -> gate
        }

        is AppEvent.SessionExpired -> when (gate) {
            // Never yanks an open or opening vault; sync status reports it instead.
            is AppGate.Locked, is AppGate.Working -> AppGate.NeedsLogin(event.message)
            else -> gate
        }

        AppEvent.CredentialsReset -> when (gate) {
            is AppGate.Locked, AppGate.Unlocking, AppGate.Ready, is AppGate.NeedsLogin ->
                AppGate.NeedsLogin()
            is AppGate.Working, is AppGate.Error -> gate
        }
    }
}
