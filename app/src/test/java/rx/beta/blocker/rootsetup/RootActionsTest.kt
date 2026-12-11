package rx.beta.blocker.rootsetup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6F: the pure action table — command shapes, package-name safety, result
 * interpretation. Host JUnit.
 */
class RootActionsTest {

    private val pkg = "rx.beta.blocker"

    // --- isSafePackageName -------------------------------------------------

    @Test fun acceptsTheRealPackageName() {
        assertTrue(RootActions.isSafePackageName("rx.beta.blocker"))
    }

    @Test fun acceptsSingleSegmentJavaIdentifiers() {
        assertTrue(RootActions.isSafePackageName("a.b"))
        assertTrue(RootActions.isSafePackageName("A.b.c"))
    }

    @Test fun rejectsPackageWithoutADot() {
        // One segment cannot be a package: no dot means it fails the shape.
        assertFalse(RootActions.isSafePackageName("rx"))
        assertFalse(RootActions.isSafePackageName("rxbeta"))
    }

    @Test fun rejectsPackageNameWithSpaceQuoteSemicolonOrDotDot() {
        assertFalse(RootActions.isSafePackageName("rx.beta blocker"))
        assertFalse(RootActions.isSafePackageName("rx.beta\"blocker"))
        assertFalse(RootActions.isSafePackageName("rx.beta;blocker"))
        assertFalse(RootActions.isSafePackageName("rx..beta"))
        assertFalse(RootActions.isSafePackageName("rx.beta..blocker"))
        assertFalse(RootActions.isSafePackageName("../etc/passwd"))
    }

    @Test fun rejectsShellMetacharacters() {
        for (bad in listOf(
            "rx.beta|blocker", "rx.beta&blocker", "rx.beta`blocker", "rx\$beta.blocker",
            "rx.beta>blocker", "rx.beta<blocker", "rx.beta\nblocker", "rx\tbeta.blocker",
        )) {
            assertFalse("must reject: ${bad.replace('\n', ' ')}", RootActions.isSafePackageName(bad))
        }
    }

    @Test fun rejectsSegmentStartingWithADigit() {
        assertFalse(RootActions.isSafePackageName("1rx.beta"))
        assertFalse(RootActions.isSafePackageName("rx.2beta"))
    }

    @Test fun rejectsTooLongName() {
        assertFalse(RootActions.isSafePackageName("a".repeat(120) + ".b" + "a".repeat(140)))
    }

    // --- commandFor: exact lines -------------------------------------------

    @Test fun autofillServiceCommandIsExactlyOneSettingsPutLine() {
        assertEquals(
            listOf("settings put secure autofill_service $pkg/$pkg.autofill.DigitalisAutofillService"),
            RootActions.commandFor(RootAction.AutofillService, pkg),
        )
    }

    @Test fun overlayCommandIsExactlyOneAppopsLine() {
        assertEquals(
            listOf("appops set $pkg SYSTEM_ALERT_WINDOW allow"),
            RootActions.commandFor(RootAction.OverlayPermission, pkg),
        )
    }

    @Test fun batteryCommandIsExactlyOneDumpsysLine() {
        assertEquals(
            listOf("dumpsys deviceidle whitelist +$pkg"),
            RootActions.commandFor(RootAction.BatteryExemption, pkg),
        )
    }

    @Test fun everyCommandStartsWithItsFixedVerbAndCarriesThePackage() {
        val verbs = mapOf(
            RootAction.AutofillService to "settings put secure autofill_service",
            RootAction.OverlayPermission to "appops set",
            RootAction.BatteryExemption to "dumpsys deviceidle whitelist",
        )
        RootAction.entries.forEach { action ->
            val lines = RootActions.commandFor(action, pkg)
            assertEquals("one line for $action", 1, lines.size)
            val line = lines.single()
            assertTrue(
                "$action starts with its fixed verb",
                line.startsWith(verbs.getValue(action) + " "),
            )
            assertTrue("$action mentions the package", line.contains(pkg))
        }
    }

