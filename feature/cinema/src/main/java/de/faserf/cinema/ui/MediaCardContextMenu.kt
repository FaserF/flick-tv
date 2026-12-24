// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.R
import de.faserf.cinemaproto.api.MediaItem

data class MediaContextActions(
    val onToggleWatched: (MediaItem, Boolean) -> Unit,
    val onPlayFromBeginning: (MediaItem) -> Unit,
    val onRemoveFromContinue: ((MediaItem) -> Unit)? = null,
    val onChooseVersion: ((MediaItem) -> Unit)? = null,
    val onPlayTrailer: ((MediaItem) -> Unit)? = null,
    val onGoToSeries: ((MediaItem) -> Unit)? = null,
    val onShufflePlay: ((MediaItem) -> Unit)? = null,
    val onToggleWatchlist: ((MediaItem) -> Unit)? = null,
    val onShowFileInfo: ((MediaItem) -> Unit)? = null,
    val onShowDeepLinkQr: ((MediaItem) -> Unit)? = null,
    val onDownloadOffline: ((MediaItem) -> Unit)? = null,
    val onReportIssue: ((MediaItem) -> Unit)? = null,
)

/**
 * Full Hold / Right-Click / Menu context sheet available across Movies, Series,
 * Collections, Continue Watching, and Seerr cards (TV D-Pad, Phone Touch & Desktop).
 */
@Composable
fun MediaCardContextMenu(
    item: MediaItem,
    actions: MediaContextActions,
    onDismiss: () -> Unit,
) {
    val isWatched = item.played
    val isSeriesOrCollection = item.type.equals("Series", true) || item.type.equals("BoxSet", true) || item.type.equals("Playlist", true)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        shape = RoundedCornerShape(18.dp),
        title = {
            Column {
                Text(item.seriesName?.takeIf { it.isNotBlank() } ?: item.name, color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                if (!item.seriesName.isNullOrBlank()) {
                    Text(item.name, color = CinemaColors.TextMuted, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                MenuActionRow(stringResource(if (isWatched) R.string.cinema_mark_unwatched else R.string.cinema_mark_watched)) {
                    actions.onToggleWatched(item, !isWatched); onDismiss()
                }
                MenuActionRow(stringResource(R.string.cinema_play_beginning)) {
                    actions.onPlayFromBeginning(item); onDismiss()
                }
                actions.onRemoveFromContinue?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_remove_continue)) { cb(item); onDismiss() }
                }
                actions.onChooseVersion?.takeIf { item.mediaSources.size > 1 }?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_choose_version)) { cb(item); onDismiss() }
                }
                actions.onPlayTrailer?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_trailer)) { cb(item); onDismiss() }
                }
                actions.onGoToSeries?.takeIf { !item.seriesId.isNullOrBlank() }?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_go_to_series)) { cb(item); onDismiss() }
                }
                actions.onShufflePlay?.takeIf { isSeriesOrCollection }?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_shuffle_play)) { cb(item); onDismiss() }
                }
                actions.onToggleWatchlist?.let { cb ->
                    MenuActionRow(stringResource(if (item.isFavorite) R.string.cinema_watchlist_remove else R.string.cinema_watchlist_add)) {
                        cb(item); onDismiss()
                    }
                }
                actions.onShowFileInfo?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_file_info)) { cb(item); onDismiss() }
                }
                actions.onShowDeepLinkQr?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_show_link_qr)) { cb(item); onDismiss() }
                }
                actions.onDownloadOffline?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_download_offline)) { cb(item); onDismiss() }
                }
                actions.onReportIssue?.let { cb ->
                    MenuActionRow(stringResource(R.string.cinema_report_issue)) { cb(item); onDismiss() }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cinema_close), color = Color.White)
            }
        },
    )
}

@Composable
private fun MenuActionRow(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label, color = CinemaColors.TextPrimary, fontSize = 13.5.sp, modifier = Modifier.fillMaxWidth())
    }
}
