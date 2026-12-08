package vault.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** Hand-torn washi edge; stable for a given size. */
object TornShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val jag = with(density) { 2.dp.toPx() }
        val step = with(density) { 7.dp.toPx() }
        val r = Random(size.width.toInt() * 31 + size.height.toInt())
        fun bite() = r.nextFloat() * jag
        val path = Path()
        path.moveTo(bite(), bite())
        var x = step
        while (x < size.width) { path.lineTo(x, bite()); x += step }
        var y = 0f
        while (y < size.height) { path.lineTo(size.width - bite(), y); y += step }
        x = size.width
        while (x > 0f) { path.lineTo(x, size.height - bite()); x -= step }
        y = size.height
        while (y > 0f) { path.lineTo(bite(), y); y -= step }
        path.close()
        return Outline.Generic(path)
    }
}

/** A small folded crest, one per entry, from its id only. */
@Composable
fun Mon(id: String) {
    Canvas(Modifier.size(34.dp)) {
        val r = Random(id.hashCode())
        val points = 5 + r.nextInt(6)
        val waist = 0.3f + r.nextFloat() * 0.45f
        val turn = r.nextFloat() * 6.28f
        val step = (2 * PI / points).toFloat()
        val radius = size.minDimension / 2
        fun at(a: Float, d: Float) = center + Offset(cos(a) * d, sin(a) * d)
        for (i in 0 until points) {
            val tip = at(turn + i * step, radius)
            for (side in listOf(-1, 1)) {
                val valley = at(turn + i * step + side * step / 2, radius * waist)
                val face = Path().apply {
                    moveTo(center.x, center.y); lineTo(valley.x, valley.y); lineTo(tip.x, tip.y); close()
                }
                drawPath(face, lerp(VaultColors.Divider, VaultColors.Accent, if (side < 0) 0.85f else 0.45f))
            }
        }
    }
}
