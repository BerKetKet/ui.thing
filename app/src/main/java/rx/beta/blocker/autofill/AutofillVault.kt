package rx.beta.blocker.autofill

import com.kunzisoft.keepass.model.DatabaseInfo
import rx.beta.blocker.AppContainer
import rx.beta.blocker.engine.EntryMapper
import vault.ui.EntryDetail

/**
 * Phase 6B: the autofill layer's read adapter over the SAME engine the activity uses
 * (the process-wide [AppContainer] engine, D23). A separate small class rather than a
 * method on `KdbxVaultRepository` (the card forbids editing it, and the UI's
 * `VaultRepository` interface must not grow an autofill method): the engine's public
 * `read { }` hook is the same door the repository uses, so this adapter owns exactly
 * the two reads the fill path needs and nothing else.
 *
 * Reads only: the fill path never writes, so it never touches save/merge and cannot
 * conflict with the sync rules. Every read queues behind unlock/lock on the engine's
 * single mutex (hard constraint 6) and sees either a fully open database or null.
 *
 * Secret handling: [urlEntries] returns only ids, titles, usernames and URLs — never a
 * password — so building the dropdown leaks nothing. [credentials] fetches ONE
 * entry's password only at the moment a dataset is actually applied, hands it back as
 * a CharArray the caller zeroes, and the one unavoidable String for
 * `AutofillValue.forText` is made as late as possible, in the service, and never
 * stored anywhere.
 */
class AutofillVault(private val container: AppContainer) {

    /** One entry's credentials at fill time. The caller owns and zeroes [password]. */
    class Credentials(val username: String, val password: CharArray)

    /**
     * Every visible entry as a [UrlEntry] (id, title, username, url — no password), or
     * null when the vault is locked. One [VaultEngine.read] pass: summaries give the
     * visible entries (Recycle Bin and Templates excluded by EntryMapper's own walk),
     * and each entry's URL comes from `EntryMapper.detail`, a pure function on the
     * same open database (calling it inside the read block re-uses the mutex the
     * wrapper already holds; it touches no engine state).
     */
    suspend fun urlEntries(): List<UrlEntry>? = container.engine.read { database ->
        readEntries(database)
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

    /** The single read behind [urlEntries]; inside the engine mutex. */
    private fun readEntries(database: DatabaseInfo): List<UrlEntry> =
        EntryMapper.summaries(database).map { summary ->
            val detail = EntryMapper.detail(database, summary.id)
            UrlEntry(
                id = summary.id,
                title = summary.title,
                username = summary.username,
                url = detail?.url.orEmpty(),
            )
        }
}
