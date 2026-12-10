package rx.beta.blocker.autofill

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import vault.ui.ButtonStyle
import vault.ui.VaultActionButton
import vault.ui.VaultColors
import vault.ui.noRippleClickable

/**
 * Phase 6C (D26): the small, bottom-aligned fallback panel of the autofill unlock
 * screen — NOT the full-screen UnlockScreen. Shown only when the automatic fingerprint
 * prompt was cancelled or failed, or biometrics are not enabled. Everything else about
 * the screen is fully transparent, so the page the owner is logging into stays visible;
 * this panel covers only the bottom of it over a 60% black scrim, and tapping the
 * scrim cancels the whole fill (RESULT_CANCELED, never a fill).
 *
 * Same flat near-black/amber style and the same secret-handling pattern as
 * `vault.ui.UnlockScreen`: the CharArray handed to [onUnlock] is a copy the caller
 * owns and must zero; our own working copy is zeroed immediately after handing it
 * over, and the visible field is cleared. Built from the `vault.ui` primitives
 * (VaultActionButton, the panel shape and colors) which are internal to this same
 * Gradle module; the fingerprint glyph is drawn with Canvas arcs exactly like
 * UnlockScreen's (no icon library, no animation). No Material anywhere.
 */
@Composable
fun AutofillUnlockPanel(
    busy: Boolean,
    biometricAvailable: Boolean,
    lockError: String?,
    onUnlock: (CharArray) -> Unit,
    onUseBiometrics: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val panelShape = RoundedCornerShape(16.dp)

    // Best effort to keep the secret out of Strings, exactly like UnlockScreen: the
    // CharArray we hand over is a copy; ours is zeroed right after.
    var secret by remember { mutableStateOf(CharArray(0)) }
    var field by remember { mutableStateOf("") }

    fun tryUnlock() {
        val attempt = secret
        if (busy || attempt.isEmpty()) return
        onUnlock(attempt.copyOf())
        attempt.fill('\u0000')
        secret = CharArray(0)
        field = ""
    }

    // The scrim covers everything below the panel; tapping it cancels the fill.
    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxSize()
            .background(Scrim)
            .noRippleClickable(enabled = !busy, onClick = onCancel)
            .testTag("autofill_unlock_scrim"),
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .background(VaultColors.Background, panelShape)
                .border(1.dp, VaultColors.Divider, panelShape)
                .padding(16.dp)
                .imePadding()
                .navigationBarsPadding()
                .testTag("autofill_unlock_panel"),
        ) {
            BasicText(
                text = "Unlock vault",
                style = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Default,
                ),
            )
            Spacer(modifier = Modifier.height(12.dp))
            VaultPasswordField(
                value = field,
                enabled = !busy,
                onValueChange = { text ->
                    field = text
                    secret = text.toCharArray()
                },
            )
            if (lockError != null) {
                BasicText(
                    text = lockError,
                    style = TextStyle(
                        color = VaultColors.Danger,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .testTag("autofill_unlock_error"),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                VaultActionButton(
                    label = if (busy) "Unlocking..." else "Cancel",
                    style = ButtonStyle.Secondary,
                    enabled = !busy,
                    onClick = onCancel,
                    tag = "autofill_unlock_cancel",
                    modifier = Modifier.weight(1f),
                )
                if (biometricAvailable) {
                    FingerprintGlyphButton(
                        enabled = !busy,
                        onClick = onUseBiometrics,
                        modifier = Modifier.testTag("autofill_unlock_biometric_button"),
                    )
                }
                VaultActionButton(
                    label = "Unlock",
                    style = ButtonStyle.Accent,
                    enabled = !busy && field.isNotEmpty(),
                    onClick = { tryUnlock() },
                    tag = "autofill_unlock_confirm",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** The 60% black scrim over the page being logged into. */
private val Scrim = Color(0x99000000)

/**
 * A flat fingerprint glyph button, the same drawing as UnlockScreen's: three
 * concentric Canvas arcs, no icon library, no animation, a 48dp minimum touch target,
 * content description "Unlock with fingerprint". Copied here because UnlockScreen's
 * is private and this panel must match its style without touching that file.
 */
@Composable
private fun FingerprintGlyphButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(10.dp)
    val strokeColor = if (enabled) VaultColors.Text else VaultColors.TextSecondary
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .background(VaultColors.Background, shape)
            .border(1.dp, if (enabled) VaultColors.Accent else VaultColors.Divider, shape)
            .noRippleClickable(enabled = enabled, onClick = onClick)
            .semantics {
                role = Role.Button
                contentDescription = "Unlock with fingerprint"
            }
            .padding(12.dp),
    ) {
        Canvas(modifier = Modifier.size(24.dp)) {
            val stroke = Stroke(width = 1.6.dp.toPx())
            drawArc(
                color = strokeColor,
                startAngle = 20f,
                sweepAngle = 320f,
                useCenter = false,
                topLeft = Offset.Zero,
                size = Size(size.width, size.height),
                style = stroke,
            )
            drawArc(
                color = strokeColor,
                startAngle = 200f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = Offset(size.width * 0.1875f, size.height * 0.1875f),
                size = Size(size.width * 0.625f, size.height * 0.625f),
                style = stroke,
            )
            drawArc(
                color = strokeColor,
                startAngle = 20f,
                sweepAngle = 260f,
                useCenter = false,
                topLeft = Offset(size.width * 0.375f, size.height * 0.375f),
                size = Size(size.width * 0.25f, size.height * 0.25f),
                style = stroke,
            )
        }
    }
}

/**
 * A flat, single-line masked password field in UnlockScreen's style. A local copy of
 * the field UnlockScreen uses (the same border/focus/accent treatment), because the
 * shared VaultTextField was designed for Settings (label slot, save semantics) and
 * this panel needs a denser placeholder-free field.
 */
@Composable
private fun VaultPasswordField(
    value: String,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val borderColor = if (focused) VaultColors.Accent else VaultColors.Divider
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .background(VaultColors.Panel, shape)
            .border(1.dp, borderColor, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        if (value.isEmpty()) {
            BasicText(
                text = "Vault password",
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Default,
                ),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            textStyle = TextStyle(
                color = VaultColors.Text,
                fontSize = 15.sp,
                fontFamily = FontFamily.Default,
            ),
            cursorBrush = SolidColor(VaultColors.Accent),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
        )
    }
}
