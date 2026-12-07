package rx.beta.blocker.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vault.ui.EntrySummary

class EntryRulesTest {

    // RFC 6238 test key, public.
    private val key = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    // --- group paths ---

    @Test fun joinUsesSpacedSlash() {
        assertEquals("", joinGroupPath(emptyList()))
        assertEquals("Work", joinGroupPath(listOf("Work")))
        assertEquals("Work / Servers", joinGroupPath(listOf("Work", "Servers")))
    }

    @Test fun splitTrimsAndDropsEmptyParts() {
        assertEquals(emptyList<String>(), splitGroupPath(""))
        assertEquals(emptyList<String>(), splitGroupPath("   "))
        assertEquals(emptyList<String>(), splitGroupPath(" / "))
        assertEquals(listOf("Work", "Servers"), splitGroupPath("  Work  /   Servers "))
        assertEquals(listOf("A", "B"), splitGroupPath("A / / B"))
        assertEquals(listOf("A"), splitGroupPath("/ A /"))
    }

    @Test fun slashWithoutSpacesIsPartOfTheTitle() {
        assertEquals(listOf("TCP/IP"), splitGroupPath("TCP/IP"))
        assertEquals(listOf("Net /dev", "a/ b"), splitGroupPath("Net /dev / a/ b"))
    }

    @Test fun ordinaryPathsRoundTrip() {
        val path = listOf("Work", "TCP/IP", "ቤት")
        assertEquals(path, splitGroupPath(joinGroupPath(path)))
    }

    @Test fun rootEntriesShowTheRootTitle() {
        assertEquals("Passwords", groupLabel(emptyList(), "Passwords"))
        assertEquals("Work", groupLabel(listOf("Work"), "Passwords"))
    }

    @Test fun rootTitleAndBlankResolveToRoot() {
        val existing = listOf(listOf("Passwords"))
        assertEquals(emptyList<String>(), resolveGroupPath("", "Passwords", existing))
        assertEquals(emptyList<String>(), resolveGroupPath("Passwords", "Passwords", existing))
        assertEquals(emptyList<String>(), resolveGroupPath(" Passwords ", "Passwords", existing))
    }

    @Test fun existingTitleContainingSeparatorIsNotSplit() {
        val existing = listOf(listOf("A / B"))
        assertEquals(listOf("A / B"), resolveGroupPath("A / B", "Root", existing))
    }

    @Test fun nestedGroupWinsOverLookalikeTitle() {
        val existing = listOf(listOf("A / B"), listOf("A", "B"))
        assertEquals(listOf("A", "B"), resolveGroupPath("A / B", "Root", existing))
    }

    @Test fun paddedExistingTitleIsFound() {
        val existing = listOf(listOf("Work "))
        assertEquals(listOf("Work "), resolveGroupPath("Work ", "Root", existing))
    }

    @Test fun unknownLabelIsSplit() {
        assertEquals(listOf("New", "Sub"), resolveGroupPath("New / Sub", "Root", listOf(listOf("Old"))))
    }

    // --- sorting ---

    private fun entry(id: String, title: String) = EntrySummary(id, title, "", "")

    @Test fun sortIgnoresCase() {
        val sorted = sortEntries(listOf(entry("1", "beta"), entry("2", "Gamma"), entry("3", "alpha")))
        assertEquals(listOf("alpha", "beta", "Gamma"), sorted.map { it.title })
    }

    @Test fun equalTitlesAreOrderedById_whateverTheInputOrder() {
        val a = entry("a", "Mail")
        val b = entry("b", "mail")
        val c = entry("c", "MAIL")
        for (input in listOf(listOf(a, b, c), listOf(c, b, a), listOf(b, c, a))) {
            assertEquals(listOf("a", "b", "c"), sortEntries(input).map { it.id })
        }
    }

    // --- TOTP input ---

    @Test fun blankClears() {
        assertEquals(TotpInput.Clear, classifyTotpInput("", key))
        assertEquals(TotpInput.Clear, classifyTotpInput(" \n\t ", null))
        assertEquals(TotpInput.Clear, classifyTotpInput("  ", ""))
    }

    @Test fun sameSecretIgnoringSpacesAndCaseKeepsExisting() {
        assertEquals(TotpInput.KeepExisting, classifyTotpInput(key, key))
        assertEquals(TotpInput.KeepExisting, classifyTotpInput(" gezd gnbv gy3t qojq GEZDGNBVGY3TQOJQ ", key))
        assertEquals(TotpInput.KeepExisting, classifyTotpInput(key, key.lowercase().chunked(4).joinToString(" ")))
    }

