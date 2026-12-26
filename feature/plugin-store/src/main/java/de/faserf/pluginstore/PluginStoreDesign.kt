package de.faserf.pluginstore

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.common.M3ExpressiveTokens

/**
 * Shared visual tokens for the SmartHome Launcher Plugin Store & AI Plugin Studio.
 */
internal object PluginStoreDesign {
    val SurfaceBase = M3ExpressiveTokens.SurfaceBase
    val SurfaceElevated = M3ExpressiveTokens.SurfaceContainerLow
    val CardFill = M3ExpressiveTokens.GlassFill
    val CardBorder = M3ExpressiveTokens.GlassHairline
    val PillFill = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.30f)

    val AccentPrimary = M3ExpressiveTokens.AccentPrimary
    val AccentSecondary = M3ExpressiveTokens.AccentSecondary
    val AccentPurple = Color(0xFFA78BFA)
    val AccentPositive = M3ExpressiveTokens.AccentPositive
    val AccentWarning = M3ExpressiveTokens.AccentWarning
    val AccentDanger = M3ExpressiveTokens.AccentDanger

    val CardRadius = 16.dp
    val PillRadius = 999.dp
}
