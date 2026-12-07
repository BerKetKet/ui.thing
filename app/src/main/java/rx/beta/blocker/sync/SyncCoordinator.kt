package rx.beta.blocker.sync

import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import vault.ui.SyncState

/**
 * The local vault file, seen from the sync code. Implemented on Android by a small class over
 * `filesDir/master.keepass.kdbx` and `filesDir/master.tmp`; faked in tests.
 */
interface LocalVaultStore {
    /** Lowercase hex MD5 of the local vault file, or null if there is none. */
    fun currentHash(): String?

    /** The whole local vault file. Only called when it exists. */
    fun read(): ByteArray

    /** Write [bytes] to the temporary file (not the vault). */
    fun writeTemp(bytes: ByteArray)

    /** Rename the temporary file over the vault file. */
    fun commitTemp()

    /** Delete the temporary file, if any. Never throws for a missing file. */
    fun discardTemp()
}

/**
 * The engine side of a merge. [mergeIntoOpenVault] merges [incoming] (the remote file's bytes)
 * into the open database and saves the result to the local vault file. It throws if the merge
 * fails; it must leave the local file as it was in that case.
 */
interface VaultMerger {
    /** True while the vault is open in memory (D5: a merge needs its key). */
    val isUnlocked: Boolean

    suspend fun mergeIntoOpenVault(incoming: ByteArray)
}

/** Time source, split in two so tests need neither a real clock nor a time zone. */
interface SyncClock {
    fun nowMs(): Long

    /** Local wall-clock text such as "12:41". */
    fun formatTime(ms: Long): String
}

/** What survives between runs: the hash of the last synced file, and the last conflicted file. */
interface SyncStateStore {
    /** Hash at the last successful sync (the planner's `base`). */
    var baseHash: String?

    /** Hash of the local file for which a conflict copy was already uploaded (D10). */
    var conflictHash: String?
}

/**
 * Runs the [SyncPlan] chosen by [SyncPlanner]. Pure Kotlin: the outside world is reached only
 * through [SyncProvider], [LocalVaultStore], [VaultMerger], [SyncClock] and [SyncStateStore].
 *
 * One [Mutex] covers a whole run (EXECUTION-PLAN section 0, constraint 6), so two triggers
 * (unlock and foreground, say) never interleave; the second simply waits and then runs.
 *
 * Failures become plain-text [SyncState]s. Exception text is never shown or kept: the provider's
 * exceptions carry no useful text anyway, and anything unexpected becomes "Sync failed".
 * Nothing here logs. Vault bytes and hashes are never put into state text.
 */
