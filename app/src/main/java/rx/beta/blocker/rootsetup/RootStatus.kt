package rx.beta.blocker.rootsetup

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import rx.beta.blocker.autofill.AutofillStatus

/**
 * Phase 6F: the grant checks that need NO root — each in its own function so
 * the rows can be re-read (seeded on Settings open, refreshed after a fix) the
 * honest way, before and after any `su` involvement. None of these can trigger
 * a prompt; none of them is called from a background path.
 *
 * The fixed sentences the rows show come from [RootActions.statusLine] (pure);
 * this file only answers "is it granted?".
 */
object RootStatus {

    /** Digitalis is the system's autofill service right now (reuses the 6B check). */
    fun autofillGranted(context: Context): Boolean = AutofillStatus.isEnabled(context)

    /** The draw-over-apps capability is granted (the SAW appop / Settings.canDrawOverlays). */
    fun overlayGranted(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** The app is on the doze power whitelist (the battery-optimization exemption). */
    fun batteryGranted(context: Context): Boolean {
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * One row's facts for the UI: the action id plus whether it is granted.
     * MainActivity turns these into `RootRowState`s with [RootActions]'s fixed
     * titles and status sentences; nothing variable ever enters the rows.
     */
    fun grantedFor(context: Context, action: RootAction): Boolean = when (action) {
        RootAction.AutofillService -> autofillGranted(context)
        RootAction.OverlayPermission -> overlayGranted(context)
        RootAction.BatteryExemption -> batteryGranted(context)
    }
}
