package vault.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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

data class PermissionStatusRow(
    val id: String,
    val label: String,
    val status: String,
)

/**
 * Phase 6F: one "Root setup" row (a capability to check or fix with `su`).
 * Defined here, in `vault.ui`, with NO import of `rx.beta.blocker` — the host
 * fills title, status and canFix from the rootsetup layer's fixed values.
 */
data class RootRowState(
    val id: String,
    val title: String,
    val status: String,
    val canFix: Boolean,
)

data class SettingsUiState(
    val koofrStatus: String,
    val magicLinkSenders: List<String>,
    val gmailImapPassword: String,
    val permissions: List<PermissionStatusRow>,
    val lockTimeout: String,
    val lockTimeoutOptions: List<String>,
    /**
     * Phase 5B: the fingerprint unlock row. Defaults keep every existing call site
     * (MainActivity is the only one) compiling; the row is hidden while unavailable.
     */
    val biometricAvailable: Boolean = false,
    val biometricEnabled: Boolean = false,
    /** Phase 5B: a one-line fixed-sentence note under the row (turn-on confirmation, failures). Null hides it. */
    val biometricNote: String? = null,
    /**
     * Phase 6B: whether Digitalis is the system's autofill service right now. Defaulted
     * so nothing else breaks; the host seeds and refreshes it from AutofillStatus.
     */
    val autofillEnabled: Boolean = false,
    /** Phase 6B: one fixed sentence when the device cannot open autofill settings. Null hides it. */
    val autofillNote: String? = null,
    /** Phase 6C (D27): the one-line lock diagnostic. Empty hides it. */
    val lockDiagnostic: String = "",
    /**
     * Phase 6F: the "Root setup" rows (one per capability), with the fixed
     * sentences from the rootsetup layer. Defaulted empty so the section is
     * hidden and every existing call site compiles unchanged.
     */
    val rootRows: List<RootRowState> = emptyList(),
    /** Phase 6F: one fixed sentence about root, shown under the "Check root" row. Null hides it. */
    val rootNote: String? = null,
)

