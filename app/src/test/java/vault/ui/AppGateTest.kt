package vault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppGateTest {

    private val gates: List<AppGate> = listOf(
        AppGate.NeedsLogin(), AppGate.NeedsLogin("bad"),
        AppGate.Working("w"),
        AppGate.Locked(), AppGate.Locked("bad"),
        AppGate.Unlocking,
        AppGate.Ready,
        AppGate.Error("e"),
    )

    private val events: List<AppEvent> = listOf(
        AppEvent.LoginSubmitted, AppEvent.LoginFailed("m"),
        AppEvent.RestoreDone, AppEvent.RestoreFailed("m"),
        AppEvent.UnlockStarted, AppEvent.UnlockSucceeded, AppEvent.UnlockFailed("m"),
        AppEvent.Lock, AppEvent.SessionExpired("m"), AppEvent.CredentialsReset,
    )

    // No `else` on purpose: adding a gate or event type breaks compilation here until the
    // sample lists above and the coverage tests below are updated.
    private fun gateKind(g: AppGate): Int = when (g) {
        is AppGate.NeedsLogin -> 0
        is AppGate.Working -> 1
        is AppGate.Locked -> 2
        AppGate.Unlocking -> 3
        AppGate.Ready -> 4
        is AppGate.Error -> 5
    }

    private fun eventKind(e: AppEvent): Int = when (e) {
        AppEvent.LoginSubmitted -> 0
        is AppEvent.LoginFailed -> 1
        AppEvent.RestoreDone -> 2
        is AppEvent.RestoreFailed -> 3
        AppEvent.UnlockStarted -> 4
        AppEvent.UnlockSucceeded -> 5
        is AppEvent.UnlockFailed -> 6
        AppEvent.Lock -> 7
        is AppEvent.SessionExpired -> 8
        AppEvent.CredentialsReset -> 9
    }

    private fun step(g: AppGate, e: AppEvent) = AppGates.reduce(g, e)

    @Test fun sampleListsCoverEveryGateAndEventType() {
        assertEquals((0..5).toSet(), gates.map(::gateKind).toSet())
        assertEquals((0..9).toSet(), events.map(::eventKind).toSet())
    }

    @Test fun exhaustiveSweep_everyPairAnswers() {
        var pairs = 0
        for (g in gates) for (e in events) {
            assertNotNull("$g + $e", step(g, e))
            pairs++
        }
        assertEquals(gates.size * events.size, pairs)
    }

    @Test fun readyIsReachableOnlyThroughUnlockSucceededFromUnlocking() {
        for (g in gates) for (e in events) {
            val out = step(g, e)
            if (out == AppGate.Ready && g != AppGate.Ready) {
                assertEquals(AppGate.Unlocking, g)
                assertEquals(AppEvent.UnlockSucceeded, e)
            }
        }
        assertEquals(AppGate.Ready, step(AppGate.Unlocking, AppEvent.UnlockSucceeded))
    }

    @Test fun nothingButUnlockSucceededEverProducesReady() {
        for (g in gates) if (g != AppGate.Ready) {
            for (e in events) if (e != AppEvent.UnlockSucceeded) assertFalse("$g + $e", step(g, e) == AppGate.Ready)
        }
    }

    @Test fun lockFromAnyGateHoldingAVaultEndsInLocked() {
        for (g in listOf(AppGate.Locked(), AppGate.Locked("bad"), AppGate.Unlocking, AppGate.Ready)) {
            assertEquals(AppGate.Locked(), step(g, AppEvent.Lock))
        }
    }

    @Test fun lockNeverProducesNeedsLoginFromAnotherGate() {
        for (g in gates) {
            val out = step(g, AppEvent.Lock)
            if (g !is AppGate.NeedsLogin) assertFalse("$g", out is AppGate.NeedsLogin)
        }
    }

    @Test fun lockWithNoVaultOpenChangesNothing() {
        for (g in listOf(AppGate.NeedsLogin("x"), AppGate.Working("w"), AppGate.Error("e"))) {
            assertEquals(g, step(g, AppEvent.Lock))
        }
    }

    @Test fun lockIsIdempotent() {
        for (g in gates) assertEquals(step(g, AppEvent.Lock), step(step(g, AppEvent.Lock), AppEvent.Lock))
    }

    @Test fun firstRunFlow() {
        var g: AppGate = AppGates.initial(hasLocalVault = false, hasCredentials = false)
        assertEquals(AppGate.NeedsLogin(), g)
        g = step(g, AppEvent.LoginSubmitted); assertEquals(AppGate.Working(AppGates.RESTORING), g)
        g = step(g, AppEvent.RestoreDone); assertEquals(AppGate.Locked(), g)
        g = step(g, AppEvent.UnlockStarted); assertEquals(AppGate.Unlocking, g)
        g = step(g, AppEvent.UnlockSucceeded); assertEquals(AppGate.Ready, g)
        g = step(g, AppEvent.Lock); assertEquals(AppGate.Locked(), g)
    }

    @Test fun wrongPasswordLoopsBackToLockedWithMessage() {
        var g: AppGate = AppGate.Locked()
        g = step(g, AppEvent.UnlockStarted)
        g = step(g, AppEvent.UnlockFailed("Wrong password"))
        assertEquals(AppGate.Locked("Wrong password"), g)
        // A new attempt clears the old error by passing through Unlocking.
        assertEquals(AppGate.Unlocking, step(g, AppEvent.UnlockStarted))
    }

    @Test fun badKoofrPasswordReturnsToLoginWithError() {
        val g = step(AppGate.Working("w"), AppEvent.LoginFailed("Wrong Koofr password"))
        assertEquals(AppGate.NeedsLogin("Wrong Koofr password"), g)
    }

    @Test fun noVaultOnKoofrIsADeadEnd() {
        val g = step(AppGate.Working("w"), AppEvent.RestoreFailed("No vault on Koofr"))
        assertEquals(AppGate.Error("No vault on Koofr"), g)
        for (e in events) assertEquals(g, step(g, e))
    }

    @Test fun staleUnlockSuccessAfterLockDoesNotOpenTheGate() {
        var g: AppGate = step(AppGate.Unlocking, AppEvent.Lock)
        g = step(g, AppEvent.UnlockSucceeded)
        assertEquals(AppGate.Locked(), g)
    }

    @Test fun sessionExpiredNeverYanksAnOpenOrOpeningVault() {
        val e = AppEvent.SessionExpired("x")
        assertEquals(AppGate.Ready, step(AppGate.Ready, e))
        assertEquals(AppGate.Unlocking, step(AppGate.Unlocking, e))
        assertEquals(AppGate.NeedsLogin("x"), step(AppGate.Locked(), e))
        assertEquals(AppGate.NeedsLogin("x"), step(AppGate.Working("w"), e))
    }

    @Test fun credentialsResetFromReadyGoesToLogin() {
        assertEquals(AppGate.NeedsLogin(), step(AppGate.Ready, AppEvent.CredentialsReset))
    }

    @Test fun initialGate() {
        assertEquals(AppGate.Locked(), AppGates.initial(true, true))
        assertEquals(AppGate.Locked(), AppGates.initial(true, false))
        assertEquals(AppGate.Working(AppGates.RESTORING), AppGates.initial(false, true))
        assertEquals(AppGate.NeedsLogin(), AppGates.initial(false, false))
    }

    @Test fun gatesAndEventsHoldOnlyPlainTextFields_noPasswordCanLiveInThem() {
        val allowed = setOf(String::class.java)
        for (any in gates + events) {
            for (f in any.javaClass.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                assertTrue("${any.javaClass.simpleName}.${f.name} is ${f.type}", f.type in allowed)
                assertFalse(f.name.contains("pass", ignoreCase = true))
            }
        }
    }
}
