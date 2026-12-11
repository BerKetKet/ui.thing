package rx.beta.blocker.autofill

/**
 * Phase 6E: the pure choice of which matched entries can offer an authenticator code.
 *
 * A two-factor page's dropdown must list only entries that HAVE a TOTP secret — an
 * entry without one cannot provide a code, so offering it would be a dead row. The
 * set of ids that carry an OTP definition is computed by the Android layer through
 * the one helper this phase added to `EntryMapper` (`otpIds`), without decoding any
 * password; this file stays pure and Android-free.
 */
object OtpPick {

    /**
     * Keep only the matches whose id is in [otpIds] (the entries that HAVE a TOTP
     * secret), preserving [matches]'s order exactly. Duplicates in [matches] are
     * preserved as they appear (a caller's ordered, duplicate-free list is the norm;
     * an id appearing twice keeps both rows, faithful to what the caller asked for).
     */
    fun withOtp(matches: List<UrlEntry>, otpIds: Set<String>): List<UrlEntry> =
        matches.filter { it.id in otpIds }
}