data class SettingsCallbacks(
    val onKoofrAction: () -> Unit,
    val onKoofrResetPassword: () -> Unit,
    val onAddMagicLinkSender: (String) -> Unit,
    val onRemoveMagicLinkSender: (String) -> Unit,
    val onSaveGmailImapPassword: (String) -> Unit,
    val onPermissionClick: (String) -> Unit,
    val onSelectLockTimeout: (String) -> Unit,
    /** Phase 4B (plan section 6, task 4): opens the system file picker for an Aegis JSON export. */
    val onImportAegis: () -> Unit = {},
    /**
     * Phase 5B (D21): the "Fingerprint unlock" row. It NEVER asks for a password:
     * turning on only clears "Not now" (the offer appears after the next password
     * unlock); turning off wipes key and blob. The host activity owns the vault object.
     */
    val onToggleBiometrics: () -> Unit = {},
    /**
     * Phase 6B: opens the system's autofill settings (choose-provider screen). The
     * host catches ActivityNotFoundException and shows a fixed sentence instead.
     */
    val onOpenAutofillSettings: () -> Unit = {},
    /**
     * Phase 6F: a tap on one "Root setup" row's fix (the row id — one of the
     * `RootAction` ids — never free text). The host runs the `su` fix for it.
     */
    val onRootAction: (String) -> Unit = {},
    /** Phase 6F: a tap on the "Check root" row. Runs `su -c id` and reports a fixed sentence. */
    val onCheckRoot: () -> Unit = {},
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    callbacks: SettingsCallbacks,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    var newSenderInput by remember { mutableStateOf("") }
    var imapPasswordInput by remember(state.gmailImapPassword) {
        mutableStateOf(state.gmailImapPassword)
    }
    // "Change Koofr app password" confirm step: the button turns into Cancel/Confirm.
    var confirmResetKoofr by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VaultColors.Background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .noRippleClickable(onClick = onBack)
                    .testTag("settings_back_button")
                    .semantics {
                        role = Role.Button
                        contentDescription = "Back to vault"
                    },
            ) {
                BackGlyph(
                    color = VaultColors.Text,
                    contentDescriptionText = "Back to vault",
                    size = 18.dp,
                )
            }
            BasicText(
                text = "Settings",
                style = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Default,
                ),
                modifier = Modifier.padding(start = 6.dp),
            )
        }

        VaultDivider()

        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
            ) {
                SettingsSectionHeader("Koofr")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                ) {
                    BasicText(
                        text = state.koofrStatus,
                        style = TextStyle(
                            color = VaultColors.Text,
                            fontSize = 14.sp,
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_koofr_status"),
                    )
                    VaultActionButton(
                        label = "Sync",
                        style = ButtonStyle.Secondary,
                        onClick = callbacks.onKoofrAction,
                        tag = "settings_koofr_action",
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                SettingsSectionHeader("Change Koofr app password")
                Spacer(modifier = Modifier.height(4.dp))
                BasicText(
                    text = "Asks for a new Koofr app password. The vault on this device is kept.",
                    style = TextStyle(
                        color = VaultColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                if (!confirmResetKoofr) {
                    VaultActionButton(
                        label = "Change password",
                        onClick = { confirmResetKoofr = true },
                        style = ButtonStyle.Danger,
                        tag = "settings_koofr_reset",
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        VaultActionButton(
                            label = "Cancel",
                            onClick = { confirmResetKoofr = false },
                            style = ButtonStyle.Secondary,
                            modifier = Modifier.weight(1f),
                            tag = "settings_koofr_reset_cancel",
                        )
                        VaultActionButton(
                            label = "Confirm",
                            onClick = {
                                confirmResetKoofr = false
                                callbacks.onKoofrResetPassword()
                            },
                            style = ButtonStyle.Danger,
                            modifier = Modifier.weight(1f),
                            tag = "settings_koofr_reset_confirm",
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                VaultDivider()
                Spacer(modifier = Modifier.height(16.dp))

                SettingsSectionHeader("Import Aegis JSON")
                Spacer(modifier = Modifier.height(4.dp))
                BasicText(
                    text = "Delete the export file afterwards.",
                    style = TextStyle(
                        color = VaultColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier.padding(bottom = 6.dp).testTag("settings_import_aegis_subtitle"),
                )
                VaultActionButton(
                    label = "Import Aegis JSON",
                    style = ButtonStyle.Secondary,
                    onClick = callbacks.onImportAegis,
                    tag = "settings_import_aegis",
                )

                Spacer(modifier = Modifier.height(20.dp))
                VaultDivider()
                Spacer(modifier = Modifier.height(16.dp))

                SettingsSectionHeader("Magic-link senders")
                BasicText(
                    text = "Not connected yet",
                    style = TextStyle(
                        color = VaultColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (state.magicLinkSenders.isEmpty()) {
                    BasicText(
                        text = "No senders configured",
                        style = TextStyle(
                            color = VaultColors.TextSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    state.magicLinkSenders.forEach { sender ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .padding(vertical = 4.dp),
                        ) {
                            BasicText(
                                text = sender,
                                style = TextStyle(
                                    color = VaultColors.Text,
                                    fontSize = 14.sp,
                                    fontFamily = FontFamily.Default,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .noRippleClickable { callbacks.onRemoveMagicLinkSender(sender) }
                                    .testTag("settings_remove_sender_$sender")
                                    .semantics {
                                        role = Role.Button
                                        contentDescription = "Remove $sender"
                                    }
                                    .padding(horizontal = 8.dp),
                            ) {
                                BasicText(
                                    text = "Remove",
                                    style = TextStyle(
                                        color = VaultColors.Danger,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        fontFamily = FontFamily.Default,
                                    ),
                                )
                            }
                        }
                        VaultDivider()
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    VaultTextField(
                        value = newSenderInput,
                        onValueChange = { newSenderInput = it },
                        label = "",
                        placeholder = "sender@domain.test",
                        tag = "settings_sender_input",
                        modifier = Modifier.weight(1f),
                    )
                    VaultActionButton(
                        label = "Add",
                        style = ButtonStyle.Accent,
                        enabled = newSenderInput.isNotBlank(),
                        onClick = {
                            val trimmed = newSenderInput.trim()
                            if (trimmed.isNotEmpty()) {
                                callbacks.onAddMagicLinkSender(trimmed)
                                newSenderInput = ""
                            }
                        },
                        tag = "settings_add_sender_button",
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                VaultDivider()
                Spacer(modifier = Modifier.height(16.dp))

                SettingsSectionHeader("Gmail IMAP app password")
                BasicText(
                    text = "Not connected yet",
                    style = TextStyle(
                        color = VaultColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    VaultTextField(
                        value = imapPasswordInput,
                        onValueChange = { imapPasswordInput = it },
                        label = "",
                        placeholder = "App password",
                        monospace = true,
                        masked = true,
                        tag = "settings_imap_password_input",
                        modifier = Modifier.weight(1f),
                    )
                    VaultActionButton(
                        label = "Save",
                        style = ButtonStyle.Secondary,
                        onClick = { callbacks.onSaveGmailImapPassword(imapPasswordInput) },
                        tag = "settings_imap_password_save",
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
                VaultDivider()
                Spacer(modifier = Modifier.height(16.dp))

                SettingsSectionHeader("Permissions")
                BasicText(
                    text = "Not connected yet",
                    style = TextStyle(
                        color = VaultColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier.padding(top = 4.dp),
                )
                state.permissions.forEach { row ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .noRippleClickable { callbacks.onPermissionClick(row.id) }
                            .testTag("settings_permission_${row.id}")
                            .semantics { role = Role.Button }
                            .padding(vertical = 10.dp),
                    ) {
                        BasicText(
                            text = row.label,
                            style = TextStyle(
                                color = VaultColors.Text,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Default,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        BasicText(
                            text = row.status,
                            style = TextStyle(
                                color = VaultColors.TextSecondary,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Default,
                            ),
                        )
                    }
                    VaultDivider()
                }

                Spacer(modifier = Modifier.height(16.dp))

                if (state.biometricAvailable) {
                    SettingsSectionHeader("Fingerprint unlock")
                    Spacer(modifier = Modifier.height(4.dp))
                    BasicText(
                        text = when {
                            state.biometricEnabled -> "On. Tap to turn off."
                            else -> "Off. You will be offered it after your next password unlock."
                        },
                        style = TextStyle(
                            color = VaultColors.TextSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier
                            .padding(bottom = 6.dp)
                            .testTag("settings_biometric_subtitle"),
                    )
                    VaultActionButton(
                        label = if (state.biometricEnabled) "Turn off" else "Turn on",
                        style = ButtonStyle.Secondary,
                        onClick = callbacks.onToggleBiometrics,
                        tag = "settings_biometric_toggle",
                    )
                    state.biometricNote?.let { note ->
                        BasicText(
                            text = note,
                            style = TextStyle(
                                color = VaultColors.TextSecondary,
                                fontSize = 13.sp,
                                fontFamily = FontFamily.Default,
                            ),
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .testTag("settings_biometric_note"),
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                } else {
                    SettingsSectionHeader("Fingerprint unlock")
                    Spacer(modifier = Modifier.height(4.dp))
                    BasicText(
                        text = "Not available on this device",
                        style = TextStyle(
                            color = VaultColors.TextSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier.padding(bottom = 16.dp),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                SettingsSectionHeader("Autofill service")
                Spacer(modifier = Modifier.height(4.dp))
                BasicText(
                    text = if (state.autofillEnabled) {
                        "On. Digitalis is your autofill service."
                    } else {
                        "Off. Tap to make Digitalis your autofill service."
                    },
                    style = TextStyle(
                        color = VaultColors.TextSecondary,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .testTag("settings_autofill_subtitle"),
                )
                if (!state.autofillEnabled) {
                    VaultActionButton(
                        label = "Open settings",
                        style = ButtonStyle.Secondary,
                        onClick = callbacks.onOpenAutofillSettings,
                        tag = "settings_autofill_open",
                    )
                }
                state.autofillNote?.let { note ->
                    BasicText(
                        text = note,
                        style = TextStyle(
                            color = VaultColors.TextSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .testTag("settings_autofill_note"),
                    )
                }

                // Phase 6F: "Root setup" — hidden until the host seeds the rows.
                if (state.rootRows.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(16.dp))

                    SettingsSectionHeader("Root setup")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .noRippleClickable { callbacks.onCheckRoot() }
                            .testTag("settings_check_root")
                            .semantics { role = Role.Button }
                            .padding(vertical = 10.dp),
                    ) {
                        BasicText(
                            text = "Check root",
                            style = TextStyle(
                                color = VaultColors.Text,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Default,
                            ),
                            modifier = Modifier.weight(1f),
                        )
                        state.rootNote?.let { note ->
                            BasicText(
                                text = note,
                                style = TextStyle(
                                    color = VaultColors.TextSecondary,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Default,
                                ),
                            )
                        }
                    }
                    VaultDivider()
                    state.rootRows.forEach { row ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .then(
                                    if (row.canFix) {
                                        Modifier.noRippleClickable { callbacks.onRootAction(row.id) }
                                    } else {
                                        Modifier
                                    },
                                )
                                .testTag("settings_root_${row.id}")
                                .then(
                                    if (row.canFix) {
                                        Modifier.semantics { role = Role.Button }
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(vertical = 10.dp),
                        ) {
                            BasicText(
                                text = row.title,
                                style = TextStyle(
                                    color = VaultColors.Text,
                                    fontSize = 14.sp,
                                    fontFamily = FontFamily.Default,
                                ),
                                modifier = Modifier.weight(1f),
                            )
                            BasicText(
                                text = row.status,
                                style = TextStyle(
                                    color = VaultColors.TextSecondary,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Default,
                                ),
                            )
                        }
                        VaultDivider()
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                SettingsSectionHeader("Lock timeout")
                Spacer(modifier = Modifier.height(10.dp))
                // Phase 6C (D27): one read-only diagnostic line, fixed format, no
                // secrets. Empty means nothing was recorded yet: hide it entirely.
                if (state.lockDiagnostic.isNotEmpty()) {
                    BasicText(
                        text = state.lockDiagnostic,
                        style = TextStyle(
                            color = VaultColors.TextSecondary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Default,
                        ),
                        modifier = Modifier
                            .padding(bottom = 10.dp)
                            .testTag("settings_lock_diagnostic"),
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    state.lockTimeoutOptions.forEach { option ->
                        val selected = option == state.lockTimeout
                        val chipShape = RoundedCornerShape(10.dp)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                                .background(
                                    color = if (selected) VaultColors.Accent else VaultColors.Panel,
                                    shape = chipShape,
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (selected) VaultColors.Accent else VaultColors.Divider,
                                    shape = chipShape,
                                )
                                .noRippleClickable { callbacks.onSelectLockTimeout(option) }
                                .testTag("settings_timeout_$option")
                                .semantics { role = Role.Button }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            BasicText(
                                text = option,
                                style = TextStyle(
                                    color = if (selected) VaultColors.TextOnAccent else VaultColors.Text,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    fontFamily = FontFamily.Default,
                                ),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    BasicText(
        text = title,
        style = TextStyle(
            color = VaultColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Default,
        ),
        modifier = Modifier.padding(bottom = 4.dp),
    )
}
