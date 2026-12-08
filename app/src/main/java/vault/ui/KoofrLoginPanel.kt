package vault.ui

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
 * Full-screen Koofr login for the [AppGate.NeedsLogin] gate: first run, or after
 * "Change Koofr app password" in Settings.
 *
 * Password-only (D13): the account email is hardcoded in `koofr/KoofrAccount.kt`, is never
 * shown, and this file never sees it — vault.ui knows nothing about the account, the engine
 * or any `rx.beta.blocker` type. There is no skip, no "don't ask again", and no account
 * switching: without a working Koofr app password this app has nothing to open (D7: no vault
 * creation, no local-only mode). A fixed message in [error] (from [AppGate.NeedsLogin.error],
 * e.g. "Wrong Koofr password") shows in danger red under the field.
 *
 * Same flat near-black/amber style and the same secret-handling pattern as [UnlockScreen]:
 * a masked field (KeyboardType.Password: no autocorrect, no suggestions; no autofill or
 * password-manager semantics are set), a Connect button parked in the bottom thumb zone
 * (kept above the IME with imePadding), and best effort on secrets — the CharArray handed
 * to [onConnect] is a copy the caller owns and must zero after use, our own working copy is
 * zeroed immediately after handing it over, and the visible field is cleared. Pressing the
 * button or the keyboard Done action both submit. No animation, no ripple, Compose
 * foundation only, and no Material anywhere in sight.
 */
@Composable
fun KoofrLoginPanel(error: String?, onConnect: (CharArray) -> Unit) {
    FollowSystemPaper()
    // Best effort to keep the secret out of Strings: the only CharArray we hand over and
    // then fill with zeros.
    var secret by remember { mutableStateOf(CharArray(0)) }
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var focused by remember { mutableStateOf(false) }

    fun tryConnect() {
        val attempt = secret
        if (attempt.isEmpty()) return
        // Hand over a COPY: the caller logs in on a background thread, so zeroing the array
        // we gave it would race and turn a correct password into blanks.
        onConnect(attempt.copyOf())
        attempt.fill('\u0000')
        secret = CharArray(0)
        field = TextFieldValue("")
    }

    val shape = RoundedCornerShape(10.dp)
    val borderColor = if (focused) VaultColors.Accent else VaultColors.Divider

    Box(
        modifier = Modifier
            .fillMaxSize()
            .washi(seed = "login")
            .systemBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
        ) {
            BasicText(
                text = "Connect Koofr",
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
                        text = "Koofr app password",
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
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { tryConnect() }),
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
            if (error != null) {
                BasicText(
                    text = error,
                    style = TextStyle(
                        color = VaultColors.Danger,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Serif,
                    ),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        VaultActionButton(
            label = "Connect",
            onClick = { tryConnect() },
            style = ButtonStyle.Accent,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .fillMaxWidth(),
        )
    }
}
