package rx.beta.blocker.unlock

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Phase 5B (plan section 7, task 4, D21): the whole truth table of the one-time-offer
 * decision, plus the two transitions the flow relies on (declining clears when the
 * sensor situation improves; enabling stays true-suppressed once enabled).
 */
class BiometricOfferTest {

    @Test fun wholeTruthTable() {
        // available, enabled, declined -> offered
        val expected = listOf(
            listOf(false, false, false) to false,
            listOf(false, false, true) to false,
            listOf(false, true, false) to false,
            listOf(false, true, true) to false,
            listOf(true, false, false) to true,
            listOf(true, false, true) to false,
            listOf(true, true, false) to false,
            listOf(true, true, true) to false,
        )
        for ((input, want) in expected) {
            val (available, enabled, declined) = input.map { it as Boolean }
            assertEquals(
                "available=$available enabled=$enabled declined=$declined",
                want,
                BiometricOffer.shouldOffer(available, enabled, declined),
            )
        }
    }

    @Test fun onlyTheOneCombinationOffers() {
        var offered = 0
        for (available in listOf(true, false)) {
            for (enabled in listOf(true, false)) {
                for (declined in listOf(true, false)) {
                    if (BiometricOffer.shouldOffer(available, enabled, declined)) offered++
                }
            }
        }
        assertEquals(1, offered)
    }

    @Test fun declineBlocksTheOfferUntilCleared() {
        // Declined is remembered across restarts (SharedPreferences), and only an
        // explicit clearDeclined (Settings toggle-on, or a key invalidation) re-arms it.
        assertEquals(false, BiometricOffer.shouldOffer(available = true, enabled = false, declined = true))
        assertEquals(true, BiometricOffer.shouldOffer(available = true, enabled = false, declined = false))
    }

    @Test fun enabledSuppressedEvenIfDeclinedStale() {
        // After re-enabling, a stale "declined" from before must not matter: enabled wins.
        assertEquals(false, BiometricOffer.shouldOffer(available = true, enabled = true, declined = true))
    }
}
