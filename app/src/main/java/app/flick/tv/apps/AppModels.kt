package app.flick.tv.apps

import android.graphics.drawable.Drawable

data class AppEntry(
    val packageName: String,
    val name: String,
    val artwork: Drawable? = null,
    val system: Boolean = false,
    val artworkIsBanner: Boolean = false,
    val canUninstall: Boolean = false,
    val icon: Drawable? = artwork,
    val category: Int = -1,
    val userSerial: Long = 0L,
    val componentName: String = "",
    val isWorkProfile: Boolean = false,
    val isPrivateSpace: Boolean = false,
    val isArchived: Boolean = false,
)

data class ContinueItem(
    val id: Long,
    val packageName: String,
    val title: String,
    val artwork: String?,
    val intentUri: String,
    val progress: Float = 0f,
    val subtitle: String = "",
    val remainingMinutes: Int = 0,
    val fallbackArtwork: String? = null,
    val posterArtwork: String? = null,
    val libraryName: String = "",
    val sourceKind: String = "",
    val continuityMilestone: String = "",
    val continuityBadge: String = "",
    val continuityHint: String = "",
)

data class PreviewChannel(
    val id: Long,
    val packageName: String,
    val displayName: String,
    val items: List<ContinueItem>,
    val internalProviderId: String = "",
)
