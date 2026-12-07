package rx.beta.blocker.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

/**
 * Adversarial review of [generatePassword] (D8). The existing tests are statistical and so cannot
 * see a biased shuffle, a symbol that is never produced, or a draw that skips the last character.
 * These tests replace the random source with a scripted one and check the algorithm exactly.
 *
 * Only `nextInt(bound)` may be used: [Scripted] throws on every other way of drawing numbers, so a
 * change to `abs(nextInt()) % n` (modulo bias) fails loudly.
 */
class PasswordsReviewTest {

    private class Scripted(private val rule: (call: Int, bound: Int) -> Int) : SecureRandom() {
        val bounds = ArrayList<Int>()
        override fun nextInt(bound: Int): Int {
            val v = rule(bounds.size, bound)
            bounds += bound
            require(v in 0 until bound) { "script returned $v for bound $bound" }
            return v
        }
        override fun nextInt(): Int = throw AssertionError("only nextInt(bound) may be used")
        override fun nextLong(): Long = throw AssertionError("only nextInt(bound) may be used")
        override fun nextDouble(): Double = throw AssertionError("only nextInt(bound) may be used")
        override fun nextBoolean(): Boolean = throw AssertionError("only nextInt(bound) may be used")
        override fun nextBytes(bytes: ByteArray) = throw AssertionError("only nextInt(bound) may be used")
    }

    private val lower = ('a'..'z').toList()
    private val upper = ('A'..'Z').toList()
    private val digits = ('0'..'9').toList()
    private val symbols = "!@#%-_.".toList()
    private val all = lower + upper + digits + symbols

    private fun hasAllClasses(p: String) =
        p.any { it in lower } && p.any { it in upper } && p.any { it in digits }

    @Test fun drawsAreExactlyTheDocumentedOnes() {
        // 3 class draws, n-3 draws from the 69-character alphabet, then Fisher-Yates bounds n..2.
        val r = Scripted { _, _ -> 0 }
        val p = generatePassword(8, r)
        assertEquals(8, p.length)
        assertEquals(listOf(26, 26, 10, 69, 69, 69, 69, 69, 8, 7, 6, 5, 4, 3, 2), r.bounds)
    }

    @Test fun theLengthFloorIsExactlyThree() {
        for (len in listOf(Int.MIN_VALUE, -1000, -1, 0, 1, 2, 3)) {
            val r = Scripted { _, _ -> 0 }
            assertEquals("length $len", 3, generatePassword(len, r).length)
            assertEquals(listOf(26, 26, 10, 3, 2), r.bounds)
        }
        assertEquals(4, generatePassword(4).length)
        assertEquals(3, MIN_GENERATED_PASSWORD_LENGTH)
    }

    @Test fun everyRequestedLengthIsHonoured() {
        for (len in 3..256) assertEquals(len, generatePassword(len).length)
    }

    @Test fun everyLowerUpperAndDigitIsReachableForItsGuaranteedSlot() {
        // Shuffle draws return bound-1 (j == i, no swap), so output order == draw order.
        val noSwap = { call: Int, bound: Int -> if (call < 3) -1 else bound - 1 }
        val gotLower = HashSet<Char>(); val gotUpper = HashSet<Char>(); val gotDigit = HashSet<Char>()
        for (k in 0 until 26) { val p = generatePassword(3, Scripted { c, b -> if (c == 0) k else noSwap(c, b).coerceAtLeast(0) }); gotLower += p[0] }
        for (k in 0 until 26) { val p = generatePassword(3, Scripted { c, b -> if (c == 1) k else noSwap(c, b).coerceAtLeast(0) }); gotUpper += p[1] }
        for (k in 0 until 10) { val p = generatePassword(3, Scripted { c, b -> if (c == 2) k else noSwap(c, b).coerceAtLeast(0) }); gotDigit += p[2] }
        assertEquals(lower.toSet(), gotLower)
        assertEquals(upper.toSet(), gotUpper)
        assertEquals(digits.toSet(), gotDigit)
    }

