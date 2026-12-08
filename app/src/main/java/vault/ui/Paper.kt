package vault.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import kotlin.random.Random

@Composable
fun FollowSystemPaper() {
    LoadMincho()
    val dark = isSystemInDarkTheme()
    SideEffect { VaultColors.night = dark }
}

/** Washi: flat colour plus kozo fibres. [seed] is an entry id or a screen name, never a secret. */
fun Modifier.washi(color: Color = VaultColors.Background, seed: String = "washi") = drawWithCache {
    val r = Random(seed.hashCode())
    val count = (size.width * size.height / 2600f).toInt().coerceAtMost(900)
    val fibres = List(count) {
        val a = Offset(r.nextFloat() * size.width, r.nextFloat() * size.height)
        val b = a + Offset((r.nextFloat() - 0.5f) * 44f, (r.nextFloat() - 0.5f) * 20f)
        Triple(a, b, 0.04f + r.nextFloat() * 0.09f)
    }
    val ink = VaultColors.Text
    onDrawBehind {
        drawRect(color)
        fibres.forEach { (a, b, alpha) -> drawLine(ink.copy(alpha = alpha), a, b, 1.2f) }
    }
}

/** A folded sheet opening upward. */
@Composable
fun Modifier.unfold(key: Any): Modifier {
    val p = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { p.animateTo(1f, tween(320)) }
    return graphicsLayer {
        transformOrigin = TransformOrigin(0.5f, 1f)
        scaleY = 0.2f + 0.8f * p.value
        alpha = p.value
    }
}

/** Two sliding screens parting once. */
@Composable
fun ShojiOpen(onDone: () -> Unit) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(520)); onDone() }
    Canvas(Modifier.fillMaxSize()) {
        val half = size.width / 2
        listOf(-half * p.value, half + half * p.value).forEach { x ->
            drawRect(VaultColors.Panel, Offset(x, 0f), Size(half, size.height))
            for (i in 1..5) {
                val y = size.height * i / 6
                drawLine(VaultColors.Divider, Offset(x, y), Offset(x + half, y), 3f)
            }
            drawLine(VaultColors.Divider, Offset(x, 0f), Offset(x, size.height), 6f)
        }
    }
}

/** A brush stroke that runs dry as [fraction] falls. */
@Composable
fun InkStroke(fraction: Float, modifier: Modifier = Modifier) {
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val end = size.width * fraction.coerceIn(0f, 1f)
        for (i in 0..4) {
            val y = size.height * (i + 0.5f) / 5
            val reach = end * (1f - (i % 3) * 0.04f)
            drawLine(VaultColors.Accent.copy(alpha = 0.85f - i * 0.12f), Offset(0f, y), Offset(reach, y), size.height / 5, StrokeCap.Round)
        }
    }
}

/** Ink that fades over the 30 s clipboard window. [copies] restarts it. */
@Composable
fun InkBloom(copies: Int) {
    if (copies == 0) return
    val left = remember(copies) { Animatable(1f) }
    LaunchedEffect(copies) { left.animateTo(0f, tween(30_000, easing = LinearEasing)) }
    Canvas(Modifier.fillMaxWidth().height(18.dp)) {
        val c = Offset(size.height, size.height / 2)
        drawCircle(VaultColors.Accent.copy(alpha = left.value * 0.3f), size.height / 2, c)
        drawCircle(VaultColors.Accent.copy(alpha = left.value), size.height / 4, c)
    }
}
