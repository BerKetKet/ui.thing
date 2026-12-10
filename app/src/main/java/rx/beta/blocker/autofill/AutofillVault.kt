package rx.beta.blocker.autofill

import com.kunzisoft.keepass.model.DatabaseInfo
import rx.beta.blocker.AppContainer
import rx.beta.blocker.engine.EntryMapper
import vault.ui.EntryDetail
import java.lang.System.currentTimeMillis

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
     * Drop the URL index (the vault locked, or a save just changed the entries). The
     * next fill rebuilds it.
     */
    fun invalidateIndex() = AutofillIndex.clear()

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

}