    @Test fun noCommandContainsShellMetacharacters() {
        // The card's allowed alphabet for any command string:
        // letters, digits, space, . / : + - and the double quote.
        val allowed = Regex("[A-Za-z0-9 _./:+\\-\"]*")
        RootAction.entries.forEach { action ->
            RootActions.commandFor(action, pkg).forEach { line ->
                assertTrue(
                    "$action command outside the allowed alphabet: $line",
                    allowed.matches(line),
                )
                assertFalse("$action command must not contain ;", line.contains(";"))
                assertFalse("$action command must not contain |", line.contains("|"))
                assertFalse("$action command must not contain \$", line.contains("$"))
                assertFalse("$action command must not contain a backtick", line.contains("`"))
                assertFalse("$action command must not contain a newline", line.contains("\n"))
            }
        }
    }

    @Test fun commandForThrowsOnUnsafePackageName() {
        for (bad in listOf("", "rx beta", "rx;beta", "../x", "rx", "..", "rx.beta blocker")) {
            assertThrows(IllegalArgumentException::class.java) {
                RootActions.commandFor(RootAction.AutofillService, bad)
            }
        }
    }

    @Test fun packageAppearsExactlyWhereExpected() {
        // AutofillService: pkg appears twice (ComponentName pkg/pkg.class), nowhere else.
        val autofill = RootActions.commandFor(RootAction.AutofillService, pkg).single()
        assertEquals(2, Regex(Regex.escape(pkg)).findAll(autofill).count())
        // Overlay: once.
        val overlay = RootActions.commandFor(RootAction.OverlayPermission, pkg).single()
        assertEquals(1, Regex(Regex.escape(pkg)).findAll(overlay).count())
        // Battery: once, prefixed with +.
        val battery = RootActions.commandFor(RootAction.BatteryExemption, pkg).single()
        assertEquals(1, Regex(Regex.escape(pkg)).findAll(battery).count())
        assertTrue("battery whitelist arg is +pkg", battery.endsWith("+$pkg"))
    }

    // --- statusLine ----------------------------------------------------------

    @Test fun statusLineUsesOnlyTheThreeFixedSentences() {
        assertEquals("On", RootActions.statusLine(granted = true, rootKnown = true))
        assertEquals("On", RootActions.statusLine(granted = true, rootKnown = false))
        assertEquals("On", RootActions.statusLine(granted = true, rootKnown = null))
        assertEquals("Off - needs root", RootActions.statusLine(granted = false, rootKnown = false))
        assertEquals("Off - tap to fix with root", RootActions.statusLine(granted = false, rootKnown = true))
        assertEquals("Off - tap to fix with root", RootActions.statusLine(granted = false, rootKnown = null))
    }

    // --- interpret -----------------------------------------------------------

    @Test fun startFailureMeansRootMissing() {
        val r = interpret(exitCode = null, timedOut = false, startFailed = true)
        assertFalse(r.ok)
        assertTrue(r.rootMissing)
    }

    @Test fun exitCode127MeansRootMissing() {
        val r = interpret(exitCode = 127, timedOut = false, startFailed = false)
        assertFalse(r.ok)
        assertTrue(r.rootMissing)
    }

    @Test fun exitCode126MeansRootMissing() {
        val r = interpret(exitCode = 126, timedOut = false, startFailed = false)
        assertFalse(r.ok)
        assertTrue(r.rootMissing)
    }

    @Test fun timeoutIsNotOkAndNotRootMissing() {
        val r = interpret(exitCode = null, timedOut = true, startFailed = false)
        assertFalse(r.ok)
        assertFalse(r.rootMissing)
    }

    @Test fun exitZeroIsOk() {
        val r = interpret(exitCode = 0, timedOut = false, startFailed = false)
        assertTrue(r.ok)
        assertFalse(r.rootMissing)
    }

    @Test fun otherNonZeroExitIsFailureButRootExists() {
        // e.g. the command ran and was refused: root is present, the fix failed.
        val r = interpret(exitCode = 1, timedOut = false, startFailed = false)
        assertFalse(r.ok)
        assertFalse(r.rootMissing)
    }
}
