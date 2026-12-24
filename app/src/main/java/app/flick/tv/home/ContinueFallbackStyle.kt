package app.flick.tv.home

import androidx.compose.ui.graphics.Color
import java.util.Locale
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

data class ContinueFallbackPalette(
    val baseStart: Color,
    val baseEnd: Color,
    val glowColor: Color,
    val accentColor: Color,
    val glowCenterX: Float,
    val glowCenterY: Float,
    val variant: Int,
)

/**
 * Deterministic multi-variant cinematic fallback styles for Continue Watching cards
 * when provider artwork is missing or blocked by unexported content providers.
 */
object ContinueFallbackStyles {
    val palettes: List<ContinueFallbackPalette> = listOf(
        // 0: Sapphire Cinema
        ContinueFallbackPalette(Color(0xFF0A1D36), Color(0xFF163B63), M3ExpressiveTokens.AccentPrimary, FaserfDarkColors.Info, 0.78f, 0.25f, 0),
        // 1: Crimson Dusk
        ContinueFallbackPalette(Color(0xFF2B101E), Color(0xFF4C1D35), M3ExpressiveTokens.AccentDanger, Color(0xFFFDA4AF), 0.22f, 0.20f, 1),
        // 2: Emerald Aurora
        ContinueFallbackPalette(Color(0xFF082422), Color(0xFF134E4A), FaserfDarkColors.Ok, Color(0xFF6EE7B7), 0.80f, 0.72f, 2),
        // 3: Royal Amethyst
        ContinueFallbackPalette(Color(0xFF1E1436), Color(0xFF3B2168), Color(0xFFA78BFA), Color(0xFFC4B5FD), 0.30f, 0.30f, 3),
        // 4: Golden Noir
        ContinueFallbackPalette(Color(0xFF241B0A), Color(0xFF4A3310), FaserfDarkColors.Warn, Color(0xFFFDE68A), 0.74f, 0.22f, 4),
        // 5: Arctic Cyan
        ContinueFallbackPalette(Color(0xFF09222C), Color(0xFF155E75), Color(0xFF22D3EE), Color(0xFF67E8F9), 0.24f, 0.75f, 5),
        // 6: Magenta Velvet
        ContinueFallbackPalette(Color(0xFF2A102F), Color(0xFF5B1B61), Color(0xFFE879F9), Color(0xFFF0ABFC), 0.76f, 0.28f, 6),
        // 7: Indigo Horizon
        ContinueFallbackPalette(Color(0xFF131A38), Color(0xFF263370), M3ExpressiveTokens.AccentTertiary, Color(0xFFA5B4FC), 0.28f, 0.26f, 7),
    )

    fun selectVariantIndex(packageName: String, title: String, count: Int = palettes.size): Int {
        if (count <= 0) return 0
        val input = "${packageName.trim().lowercase(Locale.ROOT)}:${title.trim().lowercase(Locale.ROOT)}"
        var hash = 0x811c9dc5.toInt()
        for (ch in input) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return (hash and 0x7FFFFFFF) % count
    }

    fun forItem(packageName: String, title: String): ContinueFallbackPalette =
        palettes[selectVariantIndex(packageName, title)]
}
