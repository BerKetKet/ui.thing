package vault.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun IncomingChipStack(
    items: List<IncomingItem>,
    onCopyCode: (String) -> Unit,
    onOpenLink: (String) -> Unit,
    onCopyLink: (String) -> Unit,
    onDismiss: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        items.forEach { item ->
            when (item) {
                is IncomingItem.Code -> IncomingCodeChip(
                    item = item,
                    onCopyCode = { onCopyCode(item.code) },
                    onDismiss = { onDismiss(item.id) },
                )

                is IncomingItem.Link -> IncomingLinkChip(
                    item = item,
                    onOpenLink = { onOpenLink(item.url) },
                    onCopyLink = { onCopyLink(item.url) },
                    onDismiss = { onDismiss(item.id) },
                )
            }
        }
    }
}

@Composable
private fun IncomingCodeChip(
    item: IncomingItem.Code,
    onCopyCode: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    val formattedCode = if (item.code.length == 6) {
        "${item.code.substring(0, 3)} ${item.code.substring(3)}"
    } else {
        item.code
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .background(VaultColors.Panel, shape)
            .border(1.dp, VaultColors.Divider, shape)
            .testTag("incoming_code_chip_${item.id}"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .noRippleClickable(onClick = onCopyCode)
                .semantics {
                    role = Role.Button
                    contentDescription = "Copy ${item.source.label} code ${item.code}"
                }
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        ) {
            BasicText(
                text = formattedCode,
                style = TextStyle(
                    color = VaultColors.Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.sp,
                ),
            )
            BasicText(
                text = item.source.label,
                style = TextStyle(
                    color = VaultColors.TextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Default,
                ),
            )
        }
        ChipDismissButton(
            description = "Dismiss incoming code",
            tag = "dismiss_incoming_${item.id}",
            onClick = onDismiss,
        )
    }
}

@Composable
private fun IncomingLinkChip(
    item: IncomingItem.Link,
    onOpenLink: () -> Unit,
    onCopyLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .background(VaultColors.Panel, shape)
            .border(1.dp, VaultColors.Divider, shape)
            .testTag("incoming_link_chip_${item.id}"),
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp)
                .noRippleCombinedClickable(
                    onClick = onOpenLink,
                    onLongClick = onCopyLink,
                )
                .semantics {
                    role = Role.Button
                    contentDescription = "Link from ${item.domain}. Tap to open, long press to copy."
                }
                .padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        ) {
            BasicText(
                text = item.domain,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = VaultColors.Text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Default,
                ),
            )
        }
        ChipDismissButton(
            description = "Dismiss incoming link",
            tag = "dismiss_incoming_${item.id}",
            onClick = onDismiss,
        )
    }
}

@Composable
private fun ChipDismissButton(
    description: String,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .noRippleClickable(onClick = onClick)
            .testTag(tag)
            .semantics {
                role = Role.Button
                contentDescription = description
            },
    ) {
        CloseGlyph(
            color = VaultColors.TextSecondary,
            contentDescriptionText = description,
            size = 14.dp,
        )
    }
}
