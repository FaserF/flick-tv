// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R

/**
 * Interactive page indicator row for the Phone launcher:
 * - Index 0 = `-1` Discover icon
 * - Index `defaultHomePage + 1` = Home glyph
 * - Other workspace pages = tappable dots
 */
@Composable
fun PhonePageIndicatorRow(
    pageCount: Int,
    defaultHomePage: Int,
    currentPagerPage: Int,
    onSelectPagerPage: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val total = (pageCount + 1).coerceAtLeast(2)
    val clampedHome = defaultHomePage.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(total) { pagerIdx ->
            val selected = currentPagerPage == pagerIdx
            val tint by animateColorAsState(
                targetValue = if (selected) Color.White else Color(0x77FFFFFF),
                label = "page_ind_tint",
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onSelectPagerPage(pagerIdx) }
                    .padding(horizontal = 5.dp, vertical = 4.dp),
            ) {
                when (pagerIdx) {
                    0 -> Icon(
                        imageVector = Icons.Rounded.Explore,
                        contentDescription = "Discover",
                        tint = tint,
                        modifier = Modifier.size(if (selected) 13.dp else 11.dp),
                    )
                    clampedHome + 1 -> Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = stringResource(R.string.phone_pages_home_badge),
                        tint = tint,
                        modifier = Modifier.size(if (selected) 14.dp else 11.dp),
                    )
                    else -> Box(
                        modifier = Modifier
                            .size(if (selected) 8.dp else 5.dp)
                            .clip(CircleShape)
                            .background(tint),
                    )
                }
            }
        }
    }
}

/**
 * Edit-Mode Page Manager strip allowing users to inspect all Home pages,
 * jump between them, add a page, reorder left/right, mark the default Home page,
 * and delete pages (with item-move confirmation when non-empty).
 */
@Composable
fun PhonePageManagerStrip(
    workspace: PhoneWorkspaceState,
    currentWorkspacePage: Int,
    onSelectPage: (Int) -> Unit,
    onAddPage: () -> Unit,
    onMovePage: (from: Int, to: Int) -> Unit,
    onSetDefaultHome: (Int) -> Unit,
    onDeletePage: (pageIndex: Int, moveItemsToAdjacent: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val counts = remember(workspace.items, workspace.pageCount) {
        IntArray(workspace.pageCount).also { arr ->
            workspace.items.forEach { if (it.page in arr.indices) arr[it.page]++ }
        }
    }
    var pendingDelete by remember { mutableStateOf<Int?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.94f))
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (idx in 0 until workspace.pageCount) {
                val selected = idx == currentWorkspacePage
                val isHome = idx == workspace.defaultHomePage
                val count = counts.getOrElse(idx) { 0 }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .width(74.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) scheme.primaryContainer else scheme.surfaceContainer)
                        .border(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.4f),
                            shape = RoundedCornerShape(14.dp),
                        )
                        .clickable { onSelectPage(idx) }
                        .padding(horizontal = 6.dp, vertical = 7.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (isHome) {
                            Icon(
                                imageVector = Icons.Rounded.Home,
                                contentDescription = stringResource(R.string.phone_pages_home_badge),
                                tint = scheme.primary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                        Text(
                            text = "${idx + 1}",
                            color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = if (count == 0) stringResource(R.string.phone_pages_empty) else stringResource(R.string.phone_pages_items_fmt, count),
                        color = if (selected) scheme.onPrimaryContainer.copy(alpha = 0.85f) else scheme.onSurfaceVariant,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(56.dp)
                    .height(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(scheme.surfaceContainer)
                    .border(1.dp, scheme.primary.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                    .clickable(onClick = onAddPage),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.phone_pages_new_page), tint = scheme.primary, modifier = Modifier.size(20.dp))
            }
        }

        val activeIdx = currentWorkspacePage.coerceIn(0, (workspace.pageCount - 1).coerceAtLeast(0))
        val isActiveHome = activeIdx == workspace.defaultHomePage
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.phone_pages_label_fmt, activeIdx + 1),
                color = scheme.onSurface,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                PageActionIcon(
                    icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    label = stringResource(R.string.phone_pages_move_left),
                    enabled = activeIdx > 0,
                    onClick = { onMovePage(activeIdx, activeIdx - 1) },
                )
                PageActionIcon(
                    icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    label = stringResource(R.string.phone_pages_move_right),
                    enabled = activeIdx < workspace.pageCount - 1,
                    onClick = { onMovePage(activeIdx, activeIdx + 1) },
                )
                PageActionIcon(
                    icon = Icons.Rounded.Home,
                    label = stringResource(R.string.phone_pages_set_home),
                    enabled = !isActiveHome,
                    tint = if (isActiveHome) scheme.primary else scheme.onSurface,
                    onClick = { onSetDefaultHome(activeIdx) },
                )
                PageActionIcon(
                    icon = Icons.Rounded.DeleteOutline,
                    label = stringResource(R.string.phone_pages_delete),
                    enabled = workspace.pageCount > 1,
                    tint = if (workspace.pageCount > 1) scheme.error else scheme.onSurfaceVariant.copy(alpha = 0.4f),
                    onClick = {
                        val c = counts.getOrElse(activeIdx) { 0 }
                        if (c == 0) onDeletePage(activeIdx, false) else pendingDelete = activeIdx
                    },
                )
            }
        }
    }

    pendingDelete?.let { delIdx ->
        val itemCount = counts.getOrElse(delIdx) { 0 }
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.phone_pages_delete_title, delIdx + 1)) },
            text = { Text(stringResource(R.string.phone_pages_delete_body, itemCount)) },
            confirmButton = {
                TextButton(onClick = { pendingDelete = null; onDeletePage(delIdx, true) }) {
                    Text(stringResource(R.string.phone_pages_delete_move))
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { pendingDelete = null }) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    Spacer(Modifier.width(4.dp))
                    TextButton(onClick = { pendingDelete = null; onDeletePage(delIdx, false) }) {
                        Text(stringResource(R.string.phone_pages_delete_drop), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }
}

@Composable
private fun PageActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(19.dp),
        )
    }
}

