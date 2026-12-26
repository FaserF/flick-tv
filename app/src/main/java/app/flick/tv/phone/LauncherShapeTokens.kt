// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/**
 * Unified expressive rounded shape tokens matching Pixel Launcher (Android 17/18)
 * and Lawnchair styling across sheets, cards, dialogs, search groups, and pills.
 */
object LauncherShapeTokens {
    val SheetTop = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val CardLarge = RoundedCornerShape(28.dp)
    val Dialog = RoundedCornerShape(24.dp)
    val Group = RoundedCornerShape(20.dp)
    val Tile = RoundedCornerShape(16.dp)
    val Pill = RoundedCornerShape(999.dp)
}
