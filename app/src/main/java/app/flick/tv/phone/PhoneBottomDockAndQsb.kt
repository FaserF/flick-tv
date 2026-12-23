// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.PhoneNotificationBadge

/**
 * Single clean bottom cluster mirroring Pixel 17 Pro+:
 * - 5-slot Hybrid Hotseat (pinned apps/folders/shortcuts + optional AI predictions on empty slots)
 * - 1 Unified frosted QSB Search Pill (tap opens Instant Universal Search w/ keyboard)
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

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (slot in dockSlots.take(DOCK_SLOT_COUNT)) {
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
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clickable(onClick = onOpenInstantSearch),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "Search",
                    tint = Color.White,
                    modifier = Modifier.size(21.dp),
                )
                Text(
                    text = "Search apps, home & web",
                    color = Color(0xCCFFFFFF),
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 1,
                )
            }
            if (config.qsbShowLensQr) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenQrOrLens),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = "QR / Lens",
                        tint = Color(0xFFE2E8F0),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (config.qsbShowVoice) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onOpenVoice),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = "Voice",
                        tint = Color(0xFFE2E8F0),
                        modifier = Modifier.size(20.dp),
                    )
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
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = aiLabel,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}
