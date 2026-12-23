package app.flick.tv.home

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import de.faserf.common.SmartFeedCard

/**
 * Unified Smart Widgets page for Pixel / Smartphone mode.
 * Replaces the legacy third-party AppWidgetHost & text-only picker with the
 * consistent M3 Expressive Smart Widgets deck shared with Android TV.
 */
@Composable
fun PixelPhoneWidgetsPage(
    cards: List<SmartFeedCard> = emptyList(),
    onOpenHa: () -> Unit = {},
    onOpenMedia: () -> Unit = {},
    onOpenRemote: () -> Unit = {},
    onSnoozeAlert: (String) -> Unit = {},
    onOpenHermes: () -> Unit = onOpenHa,
    onToggleMedia: () -> Unit = onOpenMedia,
    onNextMedia: () -> Unit = onOpenMedia,
    modifier: Modifier = Modifier,
) {
    UniversalWidgetsGrid(
        cards = cards,
        isPhone = true,
        onOpenHa = onOpenHa,
        onOpenMedia = onOpenMedia,
        onOpenRemote = onOpenRemote,
        onSnoozeAlert = onSnoozeAlert,
        onOpenHermes = onOpenHermes,
        onToggleMedia = onToggleMedia,
        onNextMedia = onNextMedia,
        modifier = modifier.fillMaxSize(),
    )
}
