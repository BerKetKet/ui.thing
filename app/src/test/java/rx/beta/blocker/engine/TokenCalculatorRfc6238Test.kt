package rx.beta.blocker.engine

import com.kunzisoft.keepass.otp.TokenCalculator
import com.kunzisoft.keepass.otp.TokenCalculator.HashAlgorithm
import com.kunzisoft.keepass.utils.CodecUtil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Phase 4 acceptance, host-runnable part: the RFC 6238 Appendix B test vectors, at the
 * engine's own fixed-time API (`getTotpRfc6238Token(secret, period, time, digits, algo)`).
 * `TokenCalculator.kt` imports no Android class (java.security/javax.crypto/java.nio
 * only), so this runs without a device.
 */
class TokenCalculatorRfc6238Test {

    // RFC 6238 Appendix B: the ASCII string "12345678901234567890" as base32.
    private val key = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    private fun tokenAt(timeSeconds: Long): Int =
        TokenCalculator.getTotpRfc6238Token(
            secret = CodecUtil.decodeBase32(key.toCharArray()),
            period = 30,
            time = timeSeconds,
            digits = 8,
            algorithm = HashAlgorithm.SHA1,
        )

    @Test fun rfc6238AppendixB() {
        // (time, expected 8-digit code) from RFC 6238 Appendix B, SHA1, 30 s, 8 digits.
        val vectors = listOf(
            59L to 94287082,
            1111111109L to 7081804,
            1111111111L to 14050471,
            1234567890L to 89005924,
            2000000000L to 69279037,
            20000000000L to 65353130,
        )
        vectors.forEach { (time, expected) ->
            assertEquals("RFC 6238 vector at t=$time", expected, tokenAt(time))
        }
    }

    @Test fun base32KeyDecodesToTwentyBytes() {
        // The engine's own decoder must give the RFC's exact 20-byte key.
        val secret = CodecUtil.decodeBase32(key.toCharArray())
        assertEquals(20, secret.size)
        assertEquals("12345678901234567890", String(secret))
    }

    @Test fun base32RejectsInvalidCharacters() {
        assertThrows(IllegalArgumentException::class.java) {
            CodecUtil.decodeBase32("ABC1".toCharArray()) // '1' is not base32
        }
    }
}
