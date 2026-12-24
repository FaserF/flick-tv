// SPDX-License-Identifier: MIT
package app.flick.tv.style

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.wallpaper.BuiltInWallpaper
import app.flick.tv.wallpaper.BuiltInWallpapers
import app.flick.tv.wallpaper.validOnlinePhotoUrl
import coil.compose.AsyncImage
import de.faserf.wallpaperstyle.SystemWallpaperTarget
import de.faserf.wallpaperstyle.WallpaperCatalogRegistry
import de.faserf.wallpaperstyle.WallpaperCollectionId

/**
 * Pixel-grade Wallpaper Collection Picker sheet supporting curated collections,
 * gallery photos, photo folders, live wallpapers (Phone), online URLs, and
 * Phone target selection (Launcher only / Home / Lock / Both).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WallpaperPickerSheet(
    isTv: Boolean,
    selectedUri: String?,
    onSelectBuiltIn: (BuiltInWallpaper, SystemWallpaperTarget) -> Unit,
    onUseAllSlideshow: () -> Unit,
    onChoosePhotos: () -> Unit,
    onChooseFolder: () -> Unit,
    onOpenLiveWallpapers: () -> Unit,
    onAddOnlineUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var pendingTargetItem by remember { mutableStateOf<BuiltInWallpaper?>(null) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlText by remember { mutableStateOf("") }
    var urlError by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = scheme.surfaceContainerLow,
        contentColor = scheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                "Choose wallpaper",
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
            )

            // Source quick actions
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = { onChoosePhotos(); onDismiss() }, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.PhotoLibrary, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_my_photos))
                }
                FilledTonalButton(onClick = { onChooseFolder(); onDismiss() }, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.FolderOpen, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_folder))
                }
                if (!isTv) {
                    FilledTonalButton(onClick = { onOpenLiveWallpapers(); onDismiss() }, shape = RoundedCornerShape(999.dp)) {
                        Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_live))
                    }
                }
                FilledTonalButton(onClick = { showUrlDialog = true }, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.Link, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("URL")
                }
                FilledTonalButton(onClick = { onUseAllSlideshow(); onDismiss() }, shape = RoundedCornerShape(999.dp)) {
                    Icon(Icons.Rounded.SkipNext, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_slideshow_all))
                }
            }

            // Unified Collections from repo-template WallpaperCatalogRegistry
            WallpaperCollectionId.entries.forEach { collection ->
                val entries = remember(collection) { WallpaperCatalogRegistry.byCollection(collection) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(collection.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
                    Text(collection.subtitle, fontSize = 12.sp, color = scheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        entries.forEach { entry ->
                            val builtIn = BuiltInWallpapers.items.firstOrNull { it.id == entry.id } ?: return@forEach
                            val selected = builtIn.uri == selectedUri
                            Column(
                                modifier = Modifier
                                    .width(if (isTv) 168.dp else 112.dp)
                                    .clickable {
                                        if (isTv) {
                                            onSelectBuiltIn(builtIn, SystemWallpaperTarget.LAUNCHER_ONLY)
                                            onDismiss()
                                        } else {
                                            pendingTargetItem = builtIn
                                        }
                                    },
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(if (isTv) 16f / 9f else 9f / 14f)
                                        .clip(RoundedCornerShape(16.dp))
                                        .then(
                                            if (selected) Modifier.border(2.5.dp, scheme.primary, RoundedCornerShape(16.dp))
                                            else Modifier.border(1.dp, scheme.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                                        ),
                                ) {
                                    AsyncImage(
                                        model = builtIn.drawable,
                                        contentDescription = builtIn.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    if (selected) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(22.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(scheme.primary),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Rounded.Check, null, tint = scheme.onPrimary, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                }
                                Text(
                                    builtIn.title,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (selected) scheme.primary else scheme.onSurface,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingTargetItem?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingTargetItem = null },
            title = { Text("Set \"${item.title}\"") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SystemWallpaperTarget.entries.forEach { target ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelectBuiltIn(item, target)
                                    pendingTargetItem = null
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(target.label, fontSize = 15.sp, color = scheme.onSurface)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pendingTargetItem = null }) { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_cancel)) }
            },
        )
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            title = { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_add_online_url)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = urlText,
                        onValueChange = { urlText = it; urlError = null },
                        label = { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_https_image_url)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    urlError?.let { Text(it, color = scheme.error, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = urlText.trim()
                    if (!validOnlinePhotoUrl(trimmed)) {
                        urlError = "Enter a valid HTTP/HTTPS image URL without credentials."
                    } else {
                        onAddOnlineUrl(trimmed)
                        showUrlDialog = false
                        urlText = ""
                        onDismiss()
                    }
                }) { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_add)) }
            },
            dismissButton = { TextButton(onClick = { showUrlDialog = false }) { Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.style_cancel)) } },
        )
    }
}
