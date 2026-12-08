package rx.beta.blocker

import rx.beta.blocker.koofr.DefaultDatabase
import rx.beta.blocker.koofr.KoofrLoginResult
import vault.ui.AppEvent

/**
 * Pure glue between the Koofr login call and the app gate: turns a
 * [KoofrLoginResult] into the [AppEvent] MainActivity dispatches. Plain function, no
 * Android and no I/O, so the mapping is unit-testable (card 2C: "put the mapping in a
 * small pure function so it can be tested").
 *
 * Failure text is fixed (D19 / card 2C): no network or exception text can reach the gate.
 * The messages must match the ones the coordinator reports for the same conditions, so
 * the "sync ends with the wrong-password error" check on session expiry sees the same words.
 *
 * [restoreFailedMessage] exists so the "no vault on Koofr" text is built once from
 * [DefaultDatabase.PATH] and never hardcoded a second time (D20: the test path constant).
 */
object AppGateSync {

    /** Card 2C: fixed text, built from the D20 path constant, used on every restore miss. */
    fun restoreFailedMessage(): String = "No vault on Koofr at " + DefaultDatabase.PATH

    /**
     * The login outcome becomes the event. Null for [KoofrLoginResult.Success]: the
     * credentials have been saved already and the restore (one sync, joined) follows;
     * the caller decides between RestoreDone and RestoreFailed from what it finds on
     * disk, and needs no event here.
     */
    fun loginEvent(result: KoofrLoginResult): AppEvent? = when (result) {
        is KoofrLoginResult.Success -> null
        KoofrLoginResult.Unauthorized -> AppEvent.LoginFailed("Wrong Koofr password")
        KoofrLoginResult.RateLimited -> AppEvent.LoginFailed("Koofr is rate limiting, try later")
        KoofrLoginResult.Offline -> AppEvent.LoginFailed("Offline")
    }
}
