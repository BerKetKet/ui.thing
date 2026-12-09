package rx.beta.blocker.unlock

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Phase 5B (plan section 7, task 2): UTF-8 conversion between the vault password's
 * CharArray and the ByteArray that AES/GCM encrypts, without creating a String on the
 * way in or out (the UI-boundary limitation in `ARCHITECTURE.md` is why this exists: a
 * String is immutable and would keep the password alive; the codec works through a
 * CharBuffer/ByteBuffer instead and zeroes every intermediate array it creates).
 *
 * Contract:
 * - [encode] / [decode] round-trip every valid UTF-16 input, including non-ASCII
 *   (tested with "pässwörd\u2713"). Unpaired surrogates and invalid UTF-8 are replaced
 *   the same way a String round-trip on this JVM would replace them, never thrown.
 * - Sizing: UTF-8 needs at most 3 bytes per UTF-16 char, and UTF-8 text has at most as
 *   many UTF-16 chars as bytes (a 4-byte sequence is 2 chars), so one buffer per call
 *   is always enough — there is no growth loop and the only intermediate arrays are
 *   the codec's own backing arrays, which are zeroed before returning.
 * - The CALLER owns the arrays it passes in and zeroes them: the activity zeroes the
 *   CharArray copy it hands over, and `BiometricVault` zeroes the plaintext ByteArray
 *   the moment it is used.
 * - Both functions are total (the codecs are configured to REPLACE, never REPORT).
 */
object PasswordBytes {

    /** UTF-8 bytes of [chars], built without ever materializing a String. Never throws. */
    fun encode(chars: CharArray): ByteArray {
        val encoder = StandardCharsets.UTF_8.newEncoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val backing = ByteArray(maxOf(4, chars.size * 3))
        val output = ByteBuffer.wrap(backing)
        val result = encoder.encode(CharBuffer.wrap(chars), output, true)
        if (!result.isUnderflow || !encoder.flush(output).isUnderflow) {
            // Not reachable with the sizing above; fail loud rather than truncate.
            error("PasswordBytes.encode: unexpected coder result")
        }
        val bytes = ByteArray(output.position())
        System.arraycopy(backing, 0, bytes, 0, bytes.size)
        zero(backing)
        return bytes
    }

    /** The UTF-16 chars of the UTF-8 text in [bytes]. Never throws. */
    fun decode(bytes: ByteArray): CharArray {
        val decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        val backing = CharArray(maxOf(2, bytes.size))
        val output = CharBuffer.wrap(backing)
        val result = decoder.decode(ByteBuffer.wrap(bytes), output, true)
        if (!result.isUnderflow || !decoder.flush(output).isUnderflow) {
            // Not reachable with the sizing above; fail loud rather than truncate.
            error("PasswordBytes.decode: unexpected coder result")
        }
        val chars = CharArray(output.position())
        System.arraycopy(backing, 0, chars, 0, chars.size)
        zero(backing)
        return chars
    }

    private fun zero(bytes: ByteArray) {
        java.util.Arrays.fill(bytes, 0.toByte())
    }

    private fun zero(chars: CharArray) {
        java.util.Arrays.fill(chars, '\u0000')
    }
}
