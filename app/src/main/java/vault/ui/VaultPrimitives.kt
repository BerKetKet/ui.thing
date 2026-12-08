package vault.ui

import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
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
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun Modifier.noRippleClickable(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return this.clickable(
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        onClick = onClick,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.noRippleCombinedClickable(
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return this.combinedClickable(
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        onLongClick = onLongClick,
        onClick = onClick,
    )
}

@Composable
internal fun VaultDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(VaultColors.Divider),
    )
}

internal enum class ButtonStyle {
    Accent,
    Secondary,
    Danger,
}

@Composable
internal fun VaultActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.Secondary,
    enabled: Boolean = true,
    tag: String = "",
) {
    val bgColor = when {
        !enabled -> VaultColors.Panel
        style == ButtonStyle.Accent -> VaultColors.Accent
        style == ButtonStyle.Danger -> VaultColors.Background
        else -> VaultColors.Background
    }
    val borderColor = when {
        !enabled -> VaultColors.Divider
        style == ButtonStyle.Accent -> VaultColors.Accent
        style == ButtonStyle.Danger -> VaultColors.Danger
        else -> VaultColors.Divider
    }
    val textColor = when {
        !enabled -> VaultColors.TextSecondary
        style == ButtonStyle.Accent -> VaultColors.TextOnAccent
        style == ButtonStyle.Danger -> VaultColors.Danger
        else -> VaultColors.Text
    }
    val shape = TornShape

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .background(bgColor, shape)
            .border(1.dp, borderColor, shape)
            .noRippleClickable(enabled = enabled, onClick = onClick)
            .then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier)
            .semantics { role = Role.Button }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = textColor,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = VaultType.family,
            ),
        )
    }
}

@Composable
internal fun VaultTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    tag: String = "",
    monospace: Boolean = false,
    masked: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = TornShape
    val borderColor = if (focused) VaultColors.Accent else VaultColors.Divider

    Column(modifier = modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) {
            BasicText(
                text = label,
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = VaultType.family,
                ),
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .background(VaultColors.Background, shape)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (value.isEmpty()) {
                BasicText(
                    text = placeholder,
                    style = TextStyle(
                        color = VaultColors.TextSecondary,
                        fontSize = 15.sp,
                        fontFamily = if (monospace) FontFamily.Monospace else VaultType.family,
                    ),
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                minLines = minLines,
                keyboardOptions = keyboardOptions,
                visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
                cursorBrush = SolidColor(VaultColors.Accent),
                textStyle = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 15.sp,
                    fontFamily = if (monospace) FontFamily.Monospace else VaultType.family,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused }
                    .then(if (tag.isNotEmpty()) Modifier.testTag(tag) else Modifier),
            )
        }
    }
}

@Composable
internal fun PlusGlyph(color: Color, contentDescriptionText: String, size: Dp = 18.dp) {
    Canvas(Modifier.size(size).semantics { contentDescription = contentDescriptionText }) {
        val w = this.size.width
        for (i in 0..3) kite(color, i * 90f, 0.5f, 0.13f)
    }
}

@Composable
internal fun CloseGlyph(color: Color, contentDescriptionText: String, size: Dp = 16.dp) {
    Canvas(Modifier.size(size).semantics { contentDescription = contentDescriptionText }) {
        val w = this.size.width
        for (i in 0..3) kite(color, 45f + i * 90f, 0.5f, 0.08f)
    }
}

@Composable
internal fun LockGlyph(color: Color, contentDescriptionText: String, size: Dp = 18.dp) {
    Canvas(Modifier.size(size).semantics { contentDescription = contentDescriptionText }) {
        val w = this.size.width
        drawArc(color, 180f, 180f, false, at(0.28f, 0.08f), Size(w * 0.44f, w * 0.56f), style = Stroke(w * 0.09f))
        fold(color, 0.14f to 0.44f, 0.86f to 0.44f, 0.5f to 0.7f)
        fold(color.copy(alpha = 0.6f), 0.14f to 0.44f, 0.5f to 0.7f, 0.14f to 0.94f)
        fold(color.copy(alpha = 0.6f), 0.86f to 0.44f, 0.5f to 0.7f, 0.86f to 0.94f)
        fold(color.copy(alpha = 0.85f), 0.14f to 0.94f, 0.5f to 0.7f, 0.86f to 0.94f)
    }
}

@Composable
internal fun SlidersGlyph(color: Color, contentDescriptionText: String, size: Dp = 18.dp) {
    Canvas(Modifier.size(size).semantics { contentDescription = contentDescriptionText }) {
        val w = this.size.width
        for (i in 0..5) kite(color.copy(alpha = if (i % 2 == 0) 1f else 0.6f), i * 60f, 0.52f, 0.2f)
    }
}

@Composable
internal fun SearchGlyph(color: Color, contentDescriptionText: String, size: Dp = 16.dp) {
    Canvas(Modifier.size(size).semantics { contentDescription = contentDescriptionText }) {
        val w = this.size.width
        drawArc(color, 70f, 320f, false, at(0.08f, 0.08f), Size(w * 0.66f, w * 0.66f), style = Stroke(w * 0.1f, cap = StrokeCap.Round))
        fold(color, 0.62f to 0.7f, 0.7f to 0.62f, 0.96f to 0.96f)
    }
}

@Composable
internal fun BackGlyph(color: Color, contentDescriptionText: String, size: Dp = 18.dp) {
    Canvas(Modifier.size(size).semantics { contentDescription = contentDescriptionText }) {
        val w = this.size.width
        fold(color, 0.1f to 0.5f, 0.72f to 0.12f, 0.46f to 0.5f)
        fold(color.copy(alpha = 0.6f), 0.1f to 0.5f, 0.46f to 0.5f, 0.72f to 0.88f)
    }
}

private fun DrawScope.at(x: Float, y: Float) = Offset(size.width * x, size.width * y)

private fun DrawScope.fold(color: Color, a: Pair<Float, Float>, b: Pair<Float, Float>, c: Pair<Float, Float>) {
    val p = Path()
    listOf(a, b, c).forEachIndexed { i, q ->
        val o = at(q.first, q.second)
        if (i == 0) p.moveTo(o.x, o.y) else p.lineTo(o.x, o.y)
    }
    p.close()
    drawPath(p, color)
}

/** A folded point from the centre. */
private fun DrawScope.kite(color: Color, degrees: Float, length: Float, half: Float) {
    rotate(degrees) {
        fold(color, 0.5f to 0.5f, 0.5f - half to 0.5f - half, 0.5f to 0.5f - length)
        fold(color.copy(alpha = color.alpha * 0.65f), 0.5f to 0.5f, 0.5f to 0.5f - length, 0.5f + half to 0.5f - half)
    }
}
