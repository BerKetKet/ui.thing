package rx.beta.blocker

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import vault.ui.FakeVaultRepository
import vault.ui.PermissionStatusRow
import vault.ui.SettingsCallbacks
import vault.ui.SettingsUiState
import vault.ui.VaultClipboard
import vault.ui.VaultRoot

class MainActivity : ComponentActivity() {

    private val repository by lazy { FakeVaultRepository() }
    private val vaultClipboard by lazy { VaultClipboard(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        setContent {
            var settingsState by remember {
                mutableStateOf(
                    SettingsUiState(
                        koofrStatus = "Connected (last sync 2m ago)",
                        magicLinkSenders = listOf(
                            "auth@northwind.test",
                            "noreply@cedarcloud.test",
                        ),
                        gmailImapPassword = "",
                        permissions = listOf(
                            PermissionStatusRow("autofill", "Autofill service", "Not enabled"),
                            PermissionStatusRow("sms", "SMS verification codes", "Not granted"),
                            PermissionStatusRow("notifications", "Notifications", "Not granted"),
                        ),
                        lockTimeout = "5 min",
                        lockTimeoutOptions = listOf("Immediate", "1 min", "5 min", "15 min", "30 min"),
                    ),
                )
            }

            val settingsCallbacks = remember {
                SettingsCallbacks(
                    onKoofrAction = {
                        settingsState = settingsState.copy(koofrStatus = "Sync requested")
                    },
                    onAddMagicLinkSender = { sender ->
                        if (sender !in settingsState.magicLinkSenders) {
                            settingsState = settingsState.copy(
                                magicLinkSenders = settingsState.magicLinkSenders + sender,
                            )
                        }
                    },
                    onRemoveMagicLinkSender = { sender ->
                        settingsState = settingsState.copy(
                            magicLinkSenders = settingsState.magicLinkSenders.filterNot { it == sender },
                        )
                    },
                    onSaveGmailImapPassword = { password ->
                        settingsState = settingsState.copy(gmailImapPassword = password)
                    },
                    onPermissionClick = {
                        // External host handles system settings navigation; UI module requests no permissions.
                    },
                    onSelectLockTimeout = { option ->
                        settingsState = settingsState.copy(lockTimeout = option)
                    },
                )
            }

            VaultRoot(
                repository = repository,
                settingsState = settingsState,
                settingsCallbacks = settingsCallbacks,
                onCopyText = { label, value -> vaultClipboard.copySensitive(label, value) },
                onOpenLink = {
                    // External host opens links; UI module never opens URLs by itself.
                },
                onCopyLink = { url -> vaultClipboard.copySensitive("link", url) },
                onFill = {
                    // External host performs autofill.
                },
            )
        }
    }
}
