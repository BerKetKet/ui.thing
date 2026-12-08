package vault.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One drop of ink. Positions are random and never derived from what is typed. */
private class Drop(
    val x: Float = (Random.nextFloat() - 0.5f) * 0.3f,
    val y: Float = (Random.nextFloat() - 0.5f) * 0.3f,
    val r: Float = 0.09f + Random.nextFloat() * 0.07f,
)

private const val MAX_DRAWN = 28
private const val EDGE = 90

/**
 * Suminagashi: ink floating on water. Each drop pushes all earlier ink outward
 * (area-preserving), so removing the last drop restores the pattern exactly.
 */
@Composable
fun UnlockScreen(gate: AppGate, onUnlock: (CharArray) -> Unit) {
    FollowSystemPaper()
    val unlocking = gate == AppGate.Unlocking
    val error = (gate as? AppGate.Locked)?.error
    var secret by remember { mutableStateOf("") }
    val drops = remember { mutableStateListOf<Drop>() }
    val grow = remember { Animatable(1f) }
    val swirl = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        delay(250)
        focus.requestFocus()
        keyboard?.show()
    }

    // Unlocking stirs the water; a failure turns the ink vermilion and it dissolves.
    LaunchedEffect(gate) {
        if (unlocking) {
            swirl.animateTo(60f, tween(60_000, easing = LinearEasing))
        } else if (error != null) {
            fade.animateTo(0f, tween(900))
            drops.clear()
            repeat(secret.length) { drops.add(Drop()) } // typed during the fade
            swirl.snapTo(0f)
            fade.snapTo(1f)
            focus.requestFocus()
            keyboard?.show()
        }
    }

    fun submit() {
        if (unlocking || secret.isEmpty()) return
        keyboard?.hide()
        onUnlock(secret.toCharArray())
        secret = ""
    }

    Box(
        Modifier.fillMaxSize().washi(seed = "unlock").systemBarsPadding().imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        BasicTextField(
            value = secret,
            onValueChange = { new ->
                if (unlocking) return@BasicTextField
                val added = new.length > secret.length
                while (drops.size > new.length) drops.removeAt(drops.lastIndex)
                while (drops.size < new.length) drops.add(Drop())
                secret = new
                if (added) scope.launch { grow.snapTo(0f); grow.animateTo(1f, tween(380)) }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.size(1.dp).alpha(0f).focusRequester(focus),
        )
        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "Unlock" }
                .noRippleClickable(onClick = {
                    if (secret.isEmpty()) {
                        focus.requestFocus()
                        keyboard?.show()
                    } else {
                        submit()
                    }
                }),
        ) {
            val unit = size.minDimension
            // A still ring marks the water before the first drop.
            if (drops.isEmpty()) drawCircle(VaultColors.Divider, unit * 0.18f, center, alpha = 0.7f)
            val shown = drops.takeLast(MAX_DRAWN)
            shown.forEachIndexed { i, drop ->
                val path = Path()
                val own = drop.r * if (i == shown.lastIndex) grow.value else 1f
                for (k in 0 until EDGE) {
                    val t = (2 * PI * k / EDGE).toFloat()
                    var x = drop.x + cos(t) * own
                    var y = drop.y + sin(t) * own
                    for (j in i + 1 until shown.size) {
                        val d = shown[j]
                        val r = d.r * if (j == shown.lastIndex) grow.value else 1f
                        val dx = x - d.x
                        val dy = y - d.y
                        val m = sqrt(1f + r * r / (dx * dx + dy * dy).coerceAtLeast(0.00001f))
                        x = d.x + dx * m
                        y = d.y + dy * m
                    }
                    val far = hypot(x, y)
                    val angle = atan2(y, x) + swirl.value * exp(-far * 3f)
                    val p = center + Offset(cos(angle) * far, sin(angle) * far) * unit
                    if (k == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                }
                path.close()
                val ink = when {
                    error != null && fade.value < 1f -> VaultColors.Seal
                    i % 2 == 0 -> VaultColors.Accent
                    else -> VaultColors.Panel
                }
                drawPath(path, ink, alpha = fade.value)
            }
        }
        // Words only for real failures (memory, damaged file), which ink cannot explain.
        if (error != null && error != "Wrong password") {
            BasicText(
                text = error,
                style = TextStyle(color = VaultColors.Danger, fontSize = 13.sp),
                modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp),
            )
        }
    }
}
