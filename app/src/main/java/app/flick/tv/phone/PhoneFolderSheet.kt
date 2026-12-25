// SPDX-License-Identifier: MIT
package app.flick.tv.phone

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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwipeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.common.M3ExpressiveTokens

/**
 * Elastic frosted-glass Folder modal with inline title rename, member grid,
 * remove/extract action, `+` multi-app picker, and Swipe-Up-to-launch-first toggle.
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
    folderColumns: Int = 3,
    onRename: (String) -> Unit,
    onToggleSwipeFirst: (Boolean) -> Unit,
    onToggleMember: (String) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onExtractApp: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var editedTitle by remember(title) { mutableStateOf(title) }
    var addingApps by remember { mutableStateOf(false) }
    val memberEntries = remember(packages, appsByPkg) { packages.mapNotNull { appsByPkg[it] } }

    // Scrim is rendered by SharedContainerMorphHost — no duplicate inner dark scrim.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(onClick = {
                if (editedTitle.trim().isNotBlank() && editedTitle != title) onRename(editedTitle.trim())
                onDismiss()
            }),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .heightIn(max = 520.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(Color(0xF0101827))
                .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(32.dp))
                .clickable(enabled = false) {}
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(
                    value = editedTitle,
                    onValueChange = {
                        editedTitle = it
                        if (it.trim().isNotBlank()) onRename(it.trim())
                    },
                    singleLine = true,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    textStyle = TextStyle(color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(if (addingApps) MaterialTheme.colorScheme.primary else M3ExpressiveTokens.GlassHairline)
                        .clickable { addingApps = !addingApps },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (addingApps) Icons.Rounded.Close else Icons.Rounded.Add,
                        contentDescription = "Manage folder apps",
                        tint = if (addingApps) MaterialTheme.colorScheme.onPrimary else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (addingApps) {
                val sorted = remember(allApps, config.hiddenPackages) {
                    allApps.filter { it.packageName !in config.hiddenPackages }.sortedBy { it.name.lowercase() }
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed((folderColumns + 1).coerceIn(4, 6)),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                ) {
                    items(sorted, key = { "fpick_${it.packageName}" }) { app ->
                        val included = app.packageName in packages
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (included) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else Color.Transparent)
                                .padding(vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            PhoneAdaptiveIconTile(
                                entry = app,
                                config = config,
                                showLabel = true,
                                onClick = { onToggleMember(app.packageName) },
                            )
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(folderColumns.coerceIn(3, 5)),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                ) {
                    items(memberEntries, key = { "fm_${it.packageName}" }) { app ->
                        Box(contentAlignment = Alignment.Center) {
                            PhoneAdaptiveIconTile(
                                entry = app,
                                config = config,
                                showLabel = true,
                                badgeCount = badges[app.packageName]?.count ?: 0,
                                onClick = { rect -> onLaunchApp(app, rect); onDismiss() },
                                onLongClick = { onExtractApp(app.packageName) },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0x26FFFFFF))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.SwipeUp, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.phone_folder_swipe_first), color = Color(0xE6FFFFFF), fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                    Switch(checked = swipeFirstApp, onCheckedChange = onToggleSwipeFirst)
                }
            }
        }
    }
}
