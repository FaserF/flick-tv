// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import de.faserf.designsystem.launcher.AppCollectionVaultSheet
import de.faserf.designsystem.launcher.AppVaultKind

/**
 * Shared App Vault sheet hosting either Hidden Apps (optional auth toggle) or
 * Locked Folder (always auth-gated), using [AppCollectionVaultSheet] from repo-template.
 */
@Composable
fun PhoneAppVaultModal(
    kind: AppVaultKind,
    allApps: List<AppEntry>,
    config: PhoneLauncherConfig,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onUpdatePackages: (Set<String>) -> Unit,
    onToggleHiddenAuth: ((Boolean) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val activePkgs = if (kind == AppVaultKind.HIDDEN) config.hiddenPackages else config.lockedPackages
    val vaultEntries = remember(allApps, activePkgs) {
        allApps.filter { it.packageName in activePkgs }.sortedBy { it.name.lowercase() }
    }
    var managing by remember { mutableStateOf(false) }

    val title = stringResource(
        if (kind == AppVaultKind.HIDDEN) R.string.vault_hidden_title else R.string.vault_locked_title,
    )
    val subtitle = if (managing) {
        stringResource(R.string.vault_manage_hint)
    } else if (kind == AppVaultKind.HIDDEN) {
        stringResource(R.string.vault_hidden_subtitle)
    } else {
        stringResource(R.string.vault_locked_subtitle)
    }
    val emptyText = stringResource(
        if (kind == AppVaultKind.HIDDEN) R.string.vault_hidden_empty else R.string.vault_locked_empty,
    )

    AppCollectionVaultSheet(
        kind = kind,
        title = title,
        subtitle = subtitle,
        emptyText = emptyText,
        isEmpty = !managing && vaultEntries.isEmpty(),
        authToggleLabel = stringResource(R.string.vault_require_auth),
        authRequired = if (kind == AppVaultKind.HIDDEN) config.hiddenAppsAuthRequired else true,
        manageLabel = stringResource(if (managing) R.string.vault_done_managing else R.string.vault_manage_apps),
        restoreAllLabel = stringResource(R.string.vault_restore_all),
        onToggleAuthRequired = if (kind == AppVaultKind.HIDDEN) onToggleHiddenAuth else null,
        onManageApps = { managing = !managing },
        onRestoreAll = {
            onUpdatePackages(emptySet())
            managing = false
        },
        onDismiss = onDismiss,
    ) {
        val displayList = if (managing) allApps.sortedBy { it.name.lowercase() } else vaultEntries
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
        ) {
            items(displayList, key = { "vault_${kind.name}_${it.userSerial}_${it.packageName}" }) { app ->
                val selected = app.packageName in activePkgs
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (managing && selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                            else MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.0f),
                        )
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    PhoneAdaptiveIconTile(
                        entry = app,
                        config = config,
                        showLabel = true,
                        labelColor = MaterialTheme.colorScheme.onSurface,
                        onClick = { rect ->
                            if (managing) {
                                val next = if (selected) activePkgs - app.packageName else activePkgs + app.packageName
                                onUpdatePackages(next)
                            } else {
                                onDismiss()
                                onLaunchApp(app, rect)
                            }
                        },
                        onLongClick = {
                            if (!managing) onUpdatePackages(activePkgs - app.packageName)
                        },
                    )
                }
            }
        }
        if (!managing && vaultEntries.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.5f))
                    .clickable { managing = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Visibility, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.vault_restore_tip),
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
