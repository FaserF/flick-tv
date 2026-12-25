// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwipeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.PhoneNotificationBadge

/**
 * Clean, minimal Pixel-style Folder modal.
 * Shows ONLY the editable title, `⋮` overflow menu, and app grid on open —
 * all folder settings (manage apps, grid size, style, swipe action, biometric lock)
 * live neatly inside the `⋮` three-dot menu.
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
    isLocked: Boolean = false,
    onToggleLock: (() -> Unit)? = null,
    onRename: (String) -> Unit,
    onToggleSwipeFirst: (Boolean) -> Unit,
    onToggleMember: (String) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onExtractApp: (String) -> Unit,
    onDismiss: () -> Unit,
    appsByRef: Map<PhoneAppRef, AppEntry> = emptyMap(),
) {
    val context = LocalContext.current
    val prefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val cols = config.folderColumns.coerceIn(3, 4)
    val shape = remember { RoundedCornerShape(32.dp) }

    var editedTitle by remember(title) { mutableStateOf(title) }
    var addingApps by remember { mutableStateOf(false) }
    var pickerQuery by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    val vaultAuth = rememberVaultAuthRequester()
    var unlocked by remember(isLocked) { mutableStateOf(!isLocked) }
    val unlockTitle = stringResource(R.string.folder_locked_title)
    val unlockDesc = stringResource(R.string.folder_locked_desc)
    androidx.compose.runtime.LaunchedEffect(isLocked) {
        if (isLocked && !unlocked) {
            vaultAuth.verify(unlockTitle, unlockDesc) { ok -> if (ok) unlocked = true }
        }
    }
    val memberEntries = remember(packages, appsByRef, appsByPkg) {
        packages.mapNotNull { resolveEncodedProfileEntry(it, appsByRef, appsByPkg) }
    }

    val primary = MaterialTheme.colorScheme.primary
    val isMonet = config.folderStyle == PhoneFolderStyle.MONET_TINTED
    val contentColor = if (isMonet) MaterialTheme.colorScheme.onSurface else Color.White
    val subtleSurface = if (isMonet) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f) else Color(0x22FFFFFF)

    val containerBgModifier = when (config.folderStyle) {
        PhoneFolderStyle.FROSTED_GLASS -> Modifier
            .background(Brush.verticalGradient(listOf(Color(0xEA172031), Color(0xEE101724))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x38FFFFFF), Color(0x12FFFFFF))), shape)
        PhoneFolderStyle.MONET_TINTED -> Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f))
            .border(1.dp, primary.copy(alpha = 0.30f), shape)
        PhoneFolderStyle.MINIMAL_CLEAR -> Modifier.background(Color(0xCC0C121E))
    }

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
                    .fillMaxWidth(0.88f)
                    .heightIn(max = 520.dp)
                    .clip(shape)
                    .then(containerBgModifier)
                    .clickable(enabled = false) {}
                    .animateContentSize(FaserfMotion.spatialSnappy())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                    if (addingApps) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(primary)
                                .clickable {
                                    addingApps = false
                                    pickerQuery = ""
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = stringResource(R.string.vault_done_managing),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        Box {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .clickable { menuOpen = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.MoreVert,
                                    contentDescription = stringResource(R.string.folder_menu_options),
                                    tint = contentColor.copy(alpha = 0.88f),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.Add, null) },
                                    text = { Text(stringResource(R.string.folder_menu_manage_apps)) },
                                    onClick = { menuOpen = false; addingApps = true },
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.GridView, null) },
                                    text = {
                                        Text(stringResource(if (cols == 3) R.string.folder_menu_grid_4x4 else R.string.folder_menu_grid_3x3))
                                    },
                                    onClick = {
                                        menuOpen = false
                                        prefsStore.update { it.copy(folderColumns = if (cols == 3) 4 else 3) }
                                    },
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.Palette, null) },
                                    text = {
                                        val next = nextFolderStyle(config.folderStyle)
                                        Text(stringResource(R.string.folder_menu_style_cycle, next.label))
                                    },
                                    onClick = {
                                        menuOpen = false
                                        prefsStore.update { it.copy(folderStyle = nextFolderStyle(config.folderStyle)) }
                                    },
                                )
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.SwipeUp, null) },
                                    trailingIcon = {
                                        if (swipeFirstApp) Icon(Icons.Rounded.Check, null, tint = primary, modifier = Modifier.size(18.dp))
                                    },
                                    text = { Text(stringResource(R.string.phone_folder_swipe_first)) },
                                    onClick = {
                                        menuOpen = false
                                        onToggleSwipeFirst(!swipeFirstApp)
                                    },
                                )
                                if (onToggleLock != null) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = if (isLocked) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                                                contentDescription = null,
                                            )
                                        },
                                        text = {
                                            Text(stringResource(if (isLocked) R.string.folder_menu_unlock else R.string.folder_menu_lock))
                                        },
                                        onClick = {
                                            menuOpen = false
                                            onToggleLock()
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedContent(
                    targetState = if (!unlocked) 2 else if (addingApps) 1 else 0,
                    transitionSpec = { fadeIn(FaserfMotion.fastTween()) togetherWith fadeOut(FaserfMotion.fastTween()) },
                    label = "folder_content_mode",
                ) { mode ->
                    if (mode == 2) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.Lock, contentDescription = null, tint = primary, modifier = Modifier.size(34.dp))
                            Text(
                                text = stringResource(R.string.folder_locked_title),
                                color = contentColor,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = stringResource(R.string.folder_locked_tap_unlock),
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(primary)
                                    .clickable { vaultAuth.verify(unlockTitle, unlockDesc) { ok -> if (ok) unlocked = true } }
                                    .padding(horizontal = 18.dp, vertical = 9.dp),
                            )
                        }
                    } else if (mode == 1) {
                        val trimmed = pickerQuery.trim()
                        val filtered = remember(allApps, config.hiddenPackages, config.lockedPackages, trimmed) {
                            allApps.asSequence()
                                .filter { it.packageName !in config.hiddenPackages && it.packageName !in config.lockedPackages }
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
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 330.dp),
                                ) {
                                    items(filtered, key = { "fpick_${it.userSerial}_${it.packageName}" }) { app ->
                                        val refKey = PhoneAppRef.fromEntry(app).encode()
                                        val included = refKey in packages || (app.userSerial == 0L && app.packageName in packages)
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
                                                onClick = { onToggleMember(refKey) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(cols),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        ) {
                            items(memberEntries, key = { "fm_${it.userSerial}_${it.packageName}" }) { app ->
                                val refKey = PhoneAppRef.fromEntry(app).encode()
                                Box(contentAlignment = Alignment.Center) {
                                    PhoneAdaptiveIconTile(
                                        entry = app,
                                        config = config,
                                        showLabel = true,
                                        labelColor = contentColor,
                                        badgeCount = if (app.isWorkProfile) 0 else badges[app.packageName]?.count ?: 0,
                                        onClick = { rect ->
                                            onLaunchApp(app, rect)
                                            if (config.folderAutoClose) onDismiss()
                                        },
                                        onLongClick = { onExtractApp(refKey) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun nextFolderStyle(current: PhoneFolderStyle): PhoneFolderStyle = when (current) {
    PhoneFolderStyle.FROSTED_GLASS -> PhoneFolderStyle.MONET_TINTED
    PhoneFolderStyle.MONET_TINTED -> PhoneFolderStyle.MINIMAL_CLEAR
    PhoneFolderStyle.MINIMAL_CLEAR -> PhoneFolderStyle.FROSTED_GLASS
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
