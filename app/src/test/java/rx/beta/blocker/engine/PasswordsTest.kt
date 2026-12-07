package rx.beta.blocker.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordsTest {

    private val symbols = "!@#%-_."
    private val allowed = ('a'..'z').toSet() + ('A'..'Z').toSet() + ('0'..'9').toSet() + symbols.toSet()

    private fun hasAllClasses(p: String) =
        p.any { it in 'a'..'z' } && p.any { it in 'A'..'Z' } && p.any { it in '0'..'9' }

    @Test fun length20_hasExactLength_andRequiredClasses() {
        val p = generatePassword(20)
        assertEquals(20, p.length)
        assertTrue(hasAllClasses(p))
    }

    @Test fun onlyUsesTheAllowedAlphabet() {
        repeat(500) { assertTrue(generatePassword(32).all { it in allowed }) }
    }

    @Test fun requiredClassesHoldOnEveryRun_includingTheShortestLength() {
        repeat(3000) {
            assertTrue(hasAllClasses(generatePassword(3)))
            assertTrue(hasAllClasses(generatePassword(8)))
        }
    }

    @Test fun tooShortLengthsAreRaisedToTheMinimum() {
        assertEquals(MIN_GENERATED_PASSWORD_LENGTH, generatePassword(0).length)
        assertEquals(MIN_GENERATED_PASSWORD_LENGTH, generatePassword(-5).length)
        assertEquals(MIN_GENERATED_PASSWORD_LENGTH, generatePassword(1).length)
    }

    @Test fun symbolsActuallyAppear() {
        // 7 of 69 characters are symbols; across 2000 x 20 characters, never seeing one is not plausible.
        val sawSymbol = (1..2000).any { generatePassword(20).any { c -> c in symbols } }
        assertTrue(sawSymbol)
    }

    @Test fun requiredCharsAreNotAlwaysInTheFirstThreeSlots() {
        // Without the shuffle, slot 0 would always be lowercase. Over many runs it must vary.
        val firstChars = (1..500).map { generatePassword(20).first() }
        assertTrue(firstChars.any { it !in 'a'..'z' })
    }

    @Test fun outputsDiffer() {
        assertEquals(200, (1..200).map { generatePassword(20) }.toSet().size)
    }
}
