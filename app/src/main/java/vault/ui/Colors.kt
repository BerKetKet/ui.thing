package vault.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** Kami palette: kinari (unbleached washi) by day, konshi (indigo sutra paper) by night. */
object VaultColors {
    var night by mutableStateOf(true)
    private fun paper(day: Long, dark: Long) = Color(if (night) dark else day)
    val Background get() = paper(0xFFEFE9DC, 0xFF131A33)
    val Panel get() = paper(0xFFF7F3EA, 0xFF1B2444)
    val Divider get() = paper(0xFFD5CCB8, 0xFF303A5E)
    val Text get() = paper(0xFF1E1B18, 0xFFE9DFC4)
    val TextSecondary get() = paper(0xFF6B6358, 0xFF9AA0BC)
    val Accent get() = paper(0xFF2B2723, 0xFFD4AF5F)
    val TextOnAccent get() = paper(0xFFF7F3EA, 0xFF1A1405)
    val Danger get() = paper(0xFFA3163A, 0xFFFF8A9B)
    val Seal = Color(0xFFC8402F)
    val Scrim = Color(0x99000000)
}
