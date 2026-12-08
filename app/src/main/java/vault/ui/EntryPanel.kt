package vault.ui

import androidx.compose.ui.draw.clip
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun EntryPanel(
    entry: EntryDetail,
    totp: TotpState?,
    onCopy: (label: String, value: String) -> Unit,
    onEdit: () -> Unit,
    onFill: (EntryDetail) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDismiss)

    var passwordVisible by remember(entry.id) { mutableStateOf(false) }
    var copiedLabel by remember(entry.id) { mutableStateOf<String?>(null) }

    var copies by remember(entry.id) { mutableStateOf(0) }

    fun copyField(label: String, value: String) {
        if (value.isEmpty()) return
        onCopy(label, value)
        copies++
        copiedLabel = label
    }

    val panelShape = RoundedCornerShape(16.dp)

    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxSize()
            .background(VaultColors.Scrim)
            .noRippleClickable(onClick = onDismiss)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 16.dp)
            .testTag("entry_panel_scrim"),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .unfold(entry.id)
                .clip(panelShape)
                .washi(VaultColors.Panel, entry.id)
                .border(1.dp, VaultColors.Divider, panelShape)
                .noRippleClickable(onClick = {})
                .padding(16.dp)
                .testTag("entry_panel"),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    BasicText(
                        text = entry.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            color = VaultColors.Text,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Serif,
                        ),
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    BasicText(
                        text = copiedLabel?.let { "Copied $it" } ?: entry.group,
                        style = TextStyle(
                            color = if (copiedLabel != null) VaultColors.Accent else VaultColors.TextSecondary,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Serif,
                        ),
                        modifier = Modifier.testTag("entry_panel_status"),
                    )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .noRippleClickable(onClick = onDismiss)
                        .testTag("entry_panel_close")
                        .semantics {
                            role = Role.Button
                            contentDescription = "Close entry panel"
                        },
                ) {
                    CloseGlyph(
                        color = VaultColors.TextSecondary,
                        contentDescriptionText = "Close entry panel",
                        size = 16.dp,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            VaultDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(weight = 1f, fill = false)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (entry.username.isNotBlank()) {
                    TapToCopyField(
                        label = "Username",
                        value = entry.username,
                        monospace = false,
                        tag = "entry_field_username",
                        onClick = { copyField("username", entry.username) },
                    )
                    VaultDivider()
                }

                PasswordCopyField(
                    password = entry.password,
                    visible = passwordVisible,
                    onCopyPassword = { copyField("password", entry.password) },
                    onToggleVisible = { passwordVisible = !passwordVisible },
                )
                VaultDivider()

                InkBloom(copies)

                if (entry.totpSecret.isNotBlank() && totp != null && totp.code.isNotBlank()) {
                    TotpCopyField(
                        totp = totp,
                        onCopyTotp = { copyField("TOTP", totp.code) },
                    )
                    InkStroke(totp.secondsRemaining.toFloat() / totp.periodSeconds.coerceAtLeast(1))
                    VaultDivider()
                }

                if (entry.url.isNotBlank()) {
                    TapToCopyField(
                        label = "URL",
                        value = entry.url,
                        monospace = false,
                        tag = "entry_field_url",
                        onClick = { copyField("URL", entry.url) },
                    )
                    VaultDivider()
                }

                if (entry.notes.isNotBlank()) {
                    TapToCopyField(
                        label = "Notes",
                        value = entry.notes,
                        monospace = false,
                        tag = "entry_field_notes",
                        onClick = { copyField("notes", entry.notes) },
                    )
                    VaultDivider()
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                VaultActionButton(
                    label = "Edit",
                    style = ButtonStyle.Secondary,
                    onClick = onEdit,
                    tag = "entry_edit_button",
                    modifier = Modifier.weight(1f),
                )
                VaultActionButton(
                    label = "Fill",
                    style = ButtonStyle.Accent,
                    onClick = { onFill(entry) },
                    tag = "entry_fill_button",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun TapToCopyField(
    label: String,
    value: String,
    monospace: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .noRippleClickable(onClick = onClick)
            .testTag(tag)
            .semantics {
                role = Role.Button
                contentDescription = "Copy $label"
            }
            .padding(vertical = 12.dp),
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = VaultColors.TextSecondary,
                fontSize = 12.sp,
                fontFamily = FontFamily.Serif,
            ),
        )
        Spacer(modifier = Modifier.height(4.dp))
        BasicText(
            text = value,
            style = TextStyle(
                color = VaultColors.Text,
                fontSize = 15.sp,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Serif,
            ),
        )
    }
}

@Composable
private fun PasswordCopyField(
    password: String,
    visible: Boolean,
    onCopyPassword: () -> Unit,
    onToggleVisible: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 56.dp)
                .noRippleClickable(onClick = onCopyPassword)
                .testTag("entry_field_password")
                .semantics {
                    role = Role.Button
                    contentDescription = "Copy password"
                }
                .padding(vertical = 12.dp, horizontal = 0.dp),
        ) {
            BasicText(
                text = "Password",
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Serif,
                ),
            )
            Spacer(modifier = Modifier.height(4.dp))
            BasicText(
                text = if (visible) password else "••••••••••••",
                style = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Monospace,
                ),
            )
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                .noRippleClickable(onClick = onToggleVisible)
                .testTag("entry_password_reveal_toggle")
                .semantics {
                    role = Role.Button
                    contentDescription = if (visible) "Hide password" else "Show password"
                }
                .padding(horizontal = 10.dp),
        ) {
            BasicText(
                text = if (visible) "Hide" else "Show",
                style = TextStyle(
                    color = VaultColors.Accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Serif,
                ),
            )
        }
    }
}

@Composable
private fun TotpCopyField(
    totp: TotpState,
    onCopyTotp: () -> Unit,
) {
    val formatted = if (totp.code.length == 6) {
        "${totp.code.substring(0, 3)} ${totp.code.substring(3)}"
    } else {
        totp.code
    }
    val remainingColor = if (totp.secondsRemaining <= 5) VaultColors.Danger else VaultColors.TextSecondary

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .noRippleClickable(onClick = onCopyTotp)
            .testTag("entry_field_totp")
            .semantics {
                role = Role.Button
                contentDescription = "Copy TOTP code"
            }
            .padding(vertical = 12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            BasicText(
                text = "TOTP",
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Serif,
                ),
            )
            Spacer(modifier = Modifier.height(4.dp))
            BasicText(
                text = formatted,
                style = TextStyle(
                    color = VaultColors.Accent,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.5.sp,
                ),
            )
        }
        BasicText(
            text = "${totp.secondsRemaining}s",
            style = TextStyle(
                color = remainingColor,
                fontSize = 14.sp,
                fontFamily = FontFamily.Monospace,
            ),
            modifier = Modifier.testTag("entry_totp_countdown"),
        )
    }
}
