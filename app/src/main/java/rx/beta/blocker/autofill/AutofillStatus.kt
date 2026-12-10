package rx.beta.blocker.autofill

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.autofill.AutofillManager

/**
 * Phase 6B: the Settings row's two facts. Pure plumbing over the framework:
 * [isEnabled] asks the AutofillManager whether THIS app is the enabled provider, and
 * [requestIntent] builds the system intent that lets the owner pick a provider (the
 * data URI must be `package:<our package>`; the framework only lists services whose
 * package it is asked about).
 */
object AutofillStatus {

    /** True when Digitalis is the user's chosen autofill service right now. */
    fun isEnabled(context: Context): Boolean {
        val manager = context.getSystemService(AutofillManager::class.java) ?: return false
        return manager.hasEnabledAutofillServices()
    }

    /**
     * The intent that opens the system's "choose autofill service" screen. The caller
     * catches ActivityNotFoundException: a device without any autofill settings
     * activity (rare, but the card's rule is a fixed sentence, not a crash).
     */
    fun requestIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
            Uri.parse("package:${context.packageName}"),
        )
}
