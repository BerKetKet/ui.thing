@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package vault.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/** Shippori Mincho (OFL, Latin subset in assets/fonts). Other scripts fall back to the system. */
object VaultType {
    var family by mutableStateOf<FontFamily>(FontFamily.Serif)
}

@Composable
fun LoadMincho() {
    val assets = LocalContext.current.assets
    val mincho = remember {
        FontFamily(
            Font("fonts/mincho-regular.ttf", assets, FontWeight.Normal),
            Font("fonts/mincho-semibold.ttf", assets, FontWeight.SemiBold),
        )
    }
    SideEffect { VaultType.family = mincho }
}
