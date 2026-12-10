package rx.beta.blocker.autofill

import com.kunzisoft.keepass.model.DatabaseInfo
import kotlinx.coroutines.launch
import rx.beta.blocker.AppContainer
import rx.beta.blocker.engine.EntryMapper

/**
 * Phase 6C (D26 speed): the process-wide, in-memory URL index the service answers
 * from while the vault is open, so a fill does not walk the whole database on every
 * request. Holds ONLY ids, titles, usernames and URLs — never a password; passwords
 * are read at tap time straight from the engine, never cached.
 *
 * Lives in a top-level object (like [AutofillFlow]) because the framework may create
 * and destroy the service object between requests, and `AppContainer.kt` is out of
 * scope for this card.
 *
 * Invalidation, in order of reliability:
 * 1. LOCKS: observed through the repository's own `lockEvents` once per process
 *    ([observeLocks]); every lock clears the cache, and a fill only ever runs while
 *    the engine is open, so a stale-after-lock read is impossible.
 * 2. SAVES: there is no cheap save signal a caller can read without editing
 *    `KdbxVaultRepository.kt` (out of scope), so the card's fallback applies — the
 *    index rebuilds when older than [MAX_AGE_MS] (60 s). A save can make the index
 *    up to one minute stale for TITLES/USERS of NEW entries; it can never leak a
 *    password, and a tap still reads the live engine.
 */
object AutofillIndex {

    /** The card's staleness bound when no cheap save signal exists. */
    private const val MAX_AGE_MS = 60_000L

    @Volatile
    private var entries: List<UrlEntry>? = null

    @Volatile
    private var builtAt: Long = 0

    /** Observed locks since the process started (bumped by [observeLocks]). */
    @Volatile
    private var lockCount: Int = 0

    /** The lock generation a caller captured for its cache check. */
    fun currentGeneration(): Int = lockCount

    /**
     * The cached index, or null when it must be (re)built: nothing cached, or it is
     * older than [MAX_AGE_MS]. (The lock case is handled by generation: a caller that
     * captured [currentGeneration] before its read and compares after gets a mismatch
     * answer through [store], because a lock both bumps the generation and clears.)
     */
    fun entriesIfFresh(now: Long): List<UrlEntry>? {
        val cached = entries ?: return null
        if (now - builtAt > MAX_AGE_MS) return null
        return cached
    }

    /**
     * Store a freshly built index tagged with [generation] (captured BEFORE the read):
     * if a lock happened during the build, the store is dropped, so a fill can never
     * use an index built before a lock closed the vault.
     */
    fun store(built: List<UrlEntry>, generation: Int, now: Long) {
        if (generation != lockCount) return // a lock raced the build: drop it
        entries = built
        builtAt = now
    }

    /** Drop the cache entirely (also called from [observeLocks] on every lock). */
    fun clear() {
        entries = null
        builtAt = 0
    }

    /**
     * Start observing the repository's `lockEvents` (once per process, idempotent).
     * Every lock bumps the generation AND clears the cache.
     */
    fun observeLocks(container: AppContainer) {
        if (observing) return
        synchronized(this) {
            if (observing) return
            observing = true
        }
        container.scope.launch {
            container.repository.lockEvents.collect {
                lockCount += 1
                clear()
            }
        }
    }

    @Volatile
    private var observing: Boolean = false

    /**
     * Build the index rows from the open database: the cheap `urlRows` walk (no
     * passwords materialized). The caller runs this INSIDE the engine's read block;
     * the engine mutex keeps the walk consistent.
     */
    fun buildFrom(database: DatabaseInfo): List<UrlEntry> =
        EntryMapper.urlRows(database).map { row ->
            UrlEntry(id = row.id, title = row.title, username = row.username, url = row.url)
        }
}
