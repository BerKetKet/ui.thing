package vault.ui

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun HomeScreen(
    entries: List<EntrySummary>,
    syncState: SyncState,
    incomingItems: List<IncomingItem>,
    onEntryClick: (String) -> Unit,
    onNewEntry: () -> Unit,
    onLock: () -> Unit,
    onOpenSettings: () -> Unit,
    onCopyIncomingCode: (String) -> Unit,
    onOpenIncomingLink: (String) -> Unit,
    onCopyIncomingLink: (String) -> Unit,
    onDismissIncoming: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedGroup by remember { mutableStateOf(ALL_GROUP) }
    var searchQuery by remember { mutableStateOf("") }

    val groups = remember(entries) {
        listOf(ALL_GROUP) + entries.map { it.group }.filter { it.isNotBlank() }.distinct().sorted()
    }

    val effectiveGroup = if (selectedGroup in groups) selectedGroup else ALL_GROUP

    val filteredEntries = remember(entries, effectiveGroup, searchQuery) {
        val query = searchQuery.trim()
        entries.filter { item ->
            val groupMatch = effectiveGroup == ALL_GROUP || item.group == effectiveGroup
            val queryMatch = query.isEmpty() ||
                item.title.contains(query, ignoreCase = true) ||
                item.username.contains(query, ignoreCase = true)
            groupMatch && queryMatch
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .washi(seed = "home"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding(),
        ) {
            GroupChipRow(
                groups = groups,
                selectedGroup = effectiveGroup,
                onSelectGroup = { selectedGroup = it },
            )
            VaultDivider()

            if (filteredEntries.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 48.dp),
                ) {
                    BasicText(
                        text = if (searchQuery.isBlank()) "No entries" else "No matching entries",
                        style = TextStyle(
                            color = VaultColors.TextSecondary,
                            fontSize = 14.sp,
                            fontFamily = VaultType.family,
                        ),
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 264.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize().testTag("entry_list"),
                ) {
                    items(items = filteredEntries, key = { it.id }) { entry ->
                        EntryRow(entry = entry, onClick = { onEntryClick(entry.id) })
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 600.dp)
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IncomingChipStack(
                items = incomingItems,
                onCopyCode = onCopyIncomingCode,
                onOpenLink = onOpenIncomingLink,
                onCopyLink = onCopyIncomingLink,
                onDismiss = onDismissIncoming,
            )

            BottomThumbControls(
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                syncState = syncState,
                onNewEntry = onNewEntry,
                onLock = onLock,
                onOpenSettings = onOpenSettings,
            )
        }
    }
}

@Composable
private fun GroupChipRow(
    groups: List<String>,
    selectedGroup: String,
    onSelectGroup: (String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("group_chip_row"),
    ) {
        items(items = groups, key = { it }) { group ->
            val selected = group == selectedGroup
            val shape = TornShape
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 40.dp)
                    .background(if (selected) VaultColors.Accent else VaultColors.Panel, shape)
                    .border(
                        width = 1.dp,
                        color = if (selected) VaultColors.Accent else VaultColors.Divider,
                        shape = shape,
                    )
                    .noRippleClickable { onSelectGroup(group) }
                    .testTag("group_chip_${group.lowercase()}")
                    .semantics { role = Role.Button }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                BasicText(
                    text = group,
                    style = TextStyle(
                        color = if (selected) VaultColors.TextOnAccent else VaultColors.Text,
                        fontSize = 13.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        fontFamily = VaultType.family,
                    ),
                )
            }
        }
    }
}

@Composable
private fun EntryRow(
    entry: EntrySummary,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(TornShape)
            .washi(VaultColors.Panel, entry.id)
            .noRippleClickable(onClick = onClick)
            .testTag("entry_row_${entry.id}")
            .padding(horizontal = 10.dp, vertical = 18.dp),
    ) {
        Mon(entry.id)
        Spacer(modifier = Modifier.height(10.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(
            text = entry.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = VaultColors.Text,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = VaultType.family,
            ),
        )
        if (entry.username.isNotBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            BasicText(
                text = entry.username,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 13.sp,
                    fontFamily = VaultType.family,
                ),
            )
        }
    }
    }
}

@Composable
private fun BottomThumbControls(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    syncState: SyncState,
    onNewEntry: () -> Unit,
    onLock: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val pillShape = TornShape
    val buttonShape = TornShape
    val syncColor = if (syncState is SyncState.Error) VaultColors.Danger else VaultColors.TextSecondary

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        BasicText(
            text = syncState.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = syncColor,
                fontSize = 12.sp,
                fontFamily = VaultType.family,
            ),
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .testTag("sync_status_text"),
        )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .background(VaultColors.Panel, pillShape)
                    .border(1.dp, VaultColors.Divider, pillShape)
                    .padding(start = 14.dp, end = 6.dp),
            ) {
                SearchGlyph(
                    color = VaultColors.TextSecondary,
                    contentDescriptionText = "Search",
                    size = 16.dp,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier.weight(1f),
                ) {
                    if (searchQuery.isEmpty()) {
                        BasicText(
                            text = "Search",
                            style = TextStyle(
                                color = VaultColors.TextSecondary,
                                fontSize = 14.sp,
                                fontFamily = VaultType.family,
                            ),
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        cursorBrush = SolidColor(VaultColors.Accent),
                        textStyle = TextStyle(
                            color = VaultColors.Text,
                            fontSize = 14.sp,
                            fontFamily = VaultType.family,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("search_input"),
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .noRippleClickable { onSearchQueryChange("") }
                            .testTag("search_clear_button")
                            .semantics {
                                role = Role.Button
                                contentDescription = "Clear search"
                            },
                    ) {
                        CloseGlyph(
                            color = VaultColors.TextSecondary,
                            contentDescriptionText = "Clear search",
                            size = 13.dp,
                        )
                    }
                }
            }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(40.dp, Alignment.CenterHorizontally),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .background(VaultColors.Panel, buttonShape)
                    .border(1.dp, VaultColors.Divider, buttonShape)
                    .noRippleClickable(onClick = onLock)
                    .testTag("lock_button")
                    .semantics {
                        role = Role.Button
                        contentDescription = "Lock vault"
                    },
            ) {
                LockGlyph(
                    color = VaultColors.Text,
                    contentDescriptionText = "Lock vault",
                    size = 18.dp,
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(64.dp)
                    .background(VaultColors.Accent, buttonShape)
                    .noRippleClickable(onClick = onNewEntry)
                    .testTag("add_entry_button")
                    .semantics {
                        role = Role.Button
                        contentDescription = "New entry"
                    },
            ) {
                PlusGlyph(
                    color = VaultColors.TextOnAccent,
                    contentDescriptionText = "New entry",
                    size = 28.dp,
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .background(VaultColors.Panel, buttonShape)
                    .border(1.dp, VaultColors.Divider, buttonShape)
                    .noRippleClickable(onClick = onOpenSettings)
                    .testTag("settings_button")
                    .semantics {
                        role = Role.Button
                        contentDescription = "Open settings"
                    },
            ) {
                SlidersGlyph(
                    color = VaultColors.Text,
                    contentDescriptionText = "Open settings",
                    size = 18.dp,
                )
            }
        }
    }
}

private const val ALL_GROUP = "All"
