package vault.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.launch

private sealed interface PanelOverlay {
    data object None : PanelOverlay
    data class Viewing(val entryId: String) : PanelOverlay
    data class Editing(val entryId: String?) : PanelOverlay
}

@Composable
fun VaultRoot(
    repository: VaultRepository,
    settingsState: SettingsUiState,
    settingsCallbacks: SettingsCallbacks,
    onCopyText: (label: String, value: String) -> Unit,
    onOpenLink: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onFill: (EntryDetail) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries by repository.entries.collectAsState()
    val syncState by repository.syncState.collectAsState()
    val coroutineScope = rememberCoroutineScope()

    var showSettings by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf<PanelOverlay>(PanelOverlay.None) }
    var incomingItems by remember { mutableStateOf<List<IncomingItem>>(emptyList()) }

    LaunchedEffect(repository) {
        repository.incoming.collect { item ->
            incomingItems = (incomingItems + item).takeLast(MAX_INCOMING_CHIPS)
        }
    }

    val existingGroups = remember(entries) {
        entries.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
    }

    if (showSettings) {
        SettingsScreen(
            state = settingsState,
            callbacks = settingsCallbacks,
            onBack = { showSettings = false },
            modifier = modifier,
        )
        return
    }

    Box(modifier = modifier.fillMaxSize()) {
        HomeScreen(
            entries = entries,
            syncState = syncState,
            incomingItems = incomingItems,
            onEntryClick = { id -> overlay = PanelOverlay.Viewing(id) },
            onNewEntry = { overlay = PanelOverlay.Editing(entryId = null) },
            onLock = { repository.lock() },
            onOpenSettings = { showSettings = true },
            onCopyIncomingCode = { code -> onCopyText("code", code) },
            onOpenIncomingLink = onOpenLink,
            onCopyIncomingLink = onCopyLink,
            onDismissIncoming = { id ->
                incomingItems = incomingItems.filterNot { it.id == id }
            },
        )

        when (val currentOverlay = overlay) {
            PanelOverlay.None -> Unit

            is PanelOverlay.Viewing -> {
                val entryFlow = remember(repository, currentOverlay.entryId) {
                    repository.entry(currentOverlay.entryId)
                }
                val totpFlow = remember(repository, currentOverlay.entryId) {
                    repository.totp(currentOverlay.entryId)
                }
                val detail by entryFlow.collectAsState(initial = null)
                val totp by totpFlow.collectAsState(initial = null)

                val currentDetail = detail
                if (currentDetail != null) {
                    EntryPanel(
                        entry = currentDetail,
                        totp = totp,
                        onCopy = onCopyText,
                        onEdit = { overlay = PanelOverlay.Editing(currentDetail.id) },
                        onFill = onFill,
                        onDismiss = { overlay = PanelOverlay.None },
                    )
                }
            }

            is PanelOverlay.Editing -> {
                val entryId = currentOverlay.entryId
                val detail = if (entryId != null) {
                    val entryFlow = remember(repository, entryId) {
                        repository.entry(entryId)
                    }
                    entryFlow.collectAsState(initial = null).value
                } else {
                    null
                }

                if (entryId == null || detail != null) {
                    EditPanel(
                        initialEntry = detail,
                        existingGroups = existingGroups,
                        onGeneratePassword = { repository.generatePassword(DEFAULT_GENERATED_PASSWORD_LENGTH) },
                        onSave = { updated ->
                            coroutineScope.launch {
                                repository.save(updated)
                                overlay = PanelOverlay.None
                            }
                        },
                        onDelete = { id ->
                            coroutineScope.launch {
                                repository.delete(id)
                                overlay = PanelOverlay.None
                            }
                        },
                        onDismiss = {
                            overlay = if (entryId != null) {
                                PanelOverlay.Viewing(entryId)
                            } else {
                                PanelOverlay.None
                            }
                        },
                    )
                }
            }
        }
    }
}

private const val MAX_INCOMING_CHIPS = 3
private const val DEFAULT_GENERATED_PASSWORD_LENGTH = 20
