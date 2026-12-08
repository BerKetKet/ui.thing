package vault.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.launch

private const val POINTS = 20

/** Fold depths. Random, and never derived from what is typed. */
private fun randomFolds() = FloatArray(POINTS * 3) { Random.nextFloat() }

private class Folds {
    var from = randomFolds()
    var to = from
    val progress = Animatable(1f)
    fun at(i: Int) = from[i] + (to[i] - from[i]) * progress.value
    suspend fun refold(millis: Int = 220) {
        from = FloatArray(from.size) { at(it) }
        to = randomFolds()
        progress.snapTo(0f)
        progress.animateTo(1f, tween(millis))
    }
}

/** Three nested twenty-point folded layers. */
@Composable
private fun Origami(folds: Folds, scale: Float, wrong: Boolean, modifier: Modifier) {
    Canvas(modifier.size(280.dp)) {
        folds.progress.value // redraw while folding
        val base = if (wrong) VaultColors.Seal else VaultColors.Accent
        val step = (2 * PI / POINTS).toFloat()
        val radius = size.minDimension / 2 * scale
        listOf(1f, 0.66f, 0.36f).forEachIndexed { layer, layerScale ->
            fun polar(angle: Float, r: Float) = center + Offset(cos(angle) * r, sin(angle) * r)
            for (i in 0 until POINTS) {
                val f = folds.at(layer * POINTS + i)
                val a = i * step + layer * step / 2 + (f - 0.5f) * step
                val tip = polar(a, radius * layerScale * (0.74f + 0.26f * f))
                for (side in listOf(-1, 1)) {
                    val valley = polar(i * step + layer * step / 2 + side * step / 2, radius * layerScale * 0.66f)
                    val face = Path().apply {
                        moveTo(center.x, center.y); lineTo(valley.x, valley.y); lineTo(tip.x, tip.y); close()
                    }
                    val shade = if (side < 0) 0.35f + 0.5f * f else 0.1f + 0.3f * f
                    drawPath(face, lerp(VaultColors.Divider, base, shade))
                    drawPath(face, VaultColors.Background.copy(alpha = 0.5f), style = Stroke(1.5f))
                }
            }
        }
    }
}

/** Shown while restoring: the same object, folding by itself. */
@Composable
fun OrigamiWaiting() {
    FollowSystemPaper()
    val folds = remember { Folds() }
    LaunchedEffect(Unit) { while (true) folds.refold(700) }
    Box(Modifier.fillMaxSize().washi(seed = "login"), contentAlignment = Alignment.Center) {
        Origami(folds, 1f, false, Modifier)
    }
}

@Composable
fun KoofrLoginPanel(error: String?, onConnect: (CharArray) -> Unit) {
    FollowSystemPaper()
    var secret by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(false) }
    val folds = remember { Folds() }
    val scale = remember { Animatable(0.5f) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    // A rejected attempt: the paper crumples, in vermilion.
    LaunchedEffect(error) {
        if (error != null) repeat(4) { folds.refold(90) }
    }

    fun submit() {
        if (secret.isEmpty()) return
        keyboard?.hide()
        onConnect(secret.toCharArray())
        secret = ""
    }

    fun tap() {
        if (open && secret.isNotEmpty()) return submit()
        focus.requestFocus()
        keyboard?.show()
        if (!open) {
            open = true
            scope.launch { repeat(3) { folds.refold(160) } }
            scope.launch { scale.animateTo(1f, tween(480)) }
        }
    }

    Box(
        Modifier.fillMaxSize().washi(seed = "login").systemBarsPadding().imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        BasicTextField(
            value = secret,
            onValueChange = {
                secret = it
                scope.launch { folds.refold() }
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.size(1.dp).alpha(0f).focusRequester(focus),
        )
        Origami(
            folds, scale.value, error != null,
            Modifier
                .semantics { contentDescription = "Connect" }
                .noRippleClickable(onClick = { tap() }),
        )
    }
}
