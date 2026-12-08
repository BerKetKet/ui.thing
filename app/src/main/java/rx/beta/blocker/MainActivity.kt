package rx.beta.blocker

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import rx.beta.blocker.engine.KdbxVaultRepository
import rx.beta.blocker.engine.VaultEngine
import rx.beta.blocker.engine.databaseLimits
import vault.ui.AppEvent
import vault.ui.AppGate
import vault.ui.AppGates
import vault.ui.FakeVaultRepository
import vault.ui.PermissionStatusRow
import vault.ui.SettingsCallbacks
import vault.ui.SettingsUiState
import vault.ui.UnlockScreen
import vault.ui.VaultClipboard
import vault.ui.VaultColors
import vault.ui.VaultRoot
import java.io.File

/** Debug switch (plan task 7): true keeps the fake-data path for UI work without a vault. */
private const val USE_FAKE = false

class MainActivity : ComponentActivity() {

    private val vaultClipboard by lazy { VaultClipboard(applicationContext) }

    private val fakeRepository by lazy { FakeVaultRepository() }

    // The real path (plan task 7). filesDir/master.keepass.kdbx and cacheDir/bin (D12).
    private val vaultFile by lazy { File(filesDir, "master.keepass.kdbx") }
    private val binaryDir by lazy { File(cacheDir, "bin") }
    private val engine by lazy {
        VaultEngine(vaultFile, binaryDir, applicationContext.databaseLimits())
    }
    private val repository by lazy { KdbxVaultRepository(engine, lifecycleScope) }

    /** The app's front door state, per the merged AppGate model. */
    private val gate = MutableStateFlow<AppGate>(AppGate.Locked())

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

        if (!USE_FAKE && !vaultFile.exists()) {
            // Phase 1 has no Koofr restore yet: no vault file is a dead end with a plain message.
            gate.value = AppGate.Error("No vault file on this device.")
        } else {
            // Fake path pretends a vault exists; the real path requires the file checked above.
            gate.value = AppGates.initial(hasLocalVault = true, hasCredentials = true)
        }

        // The lock button in VaultRoot goes through the repository; the gate must follow.
        lifecycleScope.launch {
            repository.lockEvents.collect { dispatch(AppEvent.Lock) }
        }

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

            val currentGate by gate.collectAsState()

            when (val g = currentGate) {
                is AppGate.Locked, AppGate.Unlocking -> UnlockScreen(
                    gate = g,
                    onUnlock = ::onUnlock,
                )
                AppGate.Ready -> VaultRoot(
                    repository = if (USE_FAKE) fakeRepository else repository,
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
                is AppGate.NeedsLogin, is AppGate.Working, is AppGate.Error -> GateText(
                    text = when (g) {
                        is AppGate.NeedsLogin -> g.error ?: "Koofr login needed."
                        is AppGate.Working -> g.message
                        is AppGate.Error -> g.message
                        AppGate.Locked, AppGate.Unlocking, AppGate.Ready -> ""
                    },
                )
            }
        }
    }

    /** Apply an [AppEvent] through the merged reducer; the only writer of the gate. */
    private fun dispatch(event: AppEvent) {
        gate.value = AppGates.reduce(gate.value, event)
    }

    /**
     * Unlock from [UnlockScreen]'s password copy. The activity owns the array and zeroes it
     * in a finally, come success, failure or exception.
     */
    private fun onUnlock(password: CharArray) {
        dispatch(AppEvent.UnlockStarted)
        lifecycleScope.launch {
            try {
                when (val result = repository.unlock(password)) {
                    VaultEngine.UnlockResult.Ok -> dispatch(AppEvent.UnlockSucceeded)
                    VaultEngine.UnlockResult.WrongPassword ->
                        dispatch(AppEvent.UnlockFailed("Wrong password"))
                    is VaultEngine.UnlockResult.Failed ->
                        dispatch(AppEvent.UnlockFailed(result.message))
                }
            } finally {
                password.fill('\u0000')
            }
            // app-gate.md obligation: the engine is open while the gate is not Ready (the user
            // hit Lock mid-unlock), so close it to keep engine and gate honest.
            if (gate.value != AppGate.Ready) {
                engine.lock()
            }
        }
    }

    /** Near-black full-screen text for NeedsLogin/Working/Error, in UnlockScreen's style. */
    @Composable
    private fun GateText(text: String) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(VaultColors.Background),
        ) {
            BasicText(
                text = text,
                style = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 15.sp,
                ),
                modifier = Modifier.padding(24.dp),
            )
        }
    }
}
