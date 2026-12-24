// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.PhoneNotificationBadge

/**
 * Single clean dock cluster supporting portrait bottom Hotseat + QSB pill
 * and landscape vertical side-dock rail (`verticalRail = true`).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhoneBottomDockAndQsb(
    dockSlots: List<PhoneDockItem>,
    appsByPkg: Map<String, AppEntry>,
    predictedApps: List<AppEntry>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    aiLabel: String,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLongPressApp: (AppEntry, Rect?) -> Unit,
    onOpenFolder: (PhoneDockItem.Folder, Rect?) -> Unit,
    onLaunchShortcut: (PhoneDockItem.Shortcut, Rect?) -> Unit,
    onOpenInstantSearch: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenQrOrLens: () -> Unit,
    onOpenAi: () -> Unit,
    onLongPressAi: () -> Unit,
    modifier: Modifier = Modifier,
    verticalRail: Boolean = false,
) {
    val pinnedPkgs = dockSlots.flatMap { slot ->
        when (slot) {
            is PhoneDockItem.App -> listOf(slot.packageName)
            is PhoneDockItem.Folder -> slot.packages
            else -> emptyList()
        }
    }.toSet()
    val fallbackQueue = if (config.hybridHotseatEnabled) {
        predictedApps.filter { it.packageName !in pinnedPkgs && it.packageName !in config.hiddenPackages }.iterator()
    } else {
        emptyList<AppEntry>().iterator()
    }
    val visibleSlots = dockSlots.take(config.dockSlots.coerceIn(4, 7))

    val renderSlot: @Composable (PhoneDockItem) -> Unit = { slot ->
        when (slot) {
            is PhoneDockItem.App -> {
                val entry = appsByPkg[slot.packageName]
                if (entry != null) {
                    PhoneAdaptiveIconTile(
                        entry = entry,
                        config = config,
                        showLabel = false,
                        badgeCount = badges[entry.packageName]?.count ?: 0,
                        onClick = { rect -> onLaunchApp(entry, rect) },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                    )
                } else {
                    Box(Modifier.size(56.dp))
                }
            }
            is PhoneDockItem.Folder -> {
                val entries = slot.packages.mapNotNull { appsByPkg[it] }
                val count = slot.packages.sumOf { badges[it]?.count ?: 0 }
                PhoneFolderPreviewTile(
                    title = slot.title,
                    entries = entries,
                    config = config,
                    showLabel = false,
                    badgeCount = count,
                    onClick = { rect -> onOpenFolder(slot, rect) },
                    onSwipeUp = if (slot.swipeFirstApp && entries.isNotEmpty()) {
                        { rect -> onLaunchApp(entries.first(), rect) }
                    } else null,
                )
            }
            is PhoneDockItem.Shortcut -> {
                val entry = appsByPkg[slot.packageName]
                if (entry != null) {
                    PhoneAdaptiveIconTile(
                        entry = entry.copy(name = slot.label),
                        config = config,
                        showLabel = false,
                        onClick = { rect -> onLaunchShortcut(slot, rect) },
                    )
                } else {
                    Box(Modifier.size(56.dp))
                }
            }
            PhoneDockItem.Empty -> {
                if (fallbackQueue.hasNext()) {
                    val pred = fallbackQueue.next()
                    PhoneAdaptiveIconTile(
                        entry = pred,
                        config = config,
                        showLabel = false,
                        isAiSuggestion = true,
                        badgeCount = badges[pred.packageName]?.count ?: 0,
                        onClick = { rect -> onLaunchApp(pred, rect) },
                        onLongClick = { rect -> onLongPressApp(pred, rect) },
                    )
                } else {
                    Box(Modifier.size(56.dp))
                }
            }
        }
    }

    if (verticalRail) {
        Column(
            modifier = modifier
                .width(68.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xA6101827))
                .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(28.dp))
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color(0x33FFFFFF))
                    .clickable(onClick = onOpenInstantSearch),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(20.dp))
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                visibleSlots.take(5).forEach { slot -> renderSlot(slot) }
            }
            if (config.qsbShowAi) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .combinedClickable(onClick = onOpenAi, onLongClick = onLongPressAi),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = aiLabel, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                }
            }
        }
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            visibleSlots.forEach { slot -> renderSlot(slot) }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Color(0xC4131D30))
                .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(999.dp))
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f).height(44.dp).clickable(onClick = onOpenInstantSearch),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(21.dp))
                Text(stringResource(R.string.phone_qsb_search_placeholder), color = Color(0xCCFFFFFF), fontSize = 14.5.sp, fontWeight = FontWeight.Normal, maxLines = 1)
            }
            if (config.qsbShowLensQr) {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onOpenQrOrLens),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = "QR / Lens", tint = Color(0xFFE2E8F0), modifier = Modifier.size(20.dp))
                }
            }
            if (config.qsbShowVoice) {
                Box(
                    modifier = Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onOpenVoice),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Mic, contentDescription = "Voice", tint = Color(0xFFE2E8F0), modifier = Modifier.size(20.dp))
                }
            }
            if (config.qsbShowAi) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .combinedClickable(onClick = onOpenAi, onLongClick = onLongPressAi),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = aiLabel, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
