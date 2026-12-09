package rx.beta.blocker.unlock

/**
 * Phase 5B (plan section 7, task 4, D21): the decision behind the one-time "Enable
 * fingerprint unlock?" panel. The panel appears after a PASSWORD unlock, only when the
 * fingerprint sensor is available, fingerprint unlock is not already enabled, and the
 * owner has not said "Not now" before. Pure Kotlin, no Android imports.
 */
object BiometricOffer {

    /** True only when [available], not [enabled] and not [declined]. */
    fun shouldOffer(available: Boolean, enabled: Boolean, declined: Boolean): Boolean =
        available && !enabled && !declined
}
