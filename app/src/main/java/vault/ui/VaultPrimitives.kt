package vault.ui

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
    val shape = RoundedCornerShape(10.dp)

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
                fontFamily = FontFamily.Default,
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
    val shape = RoundedCornerShape(10.dp)
    val borderColor = if (focused) VaultColors.Accent else VaultColors.Divider

    Column(modifier = modifier.fillMaxWidth()) {
        if (label.isNotEmpty()) {
            BasicText(
                text = label,
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Default,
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
                        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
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
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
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
internal fun PlusGlyph(
    color: Color,
    contentDescriptionText: String,
    size: Dp = 18.dp,
) {
    Canvas(
        modifier = Modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText },
    ) {
        val stroke = 2.dp.toPx()
        val halfW = this.size.width / 2f
        val halfH = this.size.height / 2f
        val inset = this.size.minDimension * 0.14f
        drawLine(color, Offset(halfW, inset), Offset(halfW, this.size.height - inset), stroke, StrokeCap.Round)
        drawLine(color, Offset(inset, halfH), Offset(this.size.width - inset, halfH), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun CloseGlyph(
    color: Color,
    contentDescriptionText: String,
    size: Dp = 16.dp,
) {
    Canvas(
        modifier = Modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText },
    ) {
        val stroke = 1.8.dp.toPx()
        val inset = this.size.minDimension * 0.18f
        drawLine(color, Offset(inset, inset), Offset(this.size.width - inset, this.size.height - inset), stroke, StrokeCap.Round)
        drawLine(color, Offset(this.size.width - inset, inset), Offset(inset, this.size.height - inset), stroke, StrokeCap.Round)
    }
}

@Composable
internal fun LockGlyph(
    color: Color,
    contentDescriptionText: String,
    size: Dp = 18.dp,
) {
    Canvas(
        modifier = Modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText },
    ) {
        val stroke = 1.75.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val bodyTop = h * 0.46f
        val bodyLeft = w * 0.16f
        val bodyWidth = w * 0.68f
        val bodyHeight = h * 0.44f
        drawRoundRect(
            color = color,
            topLeft = Offset(bodyLeft, bodyTop),
            size = Size(bodyWidth, bodyHeight),
            cornerRadius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx()),
            style = Stroke(width = stroke),
        )
        val shackleWidth = w * 0.42f
        val shackleLeft = (w - shackleWidth) / 2f
        drawArc(
            color = color,
            startAngle = 180f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(shackleLeft, h * 0.12f),
            size = Size(shackleWidth, h * 0.42f),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        drawLine(
            color = color,
            start = Offset(shackleLeft, h * 0.33f),
            end = Offset(shackleLeft, bodyTop),
            strokeWidth = stroke,
        )
        drawLine(
            color = color,
            start = Offset(shackleLeft + shackleWidth, h * 0.33f),
            end = Offset(shackleLeft + shackleWidth, bodyTop),
            strokeWidth = stroke,
        )
    }
}

@Composable
internal fun SlidersGlyph(
    color: Color,
    contentDescriptionText: String,
    size: Dp = 18.dp,
) {
    Canvas(
        modifier = Modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText },
    ) {
        val stroke = 1.75.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val pad = w * 0.12f
        val y1 = h * 0.28f
        val y2 = h * 0.72f
        val knobR = w * 0.11f
        drawLine(color, Offset(pad, y1), Offset(w - pad, y1), stroke, StrokeCap.Round)
        drawCircle(VaultColors.Panel, radius = knobR, center = Offset(w * 0.36f, y1))
        drawCircle(color, radius = knobR, center = Offset(w * 0.36f, y1), style = Stroke(stroke))
        drawLine(color, Offset(pad, y2), Offset(w - pad, y2), stroke, StrokeCap.Round)
        drawCircle(VaultColors.Panel, radius = knobR, center = Offset(w * 0.64f, y2))
        drawCircle(color, radius = knobR, center = Offset(w * 0.64f, y2), style = Stroke(stroke))
    }
}

@Composable
internal fun SearchGlyph(
    color: Color,
    contentDescriptionText: String,
    size: Dp = 16.dp,
) {
    Canvas(
        modifier = Modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText },
    ) {
        val stroke = 1.75.dp.toPx()
        val r = this.size.minDimension * 0.32f
        val center = Offset(this.size.width * 0.42f, this.size.height * 0.42f)
        drawCircle(color = color, radius = r, center = center, style = Stroke(stroke))
        val handleStart = Offset(center.x + r * 0.72f, center.y + r * 0.72f)
        val handleEnd = Offset(this.size.width * 0.88f, this.size.height * 0.88f)
        drawLine(color, handleStart, handleEnd, stroke, StrokeCap.Round)
    }
}

@Composable
internal fun BackGlyph(
    color: Color,
    contentDescriptionText: String,
    size: Dp = 18.dp,
) {
    Canvas(
        modifier = Modifier
            .size(size)
            .semantics { contentDescription = contentDescriptionText },
    ) {
        val stroke = 1.8.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val midY = h / 2f
        val leftX = w * 0.18f
        val rightX = w * 0.84f
        drawLine(color, Offset(leftX, midY), Offset(rightX, midY), stroke, StrokeCap.Round)
        drawLine(color, Offset(leftX, midY), Offset(w * 0.46f, h * 0.22f), stroke, StrokeCap.Round)
        drawLine(color, Offset(leftX, midY), Offset(w * 0.46f, h * 0.78f), stroke, StrokeCap.Round)
    }
}