/**
 * Lightweight dialog triggered from the long-press popup ("Move to page…")
 * to send any pinned Home tile directly to an existing page or a new page.
 */
@Composable
fun PhoneMoveToPageDialog(
    pageCount: Int,
    currentItemPage: Int,
    defaultHomePage: Int,
    onSelectPage: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.phone_pages_move_to_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (p in 0 until pageCount) {
                    val isCurrent = p == currentItemPage
                    val isHome = p == defaultHomePage
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isCurrent) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                            .clickable(enabled = !isCurrent) { onSelectPage(p); onDismiss() }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.phone_pages_label_fmt, p + 1),
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        )
                        if (isHome) {
                            Icon(Icons.Rounded.Home, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectPage(pageCount); onDismiss() }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.phone_pages_new_page), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

/**
 * Combined Edit-Mode cluster bundling the visual [PhonePageManagerStrip] and [PhoneHomeEditBar].
 */
@Composable
fun PhoneHomeEditCluster(
    workspace: PhoneWorkspaceState,
    currentWorkspacePage: Int,
    onSelectPage: (Int) -> Unit,
    onAddPage: () -> Unit,
    onMovePage: (from: Int, to: Int) -> Unit,
    onSetDefaultHome: (Int) -> Unit,
    onDeletePage: (pageIndex: Int, moveItemsToAdjacent: Boolean) -> Unit,
    onWallpapers: () -> Unit,
    onWidgets: () -> Unit,
    onHomeSettings: () -> Unit,
    onDone: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        PhonePageManagerStrip(
            workspace = workspace,
            currentWorkspacePage = currentWorkspacePage,
            onSelectPage = onSelectPage,
            onAddPage = onAddPage,
            onMovePage = onMovePage,
            onSetDefaultHome = onSetDefaultHome,
            onDeletePage = onDeletePage,
        )
        PhoneHomeEditBar(
            onWallpapers = onWallpapers,
            onWidgets = onWidgets,
            onHomeSettings = onHomeSettings,
            onAddPage = onAddPage,
            onDone = onDone,
        )
    }
}
