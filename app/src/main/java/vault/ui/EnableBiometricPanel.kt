package vault.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The one-time offer panel (Phase 5B, D21): full-screen flat overlay, shown after a
 * password unlock when the fingerprint sensor is available, fingerprint unlock is not
 * enabled and the owner has not said "Not now" before.
 *
 * It never asks for a password and never holds one: the activity keeps the single
 * pending copy offscreen and zeroes it on either answer, lock or `onStop`. This panel
 * is pure UI (no `rx.beta.blocker` import, no Material, no animation, Compose
 * foundation only). It must be emitted AFTER the gate screens in `setContent` (the
 * Phase 4B z-order lesson: siblings stack in order, so a panel emitted first would be
 * drawn underneath the full-screen vault and never be seen).
 */
@Composable
fun EnableBiometricPanel(
    onEnable: () -> Unit,
    onNotNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val panelShape = RoundedCornerShape(16.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(VaultColors.Scrim)
            .padding(horizontal = 24.dp, vertical = 24.dp)
            .testTag("enable_biometric_scrim"),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .background(VaultColors.Panel, panelShape)
                .border(1.dp, VaultColors.Divider, panelShape)
                .padding(16.dp)
                .testTag("enable_biometric_panel"),
        ) {
            BasicText(
                text = "Enable fingerprint unlock?",
                style = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Default,
                ),
            )
            Spacer(modifier = Modifier.height(10.dp))
            VaultDivider()
            Spacer(modifier = Modifier.height(12.dp))
            BasicText(
                text = "Your password is stored encrypted and needs your fingerprint to open.",
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 14.sp,
                    fontFamily = FontFamily.Default,
                ),
                modifier = Modifier.testTag("enable_biometric_message"),
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                VaultActionButton(
                    label = "Not now",
                    style = ButtonStyle.Secondary,
                    onClick = onNotNow,
                    tag = "enable_biometric_not_now",
                    modifier = Modifier.weight(1f),
                )
                VaultActionButton(
                    label = "Enable",
                    style = ButtonStyle.Accent,
                    onClick = onEnable,
                    tag = "enable_biometric_enable",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
