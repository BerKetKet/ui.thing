package rx.beta.blocker.engine

import java.security.SecureRandom

private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
private const val DIGITS = "0123456789"
private const val SYMBOLS = "!@#%-_."
private const val ALL = LOWER + UPPER + DIGITS + SYMBOLS

/** Shortest length that can still hold one lowercase, one uppercase and one digit (D8). */
const val MIN_GENERATED_PASSWORD_LENGTH = 3

/** Longest password generated (D17). */
const val MAX_GENERATED_PASSWORD_LENGTH = 256

/**
 * D8: [SecureRandom] over letters, digits and `!@#%-_.`, with at least one lowercase letter,
 * one uppercase letter and one digit.
 *
 * [length] is clamped to [MIN_GENERATED_PASSWORD_LENGTH]..[MAX_GENERATED_PASSWORD_LENGTH] (3..256)
 * and never rejected: below 3 the three guaranteed classes would not fit, and the ceiling (D17)
 * keeps a huge value from running out of memory.
 *
 * The temporary array is zeroed; the returned `String` cannot be (the UI contract uses `String`).
 *
 * [random] is a parameter only so tests can inject a source; production code uses the default.
 */
fun generatePassword(length: Int, random: SecureRandom = SecureRandom()): String =
    generatePasswordChars(length, random).useThenWipe { String(it) }

/** Runs [block] on this array and zeroes it afterwards, even if [block] throws. */
internal inline fun <T> CharArray.useThenWipe(block: (CharArray) -> T): T =
    try {
        block(this)
    } finally {
        fill('\u0000')
    }

/**
 * The characters behind [generatePassword]. The caller owns the array and must zero it.
 *
 * The three required characters are drawn first, the rest from the full alphabet, then the whole
 * array is shuffled (Fisher-Yates) so the required characters are not always at the front.
 * `SecureRandom.nextInt(bound)` is unbiased, so no modulo bias is introduced.
 */
internal fun generatePasswordChars(length: Int, random: SecureRandom): CharArray {
    val n = length.coerceIn(MIN_GENERATED_PASSWORD_LENGTH, MAX_GENERATED_PASSWORD_LENGTH)
    val out = CharArray(n)
    out[0] = LOWER[random.nextInt(LOWER.length)]
    out[1] = UPPER[random.nextInt(UPPER.length)]
    out[2] = DIGITS[random.nextInt(DIGITS.length)]
    for (i in 3 until n) out[i] = ALL[random.nextInt(ALL.length)]
    for (i in n - 1 downTo 1) {
        val j = random.nextInt(i + 1)
        val t = out[i]; out[i] = out[j]; out[j] = t
    }
    return out
}
