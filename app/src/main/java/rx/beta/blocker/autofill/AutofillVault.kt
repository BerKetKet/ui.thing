package rx.beta.blocker.autofill

import com.kunzisoft.keepass.model.DatabaseInfo
import com.kunzisoft.keepass.otp.OtpTokenType
import com.kunzisoft.keepass.otp.OtpType
import com.kunzisoft.keepass.otp.TokenCalculator
import rx.beta.blocker.AppContainer
import rx.beta.blocker.engine.EntryMapper
import vault.ui.EntryDetail
import java.lang.System.currentTimeMillis
import java.util.UUID

/**
 * Phase 6B + 6C: the autofill layer's read adapter over the SAME engine the activity
 * uses (the process-wide [AppContainer] engine, D23). A separate small class rather
 * than a method on `KdbxVaultRepository` (the card forbids editing it, and the UI's
 * `VaultRepository` interface must not grow an autofill method): the engine's public
 * `read { }` hook is the same door the repository uses, so this adapter owns exactly
 * the reads the fill path needs and nothing else.
 *
 * Reads only: the fill path never writes, so it never touches save/merge and cannot
 * conflict with the sync rules. Every read queues behind unlock/lock on the engine's
 * single mutex (hard constraint 6) and sees either a fully open database or null.
 *
 * Secret handling: [urlEntries] returns only ids, titles, usernames and URLs — never a
 * password — so building the dropdown leaks nothing (6C: they come from the cached
 * index or the cheap `urlRows` walk; a password is never materialized for matching).
 * [credentials] fetches ONE entry's password only at the moment a dataset is actually
 * applied, hands it back as a CharArray the caller zeroes, and the one unavoidable
 * String for `AutofillValue.forText` is made as late as possible, in the service, and
 * never stored anywhere.
 */
class AutofillVault(private val container: AppContainer) {

    /** One entry's credentials at fill time. The caller owns and zeroes [password]. */
    class Credentials(val username: String, val password: CharArray)

    /**
     * The URL index for matching, or null when the vault is locked. Phase 6C (D26):
     * this now serves from [AutofillIndex] when a fresh one exists (one cheap walk per
     * unlock, at most one rebuild per minute when no cheap save signal exists — see
     * [AutofillIndex] for the choice and its reason), and builds through the CHEAP
     * `EntryMapper.urlRows` walk (no [EntryDetail] is built, so no password and no
     * OTP model is ever decoded just to read a URL; this was the 6B slowness: a full
     * detail() per entry, for every entry, on every fill request).
     */
    suspend fun urlEntries(): List<UrlEntry>? {
        // One index per unlock, at most one rebuild per minute (AutofillIndex's rules).
        AutofillIndex.entriesIfFresh(currentTimeMillis())?.let { return it }
        val generation = AutofillIndex.currentGeneration()
        val built = container.engine.read { database -> AutofillIndex.buildFrom(database) }
            ?: return null
        AutofillIndex.store(built, generation, currentTimeMillis())
        return built
    }


    /**
     * The credentials of entry [id], or null when unknown or the vault is locked. The
     * caller owns the returned password array and zeroes it after use.
     */
    suspend fun credentials(id: String): Credentials? {
        val detail: EntryDetail = container.engine.read { database ->
            EntryMapper.detail(database, id)
        } ?: return null
        return Credentials(detail.username, detail.password.toCharArray())
    }

    /**
     * Phase 6E: the ids of visible entries that HAVE a TOTP secret, or null when the
     * vault is locked. The cheap, password-free `EntryMapper.otpIds` walk inside one
     * engine read (the one helper this card added to `EntryMapper`); the ids are
     * exactly the ids `totpCode` below can answer a code for, because both use the
     * same `getOtpElement()` + TOTP + non-null-secret definition.
     */
    suspend fun otpIds(): Set<String>? =
        container.engine.read { database -> EntryMapper.otpIds(database) }

    /**
     * Phase 6E: the CURRENT code of entry [id]'s TOTP, or null when the entry has
     * no usable TOTP, the code is blank, or the vault is locked.
     *
     * NOT a second TOTP implementation: the code is computed through the existing
     * TOTP path `repository.totp(id)` uses — the engine's `entry.getOtpElement()`
     * plus `TokenCalculator.getTotpRfc6238Token(secret, period, now, digits,
     * algorithm)` and `formatTokenString` — which here runs inside one engine read
     * instead of a ticking Flow. The Flow form (`repository.totp(id)`) emits forever
     * (one emission per second); the card's rule for that case is "take the first
     * emission with a timeout", which is equivalent to computing the first tick's
     * value directly: both read the clock once and run the same fixed-time vector
     * API. Reading the element inside the same engine mutex as the otpIds walk
     * keeps the whole OTP answer consistent under one lock (constraint 6), and the
     * single-emission form also avoids Flow's per-second `delay` allocations and a
     * second mutex round-trip inside the fill budget. The differences the ticking
     * loop adds (a STEAM branch, and re-reading the clock every second) do not
     * apply to a one-shot code, and the STEAM branch is reached through the same
     * `OtpTokenType.STEAM -> element.token` mapping as the Flow (Steam codes are
     * still six-or-more-character codes and fill the same box).
     *
     * Secret handling matches `repository.totp(id)`: the element's decoded bytes are
     * `clear()`ed after use (constraint 5), and the resulting code String exists
     * only inside the caller's dataset value, never in any log, extra or cache.
     */
    suspend fun totpCode(id: String): String? {
        val code: String? = container.engine.read { database ->
            val entry = findEntryById(database, id) ?: return@read null
            val element = entry.getOtpElement() ?: return@read null
            try {
                if (element.type != OtpType.TOTP) return@read null
                val secret = element.secret ?: return@read null
                val token: CharArray = when (element.tokenType) {
                    OtpTokenType.STEAM -> element.token
                    else -> TokenCalculator.formatTokenString(
                        TokenCalculator.getTotpRfc6238Token(
                            secret,
                            element.period,
                            System.currentTimeMillis() / 1000L,
                            element.digits,
                            element.algorithm,
                        ),
                        element.digits,
                    )
                }
                try {
                    String(token)
                } finally {
                    token.fill('\u0000') // wipe the temporary copy (constraint 5)
                }
            } finally {
                element.clear() // wipe the decoded secret bytes (constraint 5)
            }
        }
        // Blank (a secret that parsed but formats to nothing) is not a code to fill.
        return code?.takeIf { it.isNotBlank() }
    }

    /** Locate an entry by UUID string inside one engine read (the same id form as [otpIds]). */
    private fun findEntryById(database: DatabaseInfo, id: String): com.kunzisoft.keepass.database.element.Entry? {
        try {
            UUID.fromString(id)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val root = database.rootGroup ?: return null
        var found: com.kunzisoft.keepass.database.element.Entry? = null
        fun walk(group: com.kunzisoft.keepass.database.element.Group) {
            group.getChildEntries().forEach { entry ->
                if (found == null && entry.nodeId.id.toString() == id) found = entry
            }
            group.getChildGroups().forEach { child ->
                if (found == null) walk(child)
            }
        }
        walk(root)
        return found
    }

}
