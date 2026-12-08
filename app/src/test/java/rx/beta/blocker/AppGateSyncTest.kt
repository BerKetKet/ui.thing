package rx.beta.blocker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import rx.beta.blocker.koofr.DefaultDatabase
import rx.beta.blocker.koofr.KoofrLoginResult
import vault.ui.AppEvent

/**
 * Card 2C: the pure KoofrLoginResult -> AppEvent mapping. Failure text is fixed, matches
 * the coordinator's state messages, and the restore-miss message is built from the D20
 * path constant, never hardcoded twice.
 */
class AppGateSyncTest {

    @Test fun loginSuccessProducesNoEvent() {
        assertNull(AppGateSync.loginEvent(KoofrLoginResult.Success("mount-id")))
    }

    @Test fun unauthorizedIsWrongPassword() {
        assertEquals(
            AppEvent.LoginFailed("Wrong Koofr password"),
            AppGateSync.loginEvent(KoofrLoginResult.Unauthorized),
        )
    }

    @Test fun rateLimitedHasFixedText() {
        assertEquals(
            AppEvent.LoginFailed("Koofr is rate limiting, try later"),
            AppGateSync.loginEvent(KoofrLoginResult.RateLimited),
        )
    }

    @Test fun offlineHasFixedText() {
        assertEquals(
            AppEvent.LoginFailed("Offline"),
            AppGateSync.loginEvent(KoofrLoginResult.Offline),
        )
    }

    @Test fun everyFailureTextIsFixedNoPathOrNetworkText() {
        val allowed = setOf(
            "Wrong Koofr password",
            "Koofr is rate limiting, try later",
            "Offline",
        )
        for (result in listOf(
            KoofrLoginResult.Unauthorized,
            KoofrLoginResult.RateLimited,
            KoofrLoginResult.Offline,
        )) {
            val message = (AppGateSync.loginEvent(result) as AppEvent.LoginFailed).message
            assertEquals(true, message in allowed)
            assertEquals(false, message.contains("/"))
            assertEquals(false, message.contains(".kdbx"))
            assertEquals(false, message.contains("@"))
        }
    }

    @Test fun restoreFailedMessageUsesTheD20PathConstant() {
        assertEquals("No vault on Koofr at " + DefaultDatabase.PATH, AppGateSync.restoreFailedMessage())
        // The message must never say the real vault path.
        assertEquals(false, AppGateSync.restoreFailedMessage().contains("master.keepass.kdbx"))
    }
}
