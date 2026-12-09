package vault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Full-screen vault unlock for the [AppGate.Locked] and [AppGate.Unlocking] gates.
 *
 * Near-black background, one masked password field, and an accent Unlock button parked
 * in the bottom thumb zone (kept above the IME with imePadding). Pressing the button or
 * the keyboard Done action both submit. While the gate is Unlocking the button reads
 * "Unlocking..." and both controls are disabled. A failed-unlock message from
 * [AppGate.Locked.error] shows in danger red. No animation, no ripple, Compose
 * foundation only, and no Material anywhere in sight.
 *
 * Best effort on secrets: the text field itself holds the typed text as a String until it
 * is cleared (a Compose limitation); the CharArray handed to [onUnlock] is a copy that the
 * caller owns and must zero after use, and our own working copy is zeroed immediately.
 * KeyboardType.Password already disables autocorrect and suggestions.
 */
@Composable
fun UnlockScreen(
    gate: AppGate,
    onUnlock: (CharArray) -> Unit,
    biometricAvailable: Boolean = false,
    onUseBiometrics: () -> Unit = {},
) {
    val unlocking = gate == AppGate.Unlocking
    val lockError = (gate as? AppGate.Locked)?.error

    // Best effort to keep the secret out of Strings: the only CharArray we hand over
    // and then fill with zeros.
    var secret by remember { mutableStateOf(CharArray(0)) }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var focused by remember { mutableStateOf(false) }

    fun tryUnlock() {
        val attempt = secret
        if (unlocking || attempt.isEmpty()) return
        // Hand over a COPY: the caller usually unlocks on a background thread, so zeroing
        // the array we gave it would race and turn a correct password into blanks.
        onUnlock(attempt.copyOf())
        attempt.fill('\u0000')
        secret = CharArray(0)
        field = TextFieldValue("")
    }

    val shape = RoundedCornerShape(10.dp)
    val borderColor = if (focused) VaultColors.Accent else VaultColors.Divider

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(VaultColors.Background)
            .systemBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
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
            Spacer(Modifier.height(16.dp))
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .background(VaultColors.Background, shape)
                    .border(1.dp, borderColor, shape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                if (field.text.isEmpty()) {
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
                    value = field,
                    onValueChange = { new ->
                        field = new
                        secret = new.text.toCharArray()
                    },
                    enabled = !unlocking,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { tryUnlock() }),
                    visualTransformation = PasswordVisualTransformation(),
                    cursorBrush = SolidColor(VaultColors.Accent),
                    textStyle = TextStyle(
                        color = VaultColors.Text,
                        fontSize = 15.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused },
                )
            }
            if (lockError != null) {
                BasicText(
                    text = lockError,
                    style = TextStyle(
                        color = VaultColors.Danger,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Default,
                    ),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .fillMaxWidth(),
        ) {
            // Phase 5B: re-triggers the system fingerprint prompt. Only shown when the
            // device has a strong sensor (the caller checks); a flat Canvas glyph, no
            // icon library, no animation, 48 dp minimum touch target, testTag.
            if (biometricAvailable) {
                FingerprintGlyphButton(
                    enabled = !unlocking,
                    onClick = onUseBiometrics,
                    modifier = Modifier.testTag("unlock_biometric_button"),
                )
            }
            VaultActionButton(
                label = if (unlocking) "Unlocking..." else "Unlock",
                onClick = { tryUnlock() },
                style = ButtonStyle.Accent,
                enabled = !unlocking,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * A flat fingerprint glyph, drawn with [Canvas] arcs (no icon library, no animation).
 * 48 dp minimum touch target, content description "Unlock with fingerprint".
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
            // Concentric arcs: a flat fingerprint reading, nothing animated.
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
