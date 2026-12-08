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

    FollowSystemPaper()
    var opened by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf<PanelOverlay>(PanelOverlay.None) }
    var incomingItems by remember { mutableStateOf<List<IncomingItem>>(emptyList()) }
    // Phase 3 (plan section 5, task 3): the save/delete failure line inside the edit
    // panel. Fixed text only: exception text is never shown (the engine throws fixed
    // text anyway; this is the UI's own guard).
    var editError by remember { mutableStateOf<String?>(null) }
    // True while a save or delete runs: a second tap must not create a second copy.
    var editBusy by remember { mutableStateOf(false) }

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
                            if (editBusy) return@EditPanel
                            editBusy = true
                            editError = null
                            coroutineScope.launch {
                                // Phase 3 (plan section 5, task 3): close only on success;
                                // on failure keep the overlay open and show the fixed text.
                                // Phase 4: an InvalidInputException's message is a fixed
                                // sentence from the pure rules (never the typed text), so
                                // it alone may be shown; everything else stays fixed text.
                                try {
                                    repository.save(updated)
                                    overlay = PanelOverlay.None
                                } catch (e: InvalidInputException) {
                                    editError = e.message ?: COULD_NOT_SAVE
                                } catch (e: Exception) {
                                    editError = COULD_NOT_SAVE
                                } finally {
                                    editBusy = false
                                }
                            }
                        },
                        onDelete = { id ->
                            if (editBusy) return@EditPanel
                            editBusy = true
                            editError = null
                            coroutineScope.launch {
                                try {
                                    repository.delete(id)
                                    overlay = PanelOverlay.None
                                } catch (e: Exception) {
                                    editError = COULD_NOT_SAVE
                                } finally {
                                    editBusy = false
                                }
                            }
                        },
                        onDismiss = {
                            editError = null
                            overlay = if (entryId != null) {
                                PanelOverlay.Viewing(entryId)
                            } else {
                                PanelOverlay.None
                            }
                        },
                        error = editError,
                        busy = editBusy,
                    )
                }
            }
        }
        if (!opened) ShojiOpen { opened = true }
    }
}

private const val MAX_INCOMING_CHIPS = 3
private const val DEFAULT_GENERATED_PASSWORD_LENGTH = 20

/** Phase 3 (plan section 5, task 3): fixed text; exception text is never shown. */
private const val COULD_NOT_SAVE = "Could not save"
