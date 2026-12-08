package rx.beta.blocker.engine

import vault.ui.InvalidInputException

/**
 * Phase 4 task 2, the glue between the already-merged pure rules (`classifyTotpInput`,
 * `EntryRules.kt`, tested in `EntryRulesTest`) and the repository's save path. No engine,
 * Android or I/O imports, so it runs in host tests like the rules it wraps.
 *
 * Why this wrapper exists: `classifyTotpInput(raw)` treats blank input as `Clear`, which
 * is right when the user could see the secret in the edit field. But an entry may hold
 * OTP data the field does NOT display — HOTP, Steam, a legacy `TimeOtp-*` arrangement,
 * anything the read side does not surface as `totpSecret`. Blank input there must mean
 * "leave it alone", or every ordinary edit (a typo fix in the title, say) of such an
 * entry would silently destroy OTP data the user never saw. The plan's `KeepExisting`
 * ordering (blank before everything) only protects what the field displays.
 */
object TotpEdit {

    /**
     * What the text in the edit panel's TOTP field means for the entry's stored OTP.
     *
     * @param raw the text exactly as typed in the edit panel's TOTP field.
     * @param currentBase32 the entry's current secret as the read side shows it: the
     *   base32 of a TOTP model, or null when the entry has no displayable TOTP (no OTP
     *   at all, HOTP, or an arrangement the read side does not show).
     */
    fun classify(raw: String, currentBase32: String?): TotpInput =
        when {
            // Blank field on an entry whose OTP is not displayed must not clear it.
            raw.isBlank() && currentBase32 == null -> TotpInput.KeepExisting
            else -> classifyTotpInput(raw, currentBase32)
        }

    /**
     * [classify] for the save path: `Invalid` becomes the user-visible
     * [InvalidInputException] (fixed sentences from the pure rules, safe to show), so the
     * save fails before anything is mutated. The engine side subclasses the UI type, so
     * the UI needs no engine import to catch it.
     */
    fun classifyOrThrow(raw: String, currentBase32: String?): TotpInput =
        when (val verdict = classify(raw, currentBase32)) {
            is TotpInput.Invalid -> throw InvalidInputException(verdict.reason)
            else -> verdict
        }
}
