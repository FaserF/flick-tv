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