class SyncCoordinator(
    private val provider: SyncProvider,
    private val local: LocalVaultStore,
    private val merger: VaultMerger,
    private val clock: SyncClock,
    private val store: SyncStateStore,
    private val remotePath: String = DEFAULT_REMOTE_PATH,
    /** False while there are no stored credentials: a run then does nothing at all. */
    private val canSync: () -> Boolean = { true },
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<SyncState>(SyncState.Synced())

    val state: StateFlow<SyncState> = mutableState.asStateFlow()

    @Volatile
    var mergePending: Boolean = false
        private set

    /** Run one sync now. Returns the resulting state (also published in [state]). */
    suspend fun sync(): SyncState = mutex.withLock {
        if (!canSync()) return@withLock mutableState.value
        val before = mutableState.value
        mutableState.value = SyncState.Syncing()
        try {
            val result = runWithRetry()
            mutableState.value = result
            result
        } catch (e: CancellationException) {
            mutableState.value = before
            throw e
        }
    }

    /**
     * Call right after the vault is unlocked. A merge that was deferred (D5) now plans as
     * MergeThenUpload and runs; a plain sync also runs, since unlocking is a sync trigger.
     */
    suspend fun onUnlocked(): SyncState = sync()

    // One retry when the remote moved under us or the local file changed under us.
    private suspend fun runWithRetry(): SyncState {
        repeat(MAX_ATTEMPTS) {
            try {
                return runOnce()
            } catch (e: Retry) {
                // loop: plan again from fresh hashes
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return mapError(e)
            }
        }
        return SyncState.Error("Koofr changed while syncing, will retry")
    }

    private suspend fun runOnce(): SyncState {
        val mine = local.currentHash()
        val remote = provider.remoteVersion(remotePath)?.lowercase()
        val plan = SyncPlanner.plan(
            mine = mine,
            base = store.baseHash,
            remote = remote,
            unlocked = merger.isUnlocked,
        )
        mergePending = plan is SyncPlan.DeferMergeUntilUnlock
        return when (plan) {
            SyncPlan.NothingToDo -> synced()
            is SyncPlan.RememberHash -> {
                store.baseHash = plan.hash
                synced()
            }
            SyncPlan.MissingRemote ->
                SyncState.Error("The vault is missing on Koofr, nothing was uploaded")
            SyncPlan.DeferMergeUntilUnlock ->
                SyncState.Synced("Koofr has changes, they will merge after unlock")
            SyncPlan.DownloadFresh, SyncPlan.ReplaceLocalFromRemote -> {
                if (remote == null) SyncState.Error("No vault on Koofr at $remotePath")
                else replaceLocal(mine, remote)
            }
            SyncPlan.CreateRemote -> createRemote()
            is SyncPlan.Upload -> upload(plan.expected)
            is SyncPlan.MergeThenUpload -> mergeThenUpload(plan.expected)
        }
    }

    private suspend fun replaceLocal(mine: String?, remote: String): SyncState {
        val bytes = provider.download(remotePath)
        if (md5Hex(bytes) != remote) return SyncState.Error("Download was damaged, try again")
        local.writeTemp(bytes)
        try {
            // The temp file is written; has anything moved while we downloaded?
            if (local.currentHash() != mine || merger.isUnlocked) throw Retry()
            local.commitTemp()
        } catch (e: Exception) {
            // any way out but the rename leaves no half-finished temp file behind
            local.discardTemp()
            throw e
        }
        store.baseHash = remote
        return synced()
    }

    private suspend fun createRemote(): SyncState {
        val bytes = local.read()
        val hash = md5Hex(bytes)
        val stored = try {
            provider.create(remotePath, bytes)
        } catch (e: SyncException.AlreadyExists) {
            throw Retry()
        }
        if (stored.lowercase() != hash) return SyncState.Error("Upload could not be verified")
        store.baseHash = hash
        return synced()
    }

    private suspend fun upload(expected: String): SyncState {
        val bytes = local.read()
        val hash = md5Hex(bytes)
        return uploadGuarded(bytes, hash, expected)
    }

    private suspend fun uploadGuarded(bytes: ByteArray, hash: String, expected: String): SyncState {
        val stored = try {
            provider.upload(remotePath, bytes, expected)
        } catch (e: SyncException.Conflict) {
            throw Retry()
        }
        if (stored.lowercase() != hash) return SyncState.Error("Upload could not be verified")
        store.baseHash = hash
        return synced()
    }

    private suspend fun mergeThenUpload(remote: String): SyncState {
        val incoming = provider.download(remotePath)
        if (md5Hex(incoming) != remote) return SyncState.Error("Download was damaged, try again")
        val mineBefore = local.read()
        try {
            merger.mergeIntoOpenVault(incoming)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return conflictCopy(mineBefore)
        }
        val merged = local.read()
        return uploadGuarded(merged, md5Hex(merged), remote)
    }

    // D10: only a failed merge makes a conflict copy, and only once per local hash.
    private suspend fun conflictCopy(mineBytes: ByteArray): SyncState {
        val hash = md5Hex(mineBytes)
        if (store.conflictHash != hash) {
            provider.create(conflictPath(remotePath, clock.nowMs()), mineBytes)
            store.conflictHash = hash
        }
        return SyncState.Error(CONFLICT_MESSAGE)
    }

    private fun synced(): SyncState = SyncState.Synced("Synced " + clock.formatTime(clock.nowMs()))

    private fun mapError(e: Exception): SyncState = when (e) {
        is SyncException.Offline -> SyncState.Offline("Offline")
        is SyncException.Unauthorized -> SyncState.Error("Wrong Koofr password")
        is SyncException.RateLimited -> SyncState.Error("Koofr is rate limiting, try later")
        is SyncException.Conflict, is SyncException.AlreadyExists ->
            SyncState.Error("Koofr changed while syncing, will retry")
        else -> SyncState.Error("Sync failed")
    }

    /** Internal signal: plan again from fresh hashes. Never escapes [runWithRetry]. */
    private class Retry : Exception("retry")

    companion object {
        const val DEFAULT_REMOTE_PATH = "/keepass/master.keepass.kdbx"
        const val CONFLICT_MESSAGE = "Conflict: your version was saved as a copy on Koofr"
        private const val MAX_ATTEMPTS = 2

        /** `/keepass/master.keepass.kdbx` at 123 ms becomes `/keepass/master.keepass.conflict-123.kdbx`. */
        fun conflictPath(remotePath: String, nowMs: Long): String =
            remotePath.substringBeforeLast('/', "") + "/master.keepass.conflict-$nowMs.kdbx"

        fun md5Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("MD5").digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
