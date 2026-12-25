// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.PhoneNotificationBadge

/**
 * Elastic customizable Folder modal with inline title rename, style & grid pill switcher,
 * searchable `+` multi-app picker, member extract pill, and Swipe-Up-to-launch-first toggle.
 */
@Composable
fun PhoneFolderSheet(
    title: String,
    packages: List<String>,
    swipeFirstApp: Boolean,
    allApps: List<AppEntry>,
    appsByPkg: Map<String, AppEntry>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    @Suppress("UNUSED_PARAMETER") folderColumns: Int = 3,
    onRename: (String) -> Unit,
    onToggleSwipeFirst: (Boolean) -> Unit,
    onToggleMember: (String) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onExtractApp: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val prefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val cols = config.folderColumns.coerceIn(3, 4)
    val shape = remember { RoundedCornerShape(34.dp) }

    var editedTitle by remember(title) { mutableStateOf(title) }
    var addingApps by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }
    val memberEntries = remember(packages, appsByPkg) { packages.mapNotNull { appsByPkg[it] } }

    val primary = MaterialTheme.colorScheme.primary
    val isMonet = config.folderStyle == PhoneFolderStyle.MONET_TINTED
    val contentColor = if (isMonet) MaterialTheme.colorScheme.onSurface else Color.White
    val subtleSurface = if (isMonet) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f) else Color(0x26FFFFFF)

    val containerBgModifier = when (config.folderStyle) {
        PhoneFolderStyle.FROSTED_GLASS -> Modifier
            .background(Brush.verticalGradient(listOf(Color(0xE8162030), Color(0xEC0E1522))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x4DFFFFFF), Color(0x14FFFFFF))), shape)
        PhoneFolderStyle.MONET_TINTED -> Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f))
            .border(1.dp, primary.copy(alpha = 0.36f), shape)
        PhoneFolderStyle.MINIMAL_CLEAR -> Modifier.background(Color(0xB80A0F1A))
    }

    // Scrim is rendered by SharedContainerMorphHost — no duplicate inner dark scrim.
    val closeFolder = {
        if (editedTitle.trim().isNotBlank() && editedTitle != title) onRename(editedTitle.trim())
        onDismiss()
    }
    app.flick.tv.ui.PredictiveBackScrubContainer(enabled = true, onBack = closeFolder) {
    Box(
        modifier = Modifier.fillMaxSize().clickable { closeFolder() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.90f)
                .heightIn(max = 560.dp)
                .clip(shape)
                .then(containerBgModifier)
                .clickable(enabled = false) {}
                .animateContentSize(FaserfMotion.spatialSnappy())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(
                    value = editedTitle,
                    onValueChange = {
                        editedTitle = it
                        if (it.trim().isNotBlank()) onRename(it.trim())
                    },
                    singleLine = true,
                    cursorBrush = SolidColor(primary),
                    textStyle = TextStyle(color = contentColor, fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (addingApps) primary else M3ExpressiveTokens.GlassHairline)
                        .clickable {
                            addingApps = !addingApps
                            if (!addingApps) pickerQuery = ""
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (addingApps) Icons.Rounded.Close else Icons.Rounded.Add,
                        contentDescription = "Manage folder apps",
                        tint = if (addingApps) MaterialTheme.colorScheme.onPrimary else contentColor,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            AnimatedContent(
                targetState = addingApps,
                transitionSpec = { fadeIn(FaserfMotion.fastTween()) togetherWith fadeOut(FaserfMotion.fastTween()) },
                label = "folder_content_mode",
            ) { isAdding ->
                if (isAdding) {
                    val trimmed = pickerQuery.trim()
                    val filtered = remember(allApps, config.hiddenPackages, trimmed) {
                        allApps.asSequence()
                            .filter { it.packageName !in config.hiddenPackages }
                            .filter {
                                trimmed.isEmpty() ||
                                    it.name.contains(trimmed, ignoreCase = true) ||
                                    it.packageName.contains(trimmed, ignoreCase = true)
                            }
                            .sortedBy { it.name.lowercase() }
                            .toList()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        FolderPickerSearchBar(pickerQuery, { pickerQuery = it }, contentColor, subtleSurface)
                        if (filtered.isEmpty()) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.folder_no_matching_apps), color = contentColor.copy(alpha = 0.65f), fontSize = 13.sp)
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed((cols + 1).coerceIn(4, 5)),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(max = 310.dp),
                            ) {
                                items(filtered, key = { "fpick_${it.packageName}" }) { app ->
                                    val included = app.packageName in packages
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (included) primary.copy(alpha = 0.24f) else Color.Transparent)
                                            .padding(vertical = 4.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PhoneAdaptiveIconTile(
                                            entry = app,
                                            config = config,
                                            showLabel = true,
                                            labelColor = contentColor,
                                            onClick = { onToggleMember(app.packageName) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(cols),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(max = 310.dp),
                        ) {
                            items(memberEntries, key = { "fm_${it.packageName}" }) { app ->
                                Box(contentAlignment = Alignment.Center) {
                                    PhoneAdaptiveIconTile(
                                        entry = app,
                                        config = config,
                                        showLabel = true,
                                        labelColor = contentColor,
                                        badgeCount = badges[app.packageName]?.count ?: 0,
                                        onClick = { rect ->
                                            onLaunchApp(app, rect)
                                            if (config.folderAutoClose) onDismiss()
                                        },
                                        onLongClick = { onExtractApp(app.packageName) },
                                    )
                                }
                            }
                        }
                        if (memberEntries.isNotEmpty()) {
                            Text(
                                text = "${memberEntries.size} apps · Hold an icon to extract",
                                color = contentColor.copy(alpha = 0.62f),
                                fontSize = 11.sp,
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(subtleSurface)
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        FolderStyleChipRow(
                            selectedStyle = config.folderStyle,
                            columns = cols,
                            contentColor = contentColor,
                            subtleSurface = subtleSurface,
                            onSelectStyle = { style -> prefsStore.update { it.copy(folderStyle = style) } },
                            onToggleColumns = { prefsStore.update { it.copy(folderColumns = if (cols == 3) 4 else 3) } },
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(subtleSurface)
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.SwipeUp, null, tint = primary, modifier = Modifier.size(18.dp))
                            Text(
                                text = stringResource(R.string.phone_folder_swipe_first),
                                color = contentColor.copy(alpha = 0.9f),
                                fontSize = 12.5.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(checked = swipeFirstApp, onCheckedChange = onToggleSwipeFirst)
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun FolderPickerSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    contentColor: Color,
    backgroundColor: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(999.dp))
            .background(backgroundColor)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.Search, null, tint = contentColor.copy(alpha = 0.7f), modifier = Modifier.size(17.dp))
        Box(Modifier.weight(1f)) {
            if (query.isEmpty()) Text(stringResource(R.string.folder_search_apps_hint), color = contentColor.copy(alpha = 0.55f), fontSize = 13.5.sp)
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                textStyle = TextStyle(color = contentColor, fontSize = 13.5.sp),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Clear search",
                tint = contentColor.copy(alpha = 0.7f),
                modifier = Modifier.size(17.dp).clickable { onQueryChange("") },
            )
        }
    }
}

@Composable
private fun FolderStyleChipRow(
    selectedStyle: PhoneFolderStyle,
    columns: Int,
    contentColor: Color,
    subtleSurface: Color,
    onSelectStyle: (PhoneFolderStyle) -> Unit,
    onToggleColumns: () -> Unit,
) {
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val styleChips = listOf(
        PhoneFolderStyle.FROSTED_GLASS to "Glass",
        PhoneFolderStyle.MONET_TINTED to "Monet",
        PhoneFolderStyle.MINIMAL_CLEAR to "Clear",
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FolderChip(if (columns == 3) "3×3" else "4×4", onPrimary, primary.copy(alpha = 0.86f), FontWeight.SemiBold, onToggleColumns)
        styleChips.forEach { (style, label) ->
            val selected = style == selectedStyle
            FolderChip(
                text = label,
                color = if (selected) onPrimary else contentColor.copy(alpha = 0.84f),
                bg = if (selected) primary else subtleSurface,
                weight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                onClick = { onSelectStyle(style) },
            )
        }
    }
}

@Composable
private fun FolderChip(text: String, color: Color, bg: Color, weight: FontWeight, onClick: () -> Unit) {
    Text(
        text = text,
        color = color,
        fontSize = 11.5.sp,
        fontWeight = weight,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    )
}
