package rx.beta.blocker.unlock

/**
 * Phase 5B (plan section 7, task 2, D21): the hex codec for the biometric blob's two
 * stored fields, the GCM IV and the ciphertext. Pure Kotlin, no Android imports, so it
 * runs in host JUnit tests next to [SealedBlobTest] (the reason it is hex and not
 * Base64: `android.util.Base64` does not exist on the host, D21).
 *
 * Contract:
 * - [toHex] is lowercase, two characters per byte, `""` for an empty array.
 * - [fromHex] is total: it never throws. It returns `null` for an odd-length input or
 *   any character that is not a hex digit, and accepts lowercase and uppercase alike
 *   (so an `adb shell` hand-edit or an uppercase paste still reads back).
 * - [toHex] then [fromHex] round-trips exactly, including the empty array.
 */
object SealedBlob {

    private const val HEX = "0123456789abcdef"

    /** Lowercase hex, two characters per byte; `""` for an empty array. Never throws. */
    fun toHex(bytes: ByteArray): String {
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4])
            out.append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    /**
     * The inverse of [toHex], or `null` when [text] is not valid hex: odd length, or any
     * character outside `0-9`, `a-f`, `A-F`. Never throws.
     */
    fun fromHex(text: String): ByteArray? {
        if (text.length % 2 != 0) return null
        val out = ByteArray(text.length / 2)
        var hi = -1
        for ((index, c) in text.withIndex()) {
            val v = when (c) {
                in '0'..'9' -> c - '0'
                in 'a'..'f' -> c - 'a' + 10
                in 'A'..'F' -> c - 'A' + 10
                else -> return null
            }
            if (index % 2 == 0) {
                // Keep the high nibble for the next character.
                hi = v
            } else {
                out[index / 2] = ((hi shl 4) or v).toByte()
                hi = -1
            }
        }
        return out
    }
}
