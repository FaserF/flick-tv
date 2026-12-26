// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.launcher.ExpressiveGlassDock
import de.faserf.designsystem.launcher.ExpressiveSearchPill
import de.faserf.designsystem.motion.faserfSpatialShadow
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.hamqtt.PhoneNotificationBadge

/**
 * Single clean dock cluster supporting portrait bottom Hotseat + Expressive QSB pill
 * and landscape vertical side-dock rail (`verticalRail = true`).
 * - Real Google Lens, Android Speech Recognition voice input, and configurable AI shortcut
 * - Hides the bottom QSB pill during Home Edit Mode (`editMode = true`) so the compact dark-glass edit cluster stays uncluttered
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
    onVoiceQueryResult: ((String) -> Unit)? = null,
    onOpenHermes: ((String) -> Unit)? = null,
    appsByRef: Map<PhoneAppRef, AppEntry> = emptyMap(),
) {
    val context = LocalContext.current
    val view = LocalView.current
    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = PhoneSystemActions.extractTopVoiceResult(result.data)
            if (!spoken.isNullOrBlank()) {
                if (onVoiceQueryResult != null) {
                    onVoiceQueryResult(spoken)
                } else {
                    PhoneSystemActions.openGoogleAiSearch(context, spoken)
                }
            }
        }
    }
    val launchRealLens: () -> Unit = {
        PhoneHaptics.tick(view)
        PhoneSystemActions.openGoogleLens(context, onFallbackQr = onOpenQrOrLens)
    }
    val launchRealVoice: () -> Unit = {
        PhoneHaptics.tick(view)
        val intent = PhoneSystemActions.buildVoiceSearchIntent()
        val launched = runCatching {
            if (intent.resolveActivity(context.packageManager) != null) {
                voiceLauncher.launch(intent)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (!launched) onOpenVoice()
    }
    val launchConfiguredAi: () -> Unit = {
        PhoneHaptics.tick(view)
        PhoneSystemActions.openAiShortcut(
            context = context,
            target = config.qsbAiTarget,
            query = "",
            onOpenHermes = { q -> onOpenHermes?.invoke(q) ?: onOpenAi() },
        )
    }
    val launchLongPressAi: () -> Unit = {
        PhoneHaptics.longPress(view)
        onLongPressAi()
    }
    val resolvedAiContentDesc = when (config.qsbAiTarget) {
        PhoneQsbAiTarget.HERMES_AI -> aiLabel.ifBlank { config.qsbAiTarget.label }
        else -> config.qsbAiTarget.label
    }

    val targetSlots = config.dockSlots.coerceIn(4, 7)
    val visibleSlots = if (dockSlots.size >= targetSlots) dockSlots.take(targetSlots)
    else dockSlots + List(targetSlots - dockSlots.size) { PhoneDockItem.Empty }
    val targetSuggestions = when {
        !config.hybridHotseatEnabled || config.dockSuggestedCount == 0 -> 0
        config.dockSuggestedCount < 0 -> visibleSlots.size
        else -> config.dockSuggestedCount.coerceAtMost(visibleSlots.size)
    }
    val emptyCount = visibleSlots.count { it == PhoneDockItem.Empty }
    val reserveRightCount = (targetSuggestions - emptyCount).coerceIn(0, visibleSlots.size)
    val effectiveSlots = visibleSlots.mapIndexed { idx, slot ->
        if (idx >= visibleSlots.size - reserveRightCount) PhoneDockItem.Empty else slot
    }
    val pinnedPkgs = effectiveSlots.flatMap { slot ->
        when (slot) {
            is PhoneDockItem.App -> listOf(slot.packageName)
            is PhoneDockItem.Folder -> slot.packages
            else -> emptyList()
        }
    }.toSet()
    val suggestionCap = targetSuggestions.coerceAtLeast(0)
    val fallbackQueue = if (suggestionCap > 0) {
        predictedApps
            .filter { it.packageName !in pinnedPkgs && it.packageName !in config.excludedPackages }
            .take(suggestionCap)
            .iterator()
    } else {
        emptyList<AppEntry>().iterator()
    }
    val baseDockDp = when {
        verticalRail -> 48f
        targetSlots >= 7 -> 48f
        targetSlots >= 6 -> 52f
        else -> 60f
    }
    val dockIconSize = (baseDockDp * config.iconScale).dp

    val renderSlot: @Composable (PhoneDockItem) -> Unit = { slot ->
        when (slot) {
            is PhoneDockItem.App -> {
                val entry = resolveProfileEntry(slot.packageName, slot.userSerial, appsByRef, appsByPkg)
                if (entry != null) {
                    PhoneAdaptiveIconTile(
                        entry = entry,
                        config = config,
                        showLabel = false,
                        iconSize = dockIconSize,
                        badgeCount = if (entry.isWorkProfile) 0 else badges[entry.packageName]?.count ?: 0,
                        onClick = { rect -> if (editMode) onLongPressApp(entry, rect) else onLaunchApp(entry, rect) },
                        onLongClick = { rect -> onLongPressApp(entry, rect) },
                    )
                } else {
                    Box(Modifier.size(dockIconSize))
                }
            }
            is PhoneDockItem.Folder -> {
                val entries = slot.packages.mapNotNull { resolveEncodedProfileEntry(it, appsByRef, appsByPkg) }
                val count = entries.sumOf { if (it.isWorkProfile) 0 else badges[it.packageName]?.count ?: 0 }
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
                val entry = resolveProfileEntry(slot.packageName, slot.userSerial, appsByRef, appsByPkg)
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
                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.84f))
                .border(
                    width = if (editMode) 1.5.dp else 1.dp,
                    color = if (editMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f),
                    shape = RoundedCornerShape(28.dp),
                )
                .onPlaced { coords -> if (coords.isAttached) onDockBoundsChanged?.invoke(coords.boundsInRoot()) }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            if (!editMode) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.90f)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f))
                        .clickable {
                            PhoneHaptics.tick(view)
                            onOpenInstantSearch()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                }
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                effectiveSlots.take(targetSlots).forEach { slot -> renderSlot(slot) }
            }
            if (!editMode && config.qsbShowAi) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.90f)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .combinedClickable(onClick = launchConfiguredAi, onLongClick = launchLongPressAi),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = resolvedAiContentDesc, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(18.dp))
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
                effectiveSlots.forEach { slot -> renderSlot(slot) }
            }
            PhoneDockStyle.FLOATING_GLASS -> Row(
                modifier = dockModifier
                    .faserfSpatialShadow(shape = RoundedCornerShape(28.dp), elevated = true)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.62f))
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                effectiveSlots.forEach { slot -> renderSlot(slot) }
            }
            PhoneDockStyle.PILL_OUTLINE -> ExpressiveGlassDock(
                horizontalPadding = 6.dp,
                verticalPadding = 6.dp,
                modifier = dockModifier,
            ) {
                effectiveSlots.forEach { slot -> renderSlot(slot) }
            }
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = !editMode,
            enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.expandVertically(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()),
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150)) + androidx.compose.animation.shrinkVertically(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()),
        ) {
        ExpressiveSearchPill(
            text = "",
            placeholder = stringResource(R.string.phone_qsb_search_placeholder),
            onClick = {
                PhoneHaptics.tick(view)
                onOpenInstantSearch()
            },
            modifier = Modifier
                .faserfSpatialShadow(shape = RoundedCornerShape(999.dp), elevated = false)
                .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.98f),
            leadingIcon = {
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            },
            trailingActions = {
                if (config.qsbShowLensQr) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.88f)
                            .clip(CircleShape)
                            .clickable(onClick = launchRealLens),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CenterFocusWeak,
                            contentDescription = stringResource(R.string.phone_google_open_lens),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (config.qsbShowVoice) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.88f)
                            .clip(CircleShape)
                            .clickable(onClick = launchRealVoice),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = stringResource(R.string.phone_google_voice_search),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (config.qsbShowAi) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .pressScaleBounce(reducedMotion = reducedMotion, targetScale = 0.88f)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.88f))
                            .combinedClickable(onClick = launchConfiguredAi, onLongClick = launchLongPressAi),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = resolvedAiContentDesc,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            },
        )
        }
    }
}
