package vault.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface VaultRepository {
    val entries: StateFlow<List<EntrySummary>>
    fun entry(id: String): Flow<EntryDetail?>
    suspend fun save(entry: EntryDetail)
    suspend fun delete(id: String)
    fun totp(id: String): Flow<TotpState>
    fun generatePassword(length: Int): String
    val syncState: StateFlow<SyncState>
    val incoming: Flow<IncomingItem>
    fun lock()
}

data class EntrySummary(
    val id: String,
    val title: String,
    val username: String,
    val group: String,
)

data class EntryDetail(
    val id: String,
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val totpSecret: String,
    val group: String,
)

data class TotpState(
    val code: String,
    val secondsRemaining: Int,
    val periodSeconds: Int = 30,
)

/**
 * Phase 4 (plan section 6, task 2): a save rejected because of what the user typed (for
 * example an impossible TOTP secret). Unlike any other failure, its [message] is safe to
 * show: it is one of a few fixed sentences from the pure rules (`classifyTotpInput`) and
 * never contains the typed text or any stored value. Every other save failure keeps
 * showing the fixed "Could not save".
 *
 * The engine layer throws this type (it may subclass it) so the UI can distinguish a
 * rejected input from a failed write without importing engine code (constraint 3).
 */
class InvalidInputException(message: String) : Exception(message)

sealed interface SyncState {
    val text: String

    data class Synced(override val text: String = "Synced") : SyncState
    data class Syncing(override val text: String = "Syncing...") : SyncState
    data class Offline(override val text: String = "Offline") : SyncState
    data class Error(override val text: String) : SyncState
}

enum class CodeSource(val label: String) {
    SMS("SMS"),
    GMAIL("Gmail"),
    VAULT("Vault"),
}

sealed interface IncomingItem {
    val id: String

    data class Code(
        override val id: String,
        val code: String,
        val source: CodeSource,
    ) : IncomingItem

    data class Link(
        override val id: String,
        val url: String,
        val domain: String,
    ) : IncomingItem
}