    @Test fun trailingPaddingIsIgnoredWhenComparingWithTheCurrentSecret() {
        assertEquals(TotpInput.KeepExisting, classifyTotpInput("$key====", key))
        assertEquals(TotpInput.KeepExisting, classifyTotpInput(key, "$key===="))
        assertEquals(TotpInput.KeepExisting, classifyTotpInput("my== ==== ", "MY"))
        assertEquals(TotpInput.KeepExisting, classifyTotpInput("MY", "my======"))
    }

    @Test fun aRealDifferenceIsStillANewSecret() {
        val changed = key.dropLast(1) + "A"
        assertEquals(TotpInput.Base32(changed), classifyTotpInput(changed, key))
        assertEquals(TotpInput.Base32(changed), classifyTotpInput("$changed====", key))
        // One whole character fewer or more, with a still-possible length.
        assertEquals(TotpInput.Base32("MFRGG"), classifyTotpInput("MFRGG===", "MFRG"))
        assertEquals(TotpInput.Base32("MFRG"), classifyTotpInput("MFRG", "MFRGG"))
    }

    @Test fun paddingInTheMiddleIsNotIgnored() {
        assertTrue(classifyTotpInput("MF=RG", "MFRG") is TotpInput.Invalid)
    }

    @Test fun paddingAloneNeverMatches() {
        assertTrue(classifyTotpInput("====", "") is TotpInput.Invalid)
        assertTrue(classifyTotpInput("====", "==") is TotpInput.Invalid)
    }

    @Test fun keepExistingComesBeforeValidation() {
        // Whatever the vault already holds is left alone, even if we would not accept it as new.
        assertEquals(TotpInput.KeepExisting, classifyTotpInput("abc", "ABC"))
    }

    @Test fun otpauthUriIsPassedThroughTrimmed() {
        val uri = "otpauth://totp/Site%3Ame?secret=$key&digits=8"
        assertEquals(TotpInput.OtpAuthUri(uri), classifyTotpInput("  $uri\n", key))
    }

    @Test fun uppercaseSchemeIsNotAUri() {
        assertTrue(classifyTotpInput("OTPAUTH://totp/a?secret=$key") is TotpInput.Invalid)
    }

    @Test fun base32IsNormalized() {
        assertEquals(TotpInput.Base32(key), classifyTotpInput(key.lowercase().chunked(4).joinToString(" ")))
        assertEquals(TotpInput.Base32("MY"), classifyTotpInput("my======"))
        assertEquals(TotpInput.Base32("MY"), classifyTotpInput("MY== ===="))
        assertEquals(TotpInput.Base32(key), classifyTotpInput(key, "AAAAAAAA"))
    }

    @Test fun lengthRuleMatchesTheEngine() {
        for (length in 1..24) {
            val result = classifyTotpInput("A".repeat(length))
            assertEquals("length $length", length % 8 in setOf(0, 2, 4, 5, 7), result is TotpInput.Base32)
        }
    }

    @Test fun badCharactersAreInvalid() {
        // Includes padding in the middle, padding alone, and letters that uppercase into A-Z.
        for (bad in listOf("MY=A", "MY=AA", "====", "ABCDEFG1", "ABCDEFG8", "ABCD-EFGH", "ABCDEFGſ", "ABCDEFGı")) {
            assertTrue(bad, classifyTotpInput(bad) is TotpInput.Invalid)
        }
    }

    // --- secrets never leak ---

    @Test fun reasonsNeverQuoteTheInput() {
        // No word in these inputs occurs in a normal sentence, so any 4-character overlap is a leak.
        val inputs = listOf("${key}1", "${key}A", "${key}A====", "QZ7X!KW4J9", "OTPAUTH://totp/x?secret=$key")
        for (input in inputs) {
            val result = classifyTotpInput(input, key) as TotpInput.Invalid
            val sensitive = if (key in input) key else input
            for (piece in sensitive.windowed(4)) {
                assertFalse(result.reason.contains(piece, ignoreCase = true))
                assertFalse(result.toString().contains(piece, ignoreCase = true))
            }
        }
    }

    @Test fun toStringRedactsSecrets() {
        val base32 = classifyTotpInput(key).toString()
        val uri = classifyTotpInput("otpauth://totp/a?secret=$key").toString()
        assertFalse(base32.contains(key))
        assertFalse(uri.contains(key))
    }
}
