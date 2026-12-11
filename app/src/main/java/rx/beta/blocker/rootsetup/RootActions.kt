package rx.beta.blocker.rootsetup

/**
 * Phase 6F: the pure table of root-fixable capabilities.
 *
 * Every command here is FIXED TEXT plus the package name — nothing else. The
 * package name passes [isSafePackageName] or the function throws, so no shell
 * metacharacter, quote, redirect or newline can ever reach `su`. [RootShell]
 * executes ONLY what [commandFor] returns: there is no other door.
 */
enum class RootAction(val id: String) {
    /** Set Digitalis as the system's autofill service (the `autofill_service` secure setting). */
    AutofillService("autofill"),

    /** Allow the draw-over-apps appop (the same grant the Settings toggle makes). */
    OverlayPermission("overlay"),

    /** Put the app on the doze power whitelist (battery-optimization exemption). */
    BatteryExemption("battery"),
}

/**
 * The Android-free half of the table: each action's exact shell command and the
 * fixed sentences the rows show. [RootStatus] (the Android half) reads the real
 * grants; this file decides what a fix RUNS and what the row SAYS.
 */
object RootActions {

    /**
     * `[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+` — at least two dot-joined
     * Java identifier segments, at most 255 chars. This rejects every shell
     * metacharacter by construction (spaces, quotes, `;`, `&`, `|`, `$`, backtick,
     * newline, redirects, `..`) because none of them can appear inside it.
     */
    fun isSafePackageName(packageName: String): Boolean {
        if (packageName.length > 255) return false
        return packageName.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))
    }

    /**
     * The exact command lines for [action]. The ONLY variable is [packageName],
     * which must pass [isSafePackageName]. Fixed verbs, fixed arguments, one
     * command per list entry; the runner joins them with `&&` inside one `su -c`.
     *
     * AutofillService writes the flattened ComponentName the framework itself
     * parses (`ComponentName.unflattenFromString`), so it must be the REAL
     * package and the REAL service class from the manifest, not a guess.
     */
    fun commandFor(action: RootAction, packageName: String): List<String> {
        require(isSafePackageName(packageName)) {
            "unsafe package name"
        }
        return when (action) {
            RootAction.AutofillService -> listOf(
                "settings put secure autofill_service $packageName/$packageName.autofill.DigitalisAutofillService",
            )
            RootAction.OverlayPermission -> listOf(
                "appops set $packageName SYSTEM_ALERT_WINDOW allow",
            )
            RootAction.BatteryExemption -> listOf(
                "dumpsys deviceidle whitelist +$packageName",
            )
        }
    }

    /** The fixed row title (never a variable, never command output). */
    fun titleFor(action: RootAction): String = when (action) {
        RootAction.AutofillService -> "Autofill service"
        RootAction.OverlayPermission -> "Draw over other apps"
        RootAction.BatteryExemption -> "Battery optimization exemption"
    }

    /**
     * The fixed status sentences. [rootKnown] is null before the first "Check
     * root" tap (no claim is made), false when root was denied or is absent,
     * true when the device has root. Fixed words only — never the grant state of
     * another row, never `su` output.
     */
    fun statusLine(granted: Boolean, rootKnown: Boolean?): String = when {
        granted -> "On"
        rootKnown == false -> "Off - needs root"
        else -> "Off - tap to fix with root"
    }
}

/**
 * What one `su` invocation came back with, reduced to exactly what the UI may
 * know: did it work, and if not, was the reason that root itself is missing
 * (start failure, or `su` exit code 127 or 126 — command-not-found or
 * not-executable, which is what an unrooted phone's absent `su` binary looks
 * like). No exit code, no output text, no exception message ever leaves here.
 */
data class RootResult(val ok: Boolean, val rootMissing: Boolean)

/**
 * Interpret one `su` run. The branch table:
 *  - start failure or exit code 127 or 126 -> rootMissing (no usable `su`);
 *  - timeout -> not ok, not rootMissing (root was there, the run hung);
 *  - exit code 0 -> ok.
 */
fun interpret(exitCode: Int?, timedOut: Boolean, startFailed: Boolean): RootResult = when {
    startFailed -> RootResult(ok = false, rootMissing = true)
    timedOut -> RootResult(ok = false, rootMissing = false)
    exitCode == 127 || exitCode == 126 -> RootResult(ok = false, rootMissing = true)
    exitCode == 0 -> RootResult(ok = true, rootMissing = false)
    else -> RootResult(ok = false, rootMissing = false)
}
