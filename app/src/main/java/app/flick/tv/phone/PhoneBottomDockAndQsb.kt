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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.launcher.ExpressiveGlassDock
import de.faserf.designsystem.launcher.ExpressiveSearchPill
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.pixelai.GeminiAppBridge
import de.faserf.pixelai.GeminiLaunchAction
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Single clean dock cluster supporting portrait bottom Hotseat + Expressive QSB pill
 * and landscape vertical side-dock rail (`verticalRail = true`).
 * - Real Google Lens action on lens icon (falls back only if caller overrides)
 * - Stays visible and editable during Home Edit Mode (`editMode = true`)
 * - Exposes root bounds for drag-and-drop into dock slots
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
    editMode: Boolean = false,
    reducedMotion: Boolean = false,
    onDockBoundsChanged: ((Rect) -> Unit)? = null,
) {
    val context = LocalContext.current
    val launchRealLens: () -> Unit = {
        val lensOk = GeminiAppBridge.launch(context, GeminiLaunchAction.CAMERA_LENS)
        if (!lensOk) onOpenQrOrLens()
    }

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
    val baseDockDp = when {
        verticalRail -> 48f
        visibleSlots.size >= 6 -> 52f
        else -> 59f
    }
    val dockIconSize = (baseDockDp * config.iconScale).dp

    val renderSlot: @Composable (PhoneDockItem) -> Unit = { slot ->
        when (slot) {
            is PhoneDockItem.App -> {
                val entry = appsByPkg[slot.packageName]
                if (entry != null) {
                    PhoneAdaptiveIconTile(
                        entry = entry,
                        config = config,
                        showLabel = false,
                        iconSize = dockIconSize,
                        badgeCount = badges[entry.packageName]?.count ?: 0,
                        onClick = { rect -> if (editMode) onLongPressApp(entry, rect) else onLaunchApp(entry, rect) },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                    )
                } else {
                    Box(Modifier.size(dockIconSize))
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
                    iconSize = dockIconSize,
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
                        iconSize = dockIconSize,
                        onClick = { rect -> onLaunchShortcut(slot, rect) },
                    )
                } else {
                    Box(Modifier.size(dockIconSize))
                }
            }
            PhoneDockItem.Empty -> {
                if (fallbackQueue.hasNext()) {
                    val pred = fallbackQueue.next()
                    PhoneAdaptiveIconTile(
                        entry = pred,
                        config = config,
                        showLabel = false,
                        iconSize = dockIconSize,
                        isAiSuggestion = true,
                        badgeCount = badges[pred.packageName]?.count ?: 0,
                        onClick = { rect -> onLaunchApp(pred, rect) },
                        onLongClick = { rect -> onLongPressApp(pred, rect) },
                    )
                } else {
                    Box(Modifier.size(dockIconSize))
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
                .border(
                    width = if (editMode) 1.5.dp else 1.dp,
                    color = if (editMode) MaterialTheme.colorScheme.primary else Color(0x2EFFFFFF),
                    shape = RoundedCornerShape(28.dp),
                )
                .onPlaced { coords -> if (coords.isAttached) onDockBoundsChanged?.invoke(coords.boundsInRoot()) }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.90f)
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
                        .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.90f)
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
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val dockModifier = Modifier
            .fillMaxWidth()
            .onPlaced { coords -> if (coords.isAttached) onDockBoundsChanged?.invoke(coords.boundsInRoot()) }
            .let { m ->
                if (editMode) m.border(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.8f), RoundedCornerShape(999.dp))
                else m
            }
        when (config.dockStyle) {
            PhoneDockStyle.PIXEL_TRANSPARENT -> Row(
                modifier = dockModifier.padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                visibleSlots.forEach { slot -> renderSlot(slot) }
            }
            PhoneDockStyle.FLOATING_GLASS -> Row(
                modifier = dockModifier
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.62f))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                visibleSlots.forEach { slot -> renderSlot(slot) }
            }
            PhoneDockStyle.PILL_OUTLINE -> ExpressiveGlassDock(
                horizontalPadding = 6.dp,
                verticalPadding = 6.dp,
                modifier = dockModifier,
            ) {
                visibleSlots.forEach { slot -> renderSlot(slot) }
            }
        }

        ExpressiveSearchPill(
            text = "",
            placeholder = stringResource(R.string.phone_qsb_search_placeholder),
            onClick = onOpenInstantSearch,
            modifier = Modifier.pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.98f),
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = Color.White, modifier = Modifier.size(20.dp))
            },
            trailingActions = {
                if (config.qsbShowLensQr) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.88f)
                            .clip(CircleShape)
                            .clickable(onClick = launchRealLens),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.CenterFocusWeak, contentDescription = "Google Lens", tint = FaserfDarkColors.Text, modifier = Modifier.size(20.dp))
                    }
                }
                if (config.qsbShowVoice) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.88f)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenVoice),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Mic, contentDescription = "Voice", tint = FaserfDarkColors.Text, modifier = Modifier.size(20.dp))
                    }
                }
                if (config.qsbShowAi) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.88f)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .combinedClickable(onClick = onOpenAi, onLongClick = onLongPressAi),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = aiLabel, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
                    }
                }
            },
        )
    }
}
