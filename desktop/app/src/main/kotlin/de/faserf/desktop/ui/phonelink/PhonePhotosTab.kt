// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.phonelink

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.phonelink.DesktopClipboardSync
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.phonelink.PhoneLinkState
import de.faserf.desktop.phonelink.PhonePhotoItem
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage
import java.nio.file.Files
import java.nio.file.Paths

private fun decodeBitmap(bytes: ByteArray?): ImageBitmap? {
    if (bytes == null || bytes.isEmpty()) return null
    return runCatching { SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull()
}

/** Camera Roll gallery with thumbnail grid, full-resolution modal, Save to PC & Copy Image to Clipboard. */
@Composable
fun PhonePhotosTab(state: PhoneLinkState, client: DesktopPhoneLinkClient) {
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<PhonePhotoItem?>(null) }
    var fullBytes by remember { mutableStateOf<ByteArray?>(null) }
    var status by remember { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (status.isNotBlank()) Text(status, color = DesktopColors.AccentSecondary)
        if (state.photos.isEmpty()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_pl_no_phone_photos_loaded_click_refresh_to_sy"), modifier = Modifier.padding(18.dp), color = DesktopColors.TextMuted)
            }
            return@Column
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(140.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(state.photos, key = { it.id }) { photo ->
                val bmp = remember(photo.id, photo.thumbBytes) { decodeBitmap(photo.thumbBytes) }
                GlassCard(
                    modifier = Modifier.fillMaxWidth().clickable {
                        selected = photo
                        fullBytes = null
                        scope.launch { fullBytes = client.fetchPhotoFull(photo.id) }
                    },
                ) {
                    Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp,
                                contentDescription = photo.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                            )
                        }
                        Text(photo.name, maxLines = 1, overflow = TextOverflow.Ellipsis, color = DesktopColors.TextMuted)
                    }
                }
            }
        }
    }

    selected?.let { photo ->
        val previewBmp = remember(fullBytes, photo.thumbBytes) { decodeBitmap(fullBytes ?: photo.thumbBytes) }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(photo.name) },
            text = {
                if (previewBmp != null) {
                    Image(
                        bitmap = previewBmp,
                        contentDescription = photo.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                    )
                } else {
                    Text(tr("desk_pl_loading_full_resolution"))
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val bytes = fullBytes ?: photo.thumbBytes ?: return@OutlinedButton
                        val ok = DesktopClipboardSync.copyImageBytesToClipboard(bytes)
                        status = if (ok) "Copied image to clipboard" else "Copy failed"
                    }) { Text(tr("desk_pl_copy_image")) }
                    Button(onClick = {
                        val bytes = fullBytes ?: photo.thumbBytes ?: return@Button
                        runCatching {
                            val dir = Paths.get(System.getProperty("user.home"), "Pictures", "SmartHomeLauncher")
                            Files.createDirectories(dir)
                            val target = dir.resolve(photo.name.ifBlank { "photo_${photo.id}.jpg" })
                            Files.write(target, bytes)
                            status = "Saved to $target"
                        }.onFailure { err -> status = "Save failed: ${err.message}" }
                    }) { Text(tr("desk_pl_save_to_pc")) }
                }
            },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(tr("desk_pl_close")) } },
        )
    }
}
