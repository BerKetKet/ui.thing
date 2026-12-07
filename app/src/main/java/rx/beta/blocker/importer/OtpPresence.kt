package rx.beta.blocker.importer

/**
 * "Does the engine read an OTP from this entry?", answered from the entry's custom field names.
 *
 * The importer must never attach a new `otp` field to an entry that already has an OTP in ANY
 * form the engine understands, because the engine reads the `otp` field first and would silently
 * start using the new secret instead of the old one. The forms are the ones
 * `OtpEntryFields.parseFields` tries (database/.../otp/OtpEntryFields.kt):
 *
 *  - `otp`: URI or KeePassXC key-values (`parseOTPUri`, `parseTOTPKeyValues`);
 *  - `TimeOtp-Secret`, `-Hex`, `-Base32`, `-Base64`: KeePass 2.47 TOTP (`parseTOTPFromOfficialField`);
 *  - `TOTP Seed`: plugin field (`parseTOTPFromPluginField`);
 *  - `HmacOtp-Secret`, `-Hex`, `-Base32`, `-Base64`: KeePass 2 HOTP (`parseHOTPFromOfficialField`).
 *
 * The parameter fields (`TimeOtp-Length`, `-Period`, `-Algorithm`, `TOTP Settings`,
 * `HmacOtp-Counter`) are not listed: without a secret field the engine reads no OTP from them,
 * so they alone do not make an entry "have OTP".
 *
 * A secret field counts even when its value is empty or cannot be parsed: the importer then
 * leaves the entry alone (a visible skip) instead of writing next to data it does not understand.
 *
 * These names are DUPLICATED from the engine (it cannot be imported on the host). If the engine
 * gains a form, add it here; the test `OtpPresenceTest` pins the list.
 */
object OtpPresence {

    val SECRET_FIELD_NAMES: Set<String> = setOf(
        "otp",
        "TimeOtp-Secret", "TimeOtp-Secret-Hex", "TimeOtp-Secret-Base32", "TimeOtp-Secret-Base64",
        "TOTP Seed",
        "HmacOtp-Secret", "HmacOtp-Secret-Hex", "HmacOtp-Secret-Base32", "HmacOtp-Secret-Base64",
    )

    /**
     * Field names are matched exactly (case-sensitive). The engine's own field lookup was not
     * read for this, so a differently-cased name would count as "no OTP" here.
     */
    fun hasOtp(fieldNames: Iterable<String>): Boolean = fieldNames.any { it in SECRET_FIELD_NAMES }
}
