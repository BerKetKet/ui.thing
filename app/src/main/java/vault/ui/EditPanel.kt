package vault.ui

import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun EditPanel(
    initialEntry: EntryDetail?,
    existingGroups: List<String>,
    onGeneratePassword: () -> String,
    onSave: (EntryDetail) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    /** Phase 3 (plan section 5, task 3): plain-text failure line; null when the last try succeeded. */
    error: String? = null,
    /** True while a save or delete is running: buttons show "Saving..." and ignore taps. */
    busy: Boolean = false,
) {
    BackHandler(onBack = onDismiss)

    val entryKey = initialEntry?.id ?: "new"
    var title by remember(entryKey) { mutableStateOf(initialEntry?.title.orEmpty()) }
    var username by remember(entryKey) { mutableStateOf(initialEntry?.username.orEmpty()) }
    var password by remember(entryKey) { mutableStateOf(initialEntry?.password.orEmpty()) }
    var url by remember(entryKey) { mutableStateOf(initialEntry?.url.orEmpty()) }
    var notes by remember(entryKey) { mutableStateOf(initialEntry?.notes.orEmpty()) }
    var totpSecret by remember(entryKey) { mutableStateOf(initialEntry?.totpSecret.orEmpty()) }
    var group by remember(entryKey) { mutableStateOf(initialEntry?.group.orEmpty()) }

    val panelShape = TornShape
    val canSave = title.isNotBlank()

    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxSize()
            .background(VaultColors.Scrim)
            .noRippleClickable(onClick = onDismiss)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("edit_panel_scrim"),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .unfold("edit")
                .clip(panelShape)
                .washi(VaultColors.Panel, "edit")
                .border(1.dp, VaultColors.Divider, panelShape)
                .noRippleClickable(onClick = {})
                .padding(16.dp)
                .testTag("edit_panel"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                BasicText(
                    text = if (initialEntry == null) "New entry" else "Edit entry",
                    style = TextStyle(
                        color = VaultColors.Text,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Serif,
                    ),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .noRippleClickable(onClick = onDismiss)
                        .testTag("edit_panel_close")
                        .semantics {
                            role = Role.Button
                            contentDescription = "Close edit panel"
                        },
                ) {
                    CloseGlyph(
                        color = VaultColors.TextSecondary,
                        contentDescriptionText = "Close edit panel",
                        size = 16.dp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            VaultDivider()

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(weight = 1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 12.dp),
            ) {
                VaultTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = "Title",
                    placeholder = "Entry title",
                    tag = "edit_title_input",
                )

                VaultTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = "Username",
                    placeholder = "Username or email",
                    tag = "edit_username_input",
                )

                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    VaultTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = "Password",
                        placeholder = "Password",
                        monospace = true,
                        tag = "edit_password_input",
                        modifier = Modifier.weight(1f),
                    )
                    VaultActionButton(
                        label = "Generate",
                        style = ButtonStyle.Secondary,
                        onClick = { password = onGeneratePassword() },
                        tag = "edit_generate_password_button",
                    )
                }

                VaultTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = "URL",
                    placeholder = "https://example.test",
                    tag = "edit_url_input",
                )

                VaultTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = "Notes",
                    placeholder = "Optional notes",
                    singleLine = false,
                    minLines = 3,
                    tag = "edit_notes_input",
                )

                VaultTextField(
                    value = totpSecret,
                    onValueChange = { totpSecret = it },
                    label = "TOTP secret",
                    placeholder = "Base32 secret or otpauth link",
                    monospace = true,
                    masked = true, // never echoed in clear text (Phase 4 task; no logging either way)
                    tag = "edit_totp_input",
                )

                VaultTextField(
                    value = group,
                    onValueChange = { group = it },
                    label = "Group",
                    placeholder = "Personal",
                    tag = "edit_group_input",
                )

                if (existingGroups.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        items(items = existingGroups, key = { it }) { candidate ->
                            val selected = candidate.equals(group.trim(), ignoreCase = true)
                            val chipShape = TornShape
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 36.dp)
                                    .background(
                                        color = if (selected) VaultColors.Accent else VaultColors.Background,
                                        shape = chipShape,
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = if (selected) VaultColors.Accent else VaultColors.Divider,
                                        shape = chipShape,
                                    )
                                    .noRippleClickable { group = candidate }
                                    .testTag("edit_group_chip_${candidate.lowercase()}")
                                    .semantics { role = Role.Button }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                BasicText(
                                    text = candidate,
                                    style = TextStyle(
                                        color = if (selected) VaultColors.TextOnAccent else VaultColors.TextSecondary,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        fontFamily = FontFamily.Serif,
                                    ),
                                )
                            }
                        }
                    }
                }
            }

            VaultDivider()
            if (error != null) {
                BasicText(
                    text = error,
                    style = TextStyle(
                        color = VaultColors.Danger,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Serif,
                    ),
                    modifier = Modifier
                        .padding(top = 10.dp)
                        .testTag("edit_error_line"),
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (initialEntry != null) {
                    VaultActionButton(
                        label = "Delete",
                        style = ButtonStyle.Danger,
                        enabled = !busy,
                        onClick = { onDelete(initialEntry.id) },
                        tag = "edit_delete_button",
                        modifier = Modifier.weight(1f),
                    )
                }
                VaultActionButton(
                    label = if (busy) "Saving..." else "Save",
                    style = ButtonStyle.Accent,
                    enabled = canSave && !busy,
                    onClick = {
                        onSave(
                            EntryDetail(
                                id = initialEntry?.id.orEmpty(),
                                title = title,
                                username = username,
                                password = password,
                                url = url,
                                notes = notes,
                                totpSecret = totpSecret,
                                group = group,
                            ),
                        )
                    },
                    tag = "edit_save_button",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
