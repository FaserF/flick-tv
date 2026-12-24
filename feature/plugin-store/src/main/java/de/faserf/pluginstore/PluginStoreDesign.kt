package de.faserf.pluginstore

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.common.M3ExpressiveTokens

/**
 * Shared visual tokens for the SmartHome Launcher Plugin Store & AI Plugin Studio.
 */
internal object PluginStoreDesign {
    val SurfaceBase = Color(0xFF040A16)
    val SurfaceElevated = Color(0xFF0C1526)
    val CardFill = Color(0x66111B2E)
    val CardBorder = M3ExpressiveTokens.GlassHairline
    val PillFill = Color(0x4D0F172A)

    val AccentPrimary = M3ExpressiveTokens.AccentPrimary
    val AccentSecondary = M3ExpressiveTokens.AccentSecondary
    val AccentPurple = Color(0xFFA78BFA)
    val AccentPositive = M3ExpressiveTokens.AccentPositive
    val AccentWarning = M3ExpressiveTokens.AccentWarning
    val AccentDanger = M3ExpressiveTokens.AccentDanger

    val CardRadius = 16.dp
    val PillRadius = 999.dp
}
