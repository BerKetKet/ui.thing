package rx.beta.blocker.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import vault.ui.EntryDetail
import vault.ui.EntrySummary
import vault.ui.IncomingItem
import vault.ui.SyncState
import vault.ui.TotpState
import vault.ui.VaultRepository

/**
 * Phase 1 task 5: the real [VaultRepository] on top of [VaultEngine] and [EntryMapper].
 * Reads go through [VaultEngine.read] so they queue with unlock/lock under the engine's
 * single mutex (constraint 6); `save`/`delete` wait for Phase 3; TOTP waits for Phase 4.
 * Phase 2 task 7: `syncState` is the coordinator's real state when one is supplied, and
 * [refreshAfterSync] rebuilds the list after a merge or a replaced local file. No logging,
 * and no password ever stored.
 */
class KdbxVaultRepository(
    private val engine: VaultEngine,
    private val scope: CoroutineScope,
    syncState: StateFlow<SyncState> = MutableStateFlow<SyncState>(SyncState.Offline("Local only")),
) : VaultRepository {

    private val _entries = MutableStateFlow<List<EntrySummary>>(emptyList())

    override val entries: StateFlow<List<EntrySummary>> = _entries

    /**
     * Phase 2 task 7: the caller supplies the coordinator's `state` flow. The default keeps
     * the Phase 1 behavior ("Local only") so a repository built without sync still works.
     */
    override val syncState: StateFlow<SyncState> = syncState

    /** Nothing arrives from the outside world in Phase 1. */
    override val incoming: Flow<IncomingItem> = emptyFlow()

    /** One-shot lock notifications for the host activity, so it can move the gate to Locked. */
    private val _lockEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val lockEvents: SharedFlow<Unit> = _lockEvents

    /**
     * Extra member (not in the interface, per the plan): unlock and then refresh the list.
     * The caller owns [password] and zeroes its copy.
     */
    suspend fun unlock(password: CharArray): VaultEngine.UnlockResult {
        val result = engine.unlock(password)
        if (result == VaultEngine.UnlockResult.Ok) refreshEntries()
        return result
    }

    /** Rebuild the entry list from the open database; empty when it is not open. */
    private suspend fun refreshEntries() {
        _entries.value = engine.read { EntryMapper.summaries(it) } ?: emptyList()
    }

    /**
     * Phase 2 task 7: after a merge or a replaced local file, reload the entry list from
     * the open database. A no-op while locked (an empty list is already correct then);
     * the read queues with unlock/lock under the engine mutex, so it never sees a
     * half-open database. Editing (Phase 3) is untouched: this reads, it never writes.
     */
    suspend fun refreshAfterSync() {
        if (engine.isOpen) refreshEntries()
    }

    override fun entry(id: String): Flow<EntryDetail?> = flow {
        emit(engine.read { EntryMapper.detail(it, id) })
    }

    override suspend fun save(entry: EntryDetail) {
        throw UnsupportedOperationException("Phase 3")
    }

    override suspend fun delete(id: String) {
        throw UnsupportedOperationException("Phase 3")
    }

    /** Phase 1: no TOTP support yet (Phase 4 fills it). */
    override fun totp(id: String): Flow<TotpState> = emptyFlow()

    /**
     * D8: the merged generator. Fully qualified on purpose: inside this class a bare
     * `generatePassword(length)` resolves to this very member and would recurse forever.
     */
    override fun generatePassword(length: Int): String =
        rx.beta.blocker.engine.generatePassword(length)

    /**
     * Non-suspending by the interface. Clears the list immediately (so the UI empties at
     * once), then closes the engine in the scope, then tells the host the vault is locked.
     */
    override fun lock() {
        _entries.value = emptyList()
        scope.launch {
            engine.lock()
            _lockEvents.tryEmit(Unit)
        }
    }
}
