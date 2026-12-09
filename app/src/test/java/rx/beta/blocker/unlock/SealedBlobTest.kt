package rx.beta.blocker.unlock

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Phase 5B (plan section 7, task 2, D21): host tests for the hex codec that stores the
 * biometric blob's IV and ciphertext. Round trips (including empty), lowercase output,
 * odd-length and bad-character rejections, and prefix-ambiguity checks.
 */
class SealedBlobTest {

    @Test fun roundTripEmpty() {
        assertEquals("", SealedBlob.toHex(ByteArray(0)))
        assertArrayEquals(ByteArray(0), SealedBlob.fromHex("")!!)
    }

    @Test fun roundTripKnownValues() {
        // 00, 0f, f0, ff and a realistic 12-byte GCM IV.
        for (bytes in arrayOf(
            byteArrayOf(0x00, 0x0F, (0xF0).toByte(), (0xFF).toByte()),
            byteArrayOf((0xDE).toByte(), (0xAD).toByte(), (0xBE).toByte(), (0xEF).toByte()),
            byteArrayOf(
                0x01, 0x23, 0x45, 0x67, (0x89).toByte(), (0xAB).toByte(),
                (0xCD).toByte(), (0xEF).toByte(), 0x00, (0xFF).toByte(), 0x7E, 0x18,
            ),
        )) {
            val hex = SealedBlob.toHex(bytes)
            assertArrayEquals(bytes, SealedBlob.fromHex(hex)!!)
        }
    }

    @Test fun everyByteEveryLengthRoundTrips() {
        // A pseudo-random sweep over all byte values and a few lengths.
        var seed = 1L
        repeat(50) { i ->
            val size = i % 17
            val bytes = ByteArray(size) { _ ->
                seed = seed * 6364136223846793005L + 1442695040888963407L
                (seed ushr 33).toByte()
            }
            assertArrayEquals(bytes, SealedBlob.fromHex(SealedBlob.toHex(bytes))!!)
        }
    }

    @Test fun outputIsLowercase() {
        val hex = SealedBlob.toHex(byteArrayOf((0xAB).toByte(), (0xCD).toByte(), (0xEF).toByte(), 0x10))
        assertEquals("abcdef10", hex)
        assertEquals(hex, hex.lowercase())
    }

    @Test fun fromHexAcceptsUppercase() {
        assertArrayEquals(byteArrayOf((0xAB).toByte(), 0x10), SealedBlob.fromHex("aB10")!!)
        assertArrayEquals(byteArrayOf((0xAB).toByte(), 0x10), SealedBlob.fromHex("AB10")!!)
    }

    @Test fun oddLengthIsNull() {
        for (text in arrayOf("0", "abc", "012", "00000")) {
            assertNull(text, SealedBlob.fromHex(text))
        }
    }

    @Test fun badCharacterIsNull() {
        for (text in arrayOf("0g", "zz", "0 1", "0x", "h0", "0-1", "\n01", "0é")) {
            assertNull(text, SealedBlob.fromHex(text))
        }
    }

    @Test fun distinctLengthsNeverCollapse() {
        // 1 byte of zeros is "00", 2 bytes are "0000": the codec must not lose a prefix.
        assertEquals(1, SealedBlob.fromHex("00")!!.size)
        assertEquals(2, SealedBlob.fromHex("0000")!!.size)
        assertArrayEquals(ByteArray(2), SealedBlob.fromHex("0000")!!)
    }
}
