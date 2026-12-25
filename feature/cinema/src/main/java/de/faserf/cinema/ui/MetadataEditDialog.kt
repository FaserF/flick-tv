// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.EditableItemDto
import de.faserf.cinemaproto.api.RemoteImageResult
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class MetadataEditorTab(val label: String) {
    METADATA("Metadata"),
    ARTWORK("Artwork"),
}

/** Pure mapping helper turning form draft strings into an [EditableItemDto] ready for submission. */
internal object MetadataEditMapper {
    fun applyDraft(
        base: EditableItemDto,
        name: String,
        overview: String,
        yearText: String,
        rating: String,
        genresCsv: String,
        tagsCsv: String,
        studiosCsv: String,
        lockData: Boolean,
    ): EditableItemDto = base.copy(
        name = name.trim().ifBlank { base.name },
        overview = overview.trim().takeIf { it.isNotEmpty() },
        productionYear = yearText.trim().toIntOrNull(),
        officialRating = rating.trim().takeIf { it.isNotEmpty() },
        genres = parseCsv(genresCsv),
        tags = parseCsv(tagsCsv),
        studios = parseCsv(studiosCsv),
        lockData = lockData,
    )

    fun parseCsv(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

/**
 * In-app Metadata & Artwork editor backed by [de.faserf.cinemaproto.api.MetadataEditApi].
 * Strips read-only Trickplay blocks, mirrors Emby GenreItems/TagItems, and supports
 * searching & applying remote Primary/Backdrop/Logo artwork.
 */
@Composable
fun MetadataEditDialog(
    serverId: String,
    itemId: String,
    coordinator: CinemaSessionCoordinator,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf(MetadataEditorTab.METADATA) }
    var baseDto by remember(itemId) { mutableStateOf<EditableItemDto?>(null) }
    var name by remember(itemId) { mutableStateOf("") }
    var overview by remember(itemId) { mutableStateOf("") }
    var yearText by remember(itemId) { mutableStateOf("") }
    var rating by remember(itemId) { mutableStateOf("") }
    var genresText by remember(itemId) { mutableStateOf("") }
    var tagsText by remember(itemId) { mutableStateOf("") }
    var studiosText by remember(itemId) { mutableStateOf("") }
    var lockData by remember(itemId) { mutableStateOf(false) }

    var artworkType by remember { mutableStateOf("Primary") }
    var remoteImages by remember { mutableStateOf<List<RemoteImageResult>>(emptyList()) }
    var loadingImages by remember { mutableStateOf(false) }
    var loading by remember(itemId) { mutableStateOf(true) }
    var saving by remember(itemId) { mutableStateOf(false) }
    var statusMsg by remember(itemId) { mutableStateOf<String?>(null) }

    LaunchedEffect(serverId, itemId) {
        val srv = coordinator.vaultManager.ensureUserIdResolved(serverId)
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: run {
            statusMsg = "Server unavailable"
            loading = false
            return@LaunchedEffect
        }
        try {
            val dto = client.metadataEdit.getEditableItem(itemId)
            baseDto = dto
            name = dto.name
            overview = dto.overview.orEmpty()
            yearText = dto.productionYear?.toString().orEmpty()
            rating = dto.officialRating.orEmpty()
            genresText = dto.genres.joinToString(", ")
            tagsText = dto.tags.joinToString(", ")
            studiosText = dto.studios.joinToString(", ")
            lockData = dto.lockData
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("MetadataEditDialog", "Failed loading item $itemId", ex)
            statusMsg = ex.message ?: "Failed loading metadata"
        } finally {
            loading = false
        }
    }

    LaunchedEffect(activeTab, artworkType, serverId, itemId) {
        if (activeTab != MetadataEditorTab.ARTWORK) return@LaunchedEffect
        val client = coordinator.vaultManager.clientForServerId(serverId) ?: return@LaunchedEffect
        loadingImages = true
        try {
            remoteImages = client.metadataEdit.searchRemoteImages(itemId = itemId, type = artworkType, limit = 24).images
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("MetadataEditDialog", "Remote artwork search failed", ex)
            statusMsg = ex.message ?: "Artwork search failed"
        } finally {
            loadingImages = false
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Edit Metadata & Artwork", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetadataEditorTab.entries.forEach { tab ->
                        FilterChip(
                            selected = activeTab == tab,
                            onClick = { activeTab = tab; statusMsg = null },
                            label = { Text(tab.label, fontSize = 11.sp) },
                        )
                    }
                }
            }
        },
        text = {
            if (loading) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(color = CinemaColors.Accent)
                    Text("Loading metadata…", color = CinemaColors.TextMuted)
                }
            } else if (activeTab == MetadataEditorTab.METADATA) {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = overview, onValueChange = { overview = it }, label = { Text("Overview") }, maxLines = 4, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = yearText, onValueChange = { yearText = it.filter(Char::isDigit).take(4) }, label = { Text("Year") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = rating, onValueChange = { rating = it }, label = { Text("Rating") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = genresText, onValueChange = { genresText = it }, label = { Text("Genres (comma-separated)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = tagsText, onValueChange = { tagsText = it }, label = { Text("Tags (comma-separated)") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = studiosText, onValueChange = { studiosText = it }, label = { Text("Studios (comma-separated)") }, modifier = Modifier.fillMaxWidth())
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Lock metadata", color = CinemaColors.TextPrimary, fontSize = 13.sp)
                        Switch(checked = lockData, onCheckedChange = { lockData = it })
                    }
                    statusMsg?.let { Text(it, color = CinemaColors.BadgeHdr, fontSize = 12.sp) }
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Primary", "Backdrop", "Logo").forEach { imgType ->
                            FilterChip(
                                selected = artworkType == imgType,
                                onClick = { artworkType = imgType },
                                label = { Text(imgType, fontSize = 11.sp) },
                            )
                        }
                    }
                    if (loadingImages) {
                        CircularProgressIndicator(color = CinemaColors.Accent)
                    } else if (remoteImages.isEmpty()) {
                        Text("No remote $artworkType artwork found.", color = CinemaColors.TextMuted, fontSize = 12.sp)
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(remoteImages, key = { it.url }) { img ->
                                val aspect = if (artworkType == "Backdrop") 16f / 9f else 2f / 3f
                                val cardWidth = if (artworkType == "Backdrop") 180.dp else 112.dp
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = CinemaColors.Bg,
                                    modifier = Modifier.width(cardWidth).clickable {
                                        val client = coordinator.vaultManager.clientForServerId(serverId) ?: return@clickable
                                        saving = true
                                        scope.launch {
                                            runCatching { client.metadataEdit.downloadRemoteImage(itemId, artworkType, img.url) }
                                                .onSuccess { statusMsg = "Applied $artworkType from ${img.providerName}"; onSaved() }
                                                .onFailure { statusMsg = it.message ?: "Apply failed" }
                                            saving = false
                                        }
                                    },
                                ) {
                                    Column(modifier = Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        AsyncImage(
                                            model = img.thumbnailUrl ?: img.url,
                                            contentDescription = img.providerName,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxWidth().aspectRatio(aspect).clip(RoundedCornerShape(8.dp)),
                                        )
                                        Text(img.providerName, color = CinemaColors.TextPrimary, fontSize = 10.sp, maxLines = 1)
                                        if (img.width != null && img.height != null) {
                                            Text("${img.width}x${img.height}", color = CinemaColors.TextMuted, fontSize = 9.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    statusMsg?.let { Text(it, color = CinemaColors.Accent, fontSize = 12.sp) }
                }
            }
        },
        confirmButton = {
            if (activeTab == MetadataEditorTab.METADATA) {
                Button(
                    enabled = !loading && !saving && baseDto != null && name.isNotBlank(),
                    onClick = {
                        val dto = baseDto ?: return@Button
                        val client = coordinator.vaultManager.clientForServerId(serverId) ?: return@Button
                        saving = true
                        statusMsg = null
                        scope.launch {
                            try {
                                val updated = MetadataEditMapper.applyDraft(
                                    base = dto,
                                    name = name,
                                    overview = overview,
                                    yearText = yearText,
                                    rating = rating,
                                    genresCsv = genresText,
                                    tagsCsv = tagsText,
                                    studiosCsv = studiosText,
                                    lockData = lockData,
                                )
                                client.metadataEdit.updateItemMetadata(updated)
                                onSaved()
                                onDismiss()
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (ex: Exception) {
                                FaserfLogger.w("MetadataEditDialog", "Metadata save failed for $itemId", ex)
                                statusMsg = ex.message ?: "Save failed"
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) {
                    Text(if (saving) "Saving…" else "Save")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
