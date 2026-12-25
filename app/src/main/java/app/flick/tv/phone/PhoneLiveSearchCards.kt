// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.designsystem.motion.FaserfMotion

/**
 * Grouped Material You live result cards inside Universal Search:
 * Google suggestions -> Jellyfin/Spotify/Music Hub media cards -> Aurora/F-Droid Store cards.
 */
@Composable
internal fun PhoneLiveSearchResultsSection(
    query: String,
    bundle: LiveSearchBundle,
    showStoreSearchChip: Boolean,
    onOpenCinemaItem: (String) -> Unit,
    onOpenMusicHub: () -> Unit,
    onHideKeyboard: () -> Unit,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    if (bundle.isEmpty && !showStoreSearchChip) return
    val enterAnim = if (reducedMotion) fadeIn(snap()) else fadeIn(FaserfMotion.fastTween()) + expandVertically(FaserfMotion.spatialSnappy())
    val exitAnim = if (reducedMotion) fadeOut(snap()) else fadeOut(FaserfMotion.fastTween()) + shrinkVertically(FaserfMotion.fastTween())

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Google live autocomplete chips
        AnimatedVisibility(visible = bundle.googleSuggestions.isNotEmpty(), enter = enterAnim, exit = exitAnim) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                bundle.googleSuggestions.forEach { suggestion ->
                    Row(
                        modifier = Modifier
                            .pressScaleBounce(reducedMotion = reducedMotion)
                            .clip(RoundedCornerShape(999.dp))
                            .background(scheme.surfaceContainerHigh.copy(alpha = 0.90f))
                            .clickable {
                                onHideKeyboard()
                                PhoneSystemActions.openWebSearch(context, suggestion)
                            }
                            .padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = scheme.primary, modifier = Modifier.size(14.dp))
                        Text(suggestion, color = scheme.onSurface, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }

        // Jellyfin / Spotify / Music Hub cards
        AnimatedVisibility(visible = bundle.mediaHits.isNotEmpty(), enter = enterAnim, exit = exitAnim) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                bundle.mediaHits.forEach { hit ->
                    Row(
                        modifier = Modifier
                            .width(176.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion)
                            .clip(RoundedCornerShape(16.dp))
                            .background(scheme.secondaryContainer.copy(alpha = 0.85f))
                            .clickable {
                                onHideKeyboard()
                                when (hit.source) {
                                    LiveMediaSource.JELLYFIN, LiveMediaSource.SEERR, LiveMediaSource.LIVE_TV -> onOpenCinemaItem(hit.id)
                                    LiveMediaSource.VIDEO -> {
                                        val eco = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
                                        if (eco != null) eco.openVideoOrBridge(hit.id)
                                        else onOpenMusicHub()
                                    }
                                    LiveMediaSource.STREAMING -> {
                                        val eco = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
                                        if (eco != null) eco.openOverlay(app.flick.tv.EcosystemOverlay.Media(initialTab = "streaming"))
                                    }
                                    LiveMediaSource.SPOTIFY -> PhoneLiveSearchEngine.openSpotifySearch(context, hit.query.ifBlank { query })
                                    LiveMediaSource.MUSIC_HUB -> {
                                        val eco = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
                                        if (eco != null) eco.openMusicWithPayload(hit.title)
                                        else onOpenMusicHub()
                                    }
                                }
                            }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!hit.imageUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = hit.imageUrl,
                                contentDescription = hit.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(36.dp, 46.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(
                                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(scheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = when (hit.source) {
                                        LiveMediaSource.JELLYFIN, LiveMediaSource.SEERR, LiveMediaSource.LIVE_TV, LiveMediaSource.STREAMING -> Icons.Rounded.Movie
                                        LiveMediaSource.VIDEO -> Icons.Rounded.Search
                                        LiveMediaSource.SPOTIFY -> Icons.Rounded.MusicNote
                                        LiveMediaSource.MUSIC_HUB -> Icons.Rounded.LibraryMusic
                                    },
                                    contentDescription = null,
                                    tint = scheme.onPrimaryContainer,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(hit.title, color = scheme.onSecondaryContainer, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(hit.subtitle, color = scheme.onSecondaryContainer.copy(alpha = 0.78f), fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        // Aurora Store / F-Droid cards + quick store search pill
        AnimatedVisibility(visible = bundle.storeHits.isNotEmpty() || showStoreSearchChip, enter = enterAnim, exit = exitAnim) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                bundle.storeHits.forEach { app ->
                    Row(
                        modifier = Modifier
                            .width(172.dp)
                            .height(50.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion)
                            .clip(RoundedCornerShape(14.dp))
                            .background(scheme.surfaceContainerHigh.copy(alpha = 0.92f))
                            .clickable {
                                onHideKeyboard()
                                PhoneLiveSearchEngine.openInStoreOrAurora(context, app.packageName, app.name)
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (!app.iconUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = app.iconUrl,
                                contentDescription = app.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Icon(Icons.Rounded.Shop, null, tint = scheme.primary, modifier = Modifier.size(22.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(app.name, color = scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(app.sourceLabel, color = scheme.onSurfaceVariant, fontSize = 10.sp, maxLines = 1)
                        }
                    }
                }
                if (showStoreSearchChip) {
                    Row(
                        modifier = Modifier
                            .pressScaleBounce(reducedMotion = reducedMotion)
                            .clip(RoundedCornerShape(999.dp))
                            .background(scheme.primaryContainer)
                            .clickable {
                                onHideKeyboard()
                                PhoneLiveSearchEngine.openInStoreOrAurora(context, "", query)
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(Icons.Rounded.Shop, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(15.dp))
                        Text(androidx.compose.ui.res.stringResource(app.flick.tv.R.string.phone_search_aurora_store), color = scheme.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}
