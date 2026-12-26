package app.flick.tv.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.ui.graphics.vector.ImageVector
import de.faserf.common.SmartFeedCard
import de.faserf.virtualapps.VirtualAppRegistry

internal fun feedIcon(key: String): ImageVector = when {
    key.startsWith("weather:") && key.contains("sun", ignoreCase = true) -> Icons.Default.WbSunny
    key.startsWith("weather:") -> Icons.Default.Cloud
    key == "alert" -> Icons.Default.NotificationsActive
    key == "deal" -> Icons.Default.LocalOffer
    key == "lights" || key == "ambilight" -> Icons.Default.Lightbulb
    key == "ha" -> Icons.Default.Hub
    key == "hermes" -> Icons.Default.SmartToy
    key == "media" -> Icons.Default.Movie
    key.startsWith("app:") -> Icons.Default.Apps
    else -> Icons.Default.AutoAwesome
}

/**
 * Maps a [SmartFeedCard] to its matching Virtual Plugin App ID so Smart Feed tiles
 * render cohesive Obsidian-Glass Virtual App logos next to the eyebrow label.
 */
internal fun resolveVirtualAppIdForFeedCard(card: SmartFeedCard): String? {
    val id = card.id.lowercase()
    val key = card.iconKey.lowercase()
    val action = card.actionType.lowercase()
    val badge = card.badge.lowercase()
    return when {
        key.startsWith("app:") || action == "app" -> null
        key.startsWith("weather:") -> null
        key == "music" || action == "tab_music" || action.startsWith("media_") || id.contains("music") || id == "media_now_playing" ->
            VirtualAppRegistry.CORE_MUSIC
        key == "media" || action == "tab_media" || id.contains("seerr") || id.contains("cinema") || id.contains("jellyfin") ->
            VirtualAppRegistry.CORE_MEDIA
        key == "video" || id.contains("video") || id.contains("youtube") || id.contains("shorts") ->
            VirtualAppRegistry.CORE_SHORTS
        key == "agents" || badge.contains("agent") || badge.contains("gemini") ->
            VirtualAppRegistry.CORE_AGENTS
        key == "hermes" || action == "tab_hermes" || id.contains("hermes") ->
            VirtualAppRegistry.CORE_HERMES
        key == "ha" || key == "lights" || key == "ambilight" || action == "tab_ha" || action == "ambilight_toggle" || id == "context_now" ->
            VirtualAppRegistry.CORE_GOOGLE_HOME
        key == "alert" || action == "open_notification_hub" || id.startsWith("hub_") ->
            VirtualAppRegistry.CORE_MESSAGING_HUB
        key == "deal" -> VirtualAppRegistry.HERMES_SHOP_STUDIO
        id.contains("update") -> VirtualAppRegistry.CORE_UPDATES
        id.contains("store") -> VirtualAppRegistry.CORE_STORE
        id.contains("remote") -> VirtualAppRegistry.CORE_TV_REMOTE
        action == "settings" -> VirtualAppRegistry.CORE_SETTINGS
        else -> VirtualAppRegistry.CORE_HERMES
    }
}

internal fun resolveAppPackageForFeedCard(card: SmartFeedCard): String? = when {
    card.iconKey.startsWith("app:") -> card.iconKey.removePrefix("app:").takeIf { it.isNotBlank() }
    card.actionType.equals("app", ignoreCase = true) -> card.target.takeIf { it.isNotBlank() }
    else -> null
}
