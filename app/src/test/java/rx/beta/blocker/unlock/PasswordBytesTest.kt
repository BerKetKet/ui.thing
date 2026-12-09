package rx.beta.blocker.unlock

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 5B (plan section 7, task 2): host tests for the String-free UTF-8 codec between
 * the password's CharArray and the ByteArray that GCM encrypts. Round trips including
 * empty, non-ASCII ("pässwörd\u2713"), a 256-character password, astral-plane text
 * (surrogate pairs), and agreement with the JVM's own String-based UTF-8 for valid text.
 */
class PasswordBytesTest {

    @Test fun roundTripEmpty() {
        assertArrayEquals(ByteArray(0), PasswordBytes.encode(CharArray(0)))
        assertArrayEquals(CharArray(0), PasswordBytes.decode(ByteArray(0)))
    }

    @Test fun roundTripAscii() {
        val chars = "correct horse battery staple".toCharArray()
        assertArrayEquals(chars, PasswordBytes.decode(PasswordBytes.encode(chars)))
    }

    @Test fun roundTripNonAscii() {
        // The card's example, plus CJK, Arabic and an emoji (a surrogate pair).
        for (text in listOf("pässwörd✓", "密码", "كلمة السر", "🔑🔑🔑", "a\u0000b")) {
            val chars = text.toCharArray()
            assertArrayEquals(text, chars, PasswordBytes.decode(PasswordBytes.encode(chars)))
        }
    }

    @Test fun agreesWithTheJvmsUtf8() {
        for (text in listOf("", "pässwörd✓", "🔑", "Ω≈ç√∫˜µ≤≥÷")) {
            val chars = text.toCharArray()
            val expected = text.toByteArray(Charsets.UTF_8)
            val actual = PasswordBytes.encode(chars)
            assertArrayEquals(text, expected, actual)
        }
    }

    @Test fun roundTrip256Characters() {
        val chars = StringBuilder().apply {
            repeat(256) { i ->
                when (i % 4) {
                    0 -> append('a' + 'z' - 'a' - (i % 26))
                    1 -> append('0' + (i % 10))
                    2 -> append('ä')
                    3 -> append('✓')
                }
            }
        }.toString().toCharArray()
        assertEquals(256, chars.size)
        assertArrayEquals(chars, PasswordBytes.decode(PasswordBytes.encode(chars)))
    }

    @Test fun roundTripRandomSweep() {
        // Pseudo-random UTF-16, including unpaired surrogates (replaced, like a String
        // round trip would), over a spread of lengths.
        var seed = 42L
        repeat(64) { i ->
            val size = i % 24
            val chars = CharArray(size) { _ ->
                seed = seed * 6364136223846793005L + 1442695040888963407L
                ((seed ushr 33).toInt() and 0xFFFF).toChar()
            }
            val reference = String(chars).toByteArray(Charsets.UTF_8)
            val encoded = PasswordBytes.encode(chars)
            assertArrayEquals("sweep $i", reference, encoded)
            // And back: matching what the JVM would decode the same bytes into.
            assertArrayEquals("sweep decode $i", String(reference).toCharArray(), PasswordBytes.decode(encoded))
        }
    }

    @Test fun decodeNeverThrowsOnGarbage() {
        var seed = 7L
        repeat(32) { i ->
            seed = seed * 6364136223846793005L + 1442695040888963407L
            val bytes = ByteArray(i + 1) { ((seed ushr 33).toInt() and 0xFF).toByte() }
            val decoded = PasswordBytes.decode(bytes)
            assertEquals(i + 1, decoded.size.coerceAtMost(bytes.size))
        }
    }

    @Test fun longTextEncodesInOnePass() {
        // 10,000 chars of a 3-byte character: forces the sizing guarantee to hold.
        val chars = CharArray(10_000) { '✓' }
        assertArrayEquals(chars, PasswordBytes.decode(PasswordBytes.encode(chars)))
        assertTrue(PasswordBytes.encode(chars).size == 30_000)
    }
}
