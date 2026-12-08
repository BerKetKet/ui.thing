package rx.beta.blocker.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vault.ui.InvalidInputException

/**
 * Phase 4 task 2: the wrapper around `classifyTotpInput` (whose own cases are covered by
 * the already-merged `EntryRulesTest`). These tests cover the wrapper's own decisions:
 * the blank-input guard for undisplayed OTP, and the throw-on-Invalid contract.
 */
class TotpEditTest {

    // RFC 6238 test key, public.
    private val key = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    @Test fun blankOnEntryWithNoDisplayableTotpKeepsExisting() {
        // A HOTP entry (or any entry whose OTP the read side does not show) must not
        // have its OTP wiped by an ordinary edit that leaves the field blank.
        assertEquals(TotpInput.KeepExisting, TotpEdit.classify("", currentBase32 = null))
        assertEquals(TotpInput.KeepExisting, TotpEdit.classify("   ", currentBase32 = null))
    }

    @Test fun blankOnEntryWithDisplayableTotpClears() {
        assertEquals(TotpInput.Clear, TotpEdit.classify("", currentBase32 = key))
    }

    @Test fun sameSecretRetypedKeepsExistingIncludingPaddingAndCase() {
        // D18: spaces, case and trailing '=' padding are ignored.
        assertEquals(
            TotpInput.KeepExisting,
            TotpEdit.classify(" gezd gnbv gy3t qojq GEZD GNBV gy3t qojq = ", key),
        )
    }

    @Test fun changedSecretIsBase32() {
        assertEquals(
            TotpInput.Base32("MFRGGZDF"),
            TotpEdit.classify("mfrg gzdf", key),
        )
    }

    @Test fun otpAuthUriPassesThroughToEngine() {
        val uri = "otpauth://totp/Example:alice@example.com?secret=$key&issuer=Example"
        assertEquals(
            TotpInput.OtpAuthUri(uri),
            TotpEdit.classify(uri, key),
        )
    }

    @Test fun invalidThrowsBeforeAnythingChanges() {
        val error = try {
            TotpEdit.classifyOrThrow("ABC1", key) // '1' is not base32
            null
        } catch (e: InvalidInputException) {
            e.message
        }
        // The fixed sentence from the pure rules, never the typed text.
        assertEquals("The secret may only contain the letters A-Z and the digits 2-7.", error)
    }

    @Test fun invalidReasonNeverQuotesTheInput() {
        val typed = "ABCD1EFG"
        val error = try {
            TotpEdit.classifyOrThrow(typed, key)
            null
        } catch (e: InvalidInputException) {
            e.message
        }
        assertTrue("reason must be a fixed sentence", error != null && !error.contains(typed))
    }

    @Test fun classifyOrThrowPassesValidVerdictsThrough() {
        assertEquals(TotpInput.Clear, TotpEdit.classifyOrThrow("", key))
        assertEquals(TotpInput.KeepExisting, TotpEdit.classifyOrThrow("", null))
        assertEquals(TotpInput.Base32(key), TotpEdit.classifyOrThrow(key, null))
    }
}