    @Test fun everyOneOfTheSixtyNineCharactersIsReachableAndNothingElse() {
        val got = HashSet<Char>()
        for (k in 0 until 69) {
            val p = generatePassword(4, Scripted { c, b -> if (c == 3) k else if (c < 3) 0 else b - 1 })
            got += p[3]
        }
        assertEquals(all.toSet(), got)
        assertEquals(69, got.size)
    }

    @Test fun classGuaranteeHoldsWhateverTheRandomSourceReturns() {
        val sources = listOf<(Int, Int) -> Int>(
            { _, _ -> 0 }, { _, b -> b - 1 }, { c, b -> c % b }, { c, b -> (b - 1 - c % b) },
        )
        for (src in sources) for (n in 3..40) {
            val p = generatePassword(n, Scripted(src))
            assertEquals(n, p.length)
            assertTrue("n=$n $p", hasAllClasses(p))
        }
    }

    /** Walks every possible sequence of shuffle draws (an odometer) for a fixed set of distinct characters. */
    private fun allShuffleOutcomes(n: Int): List<String> {
        val fixed = intArrayOf(0, 1, 2) + IntArray(n - 3) { 62 + it }   // chars: a B 2 ! @ # ...
        val choices = ArrayList<Int>()
        val out = ArrayList<String>()
        while (true) {
            val r = Scripted { call, bound ->
                if (call < n) fixed[call] else {
                    val k = call - n
                    if (k >= choices.size) choices += 0
                    choices[k]
                }
            }
            out += generatePassword(n, r)
            val shuffleBounds = r.bounds.drop(n)
            var i = choices.size - 1
            while (i >= 0 && choices[i] + 1 >= shuffleBounds[i]) i--
            if (i < 0) return out
            choices[i]++
            while (choices.size > i + 1) choices.removeAt(choices.size - 1)
        }
    }

    @Test fun shuffleReachesEveryPermutationExactlyOnce() {
        // A correct Fisher-Yates has n! equally likely outcomes, all different. A biased variant
        // (nextInt(n) every step), Sattolo (nextInt(i)) or a skipped last step does not.
        for (n in 3..6) {
            val outcomes = allShuffleOutcomes(n)
            val factorial = (1..n).fold(1) { a, b -> a * b }
            assertEquals("n=$n outcomes", factorial, outcomes.size)
            assertEquals("n=$n distinct", factorial, outcomes.toSet().size)
        }
    }

    // Was finding P1 in docs/reports/review-pure-code.md; D17 rules that the length is clamped.
    @Test(timeout = 5_000) fun hugeLengthFailsCleanlyOrIsClampedInsteadOfOutOfMemory() {
        assertEquals(256, generatePassword(Int.MAX_VALUE).length)
    }

    @Test fun theLengthCeilingIsExactly256() {
        assertEquals(256, MAX_GENERATED_PASSWORD_LENGTH)
        for (len in listOf(256, 257, 65_536)) {
            assertEquals("length $len", 256, generatePassword(len).length)
        }
    }

    @Test fun useThenWipeZeroesTheArrayAndReturnsTheResult() {
        val chars = generatePasswordChars(12, SecureRandom())
        assertTrue(hasAllClasses(String(chars)))
        val copy = chars.useThenWipe { String(it) }
        assertEquals(12, copy.length)
        assertTrue(hasAllClasses(copy))
        assertTrue(chars.all { it == '\u0000' })
    }

    @Test fun useThenWipeZeroesTheArrayWhenTheBlockThrows() {
        val chars = charArrayOf('a', 'B', '2')
        try {
            chars.useThenWipe<Unit> { throw IllegalStateException() }
        } catch (expected: IllegalStateException) {
        }
        assertTrue(chars.all { it == '\u0000' })
    }
}
