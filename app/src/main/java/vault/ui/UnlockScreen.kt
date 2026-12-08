package vault.ui

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.graphics.SolidColor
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
fun UnlockScreen(gate: AppGate, onUnlock: (CharArray) -> Unit) {
    FollowSystemPaper()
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
            .washi(seed = "unlock")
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
                    fontFamily = FontFamily.Serif,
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
                            fontFamily = FontFamily.Serif,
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
                        fontFamily = FontFamily.Serif,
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
                        fontFamily = FontFamily.Serif,
                    ),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        // Hanko seal: the one use of vermilion.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .navigationBarsPadding()
                .padding(bottom = 24.dp)
                .size(88.dp)
                .background(VaultColors.Seal.copy(alpha = if (unlocking) 0.5f else 1f), RoundedCornerShape(14.dp))
                .semantics { contentDescription = "Unlock" }
                .noRippleClickable(onClick = { if (!unlocking) tryUnlock() }),
        ) {
            BasicText(
                text = "開",
                style = TextStyle(color = Color(0xFFF7F3EA), fontSize = 40.sp, fontFamily = FontFamily.Serif),
            )
        }
    }
}
