package rx.beta.blocker.engine

import rx.beta.blocker.importer.AegisImportPlan
import rx.beta.blocker.importer.AegisRejection

/**
 * Phase 4B (plan section 6, task 4): the result of applying an [rx.beta.blocker.importer.AegisImportPlan]
 * to the open vault. Counts only — never a secret, issuer, account name or title (the
 * card's rule), so it is safe to show and to log event-wise.
 *
 * Lives in this pure file (not in `AegisImporter.kt`, which imports the engine and so
 * needs the Android SDK) so the message texts below can be built and tested on the host.
 */
data class AegisApplyResult(
    val matched: Int,
    val created: Int,
    val skipped: Int,
    val ambiguous: Int,
    val failed: Int,
)

/**
 * Phase 4B: every fixed sentence the import flow may show. All of them are constants or
 * built from counts, so none can carry a secret, an issuer, an account name or a title.
 * The rejection texts are the exact sentences the task card specifies.
 */
object AegisImportMessages {

    /** The vault is not open; nothing was read or changed. */
    const val LOCKED = "Unlock the vault first"

    /** The stream could not be read at all (gone, revoked, unreadable). Fixed text. */
    const val COULD_NOT_READ = "Could not read that file"

    /** The save failed; the Phase 3 rule applies (kept in memory, retried on next save). */
    const val COULD_NOT_SAVE = "Could not save"

    /** The card's fixed sentence for each [AegisRejection]. */
    fun rejectionText(reason: AegisRejection): String = when (reason) {
        AegisRejection.NOT_JSON -> "That file is not JSON"
        AegisRejection.ENCRYPTED ->
            "That export is encrypted. Export it as plain JSON from Aegis, import it, then delete it."
        AegisRejection.UNSUPPORTED_FORMAT -> "Not an Aegis export"
        AegisRejection.TOO_LARGE -> "File too large"
    }

    /**
     * The confirmation line before applying, counts from the plan only (the card's exact
     * sentence shape). Nothing about any account is shown.
     */
    fun confirmText(plan: AegisImportPlan): String =
        "Will add 2FA to ${plan.matched} entries, create ${plan.created} new entries, " +
            "skip ${plan.skipped} (already have TOTP), ${plan.ambiguous} ambiguous (left alone)"

    /** The result line after applying, counts from [AegisApplyResult] only, including failed. */
    fun resultText(result: AegisApplyResult): String =
        "Added 2FA to ${result.matched} entries, created ${result.created} new entries, " +
            "skipped ${result.skipped} (already had TOTP), ${result.ambiguous} ambiguous " +
            "(left alone), ${result.failed} failed."
}
