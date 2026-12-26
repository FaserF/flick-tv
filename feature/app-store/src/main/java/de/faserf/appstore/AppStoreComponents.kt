// SPDX-License-Identifier: MIT
package de.faserf.appstore

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.appstore.feature.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.glass.GlassSurface

@Composable
internal fun FeaturedTabContent(
    apps: List<StoreAppListing>,
    bottomInset: Dp,
    accent: Color,
    onSelect: (StoreAppListing) -> Unit,
) {
    val spotlight = apps.filter { it.featured }.ifEmpty { apps }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
    ) {
        item {
            Text(stringResource(R.string.app_store_spotlight), color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(spotlight, key = { it.id }) { app ->
                    GlassSurface(
                        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusLg),
                        borderColor = accent.copy(alpha = 0.28f),
                        modifier = Modifier.widthIn(min = 216.dp, max = 252.dp).clickable { onSelect(app) },
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                AppIconBadge(app)
                                Column(Modifier.weight(1f)) {
                                    Text(app.title, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(app.backend.displayName, color = accent, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Text(app.summary, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (app.isInstalled) stringResource(R.string.app_store_installed) else app.category.label,
                                color = M3ExpressiveTokens.AccentPositive,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
        item { Text(stringResource(R.string.app_store_all_available), color = M3ExpressiveTokens.OnSurfaceMuted, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold) }
        items(apps, key = { "row_${it.id}" }) { app -> AppListRow(app, accent = accent, onSelect = onSelect) }
    }
}

@Composable
internal fun AppListColumn(
    apps: List<StoreAppListing>,
    bottomInset: Dp,
    accent: Color,
    onSelect: (StoreAppListing) -> Unit,
) {
    if (apps.isEmpty()) {
        Box(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.Center) {
            FaserfEmptyStateCard(title = stringResource(R.string.app_store_no_apps_found), icon = Icons.Default.Storefront, accentColor = accent, compact = true)
        }
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
    ) {
        items(apps, key = { it.id }) { app -> AppListRow(app, accent = accent, onSelect = onSelect) }
    }
}

@Composable
internal fun AppListRow(app: StoreAppListing, accent: Color, onSelect: (StoreAppListing) -> Unit) {
    GlassSurface(
        shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd),
        borderColor = M3ExpressiveTokens.GlassHairline,
        modifier = Modifier.fillMaxWidth().clickable { onSelect(app) },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f)) {
                AppIconBadge(app)
                Column(Modifier.weight(1f)) {
                    Text(app.title, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${app.developer} · ${app.backend.displayName}", color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(
                    when {
                        app.hasUpdate -> R.string.app_store_update
                        app.isInstalled -> R.string.app_store_installed
                        else -> R.string.app_store_get
                    },
                ),
                color = if (app.hasUpdate) M3ExpressiveTokens.AccentWarning else accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun UpdatesTabContent(
    updates: List<StoreUpdateNotice>,
    bottomInset: Dp,
    onUpdate: (StoreUpdateNotice) -> Unit,
) {
    if (updates.isEmpty()) {
        Box(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), contentAlignment = Alignment.Center) {
            FaserfEmptyStateCard(title = stringResource(R.string.app_store_up_to_date), icon = Icons.Default.SystemUpdate, accentColor = M3ExpressiveTokens.AccentPositive, compact = true)
        }
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
    ) {
        items(updates, key = { "${it.backend.wireName}_${it.appId}" }) { u ->
            GlassSurface(shape = RoundedCornerShape(M3ExpressiveTokens.RadiusMd), borderColor = M3ExpressiveTokens.AccentWarning.copy(alpha = 0.35f)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null, tint = M3ExpressiveTokens.AccentWarning)
                        Column(Modifier.weight(1f)) {
                            Text(u.title, color = M3ExpressiveTokens.OnSurface, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${u.currentVersion.ifBlank { stringResource(R.string.app_store_installed) }} → ${u.availableVersion} · ${u.detail}", color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = { onUpdate(u) }) { Text(stringResource(R.string.app_store_update), maxLines = 1, softWrap = false) }
                }
            }
        }
    }
}

@Composable
internal fun AppIconBadge(app: StoreAppListing) {
    val badgeShape = RoundedCornerShape(12.dp)
    if (!app.iconUrl.isNullOrBlank()) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(badgeShape)
                .background(M3ExpressiveTokens.SurfaceContainerHigh)
                .padding(4.dp),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = app.iconUrl,
                contentDescription = app.title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
            )
        }
    } else {
        Box(modifier = Modifier.size(44.dp).clip(badgeShape).background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
            Text(app.title.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

@Composable
internal fun AppDetailDialog(
    app: StoreAppListing,
    showOpenInPlay: Boolean,
    onDismiss: () -> Unit,
    onOpenInPlay: () -> Unit,
    onInstall: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.app_store_package_label, app.id), fontSize = 12.sp, color = M3ExpressiveTokens.OnSurfaceMuted)
                Text(stringResource(R.string.app_store_developer_source, app.developer.ifBlank { stringResource(R.string.app_store_unknown) }, app.backend.displayName), fontSize = 12.sp)
                if (app.versionName.isNotBlank()) Text(stringResource(R.string.app_store_version_label, app.versionName), fontSize = 12.sp)
                val installedVersion = app.installedVersionName
                if (installedVersion != null) Text(stringResource(R.string.app_store_installed_version_label, installedVersion), fontSize = 12.sp, color = M3ExpressiveTokens.AccentPositive)
                Spacer(Modifier.height(4.dp))
                Text(app.description.ifBlank { app.summary }, fontSize = 13.sp)
                if (showOpenInPlay) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = onOpenInPlay, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.app_store_open_in_play))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onInstall) {
                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(
                        when {
                            app.hasUpdate -> R.string.app_store_update
                            app.isInstalled -> R.string.app_store_open_reinstall
                            else -> R.string.app_store_install
                        },
                    ),
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.app_store_close)) } },
    )
}

@Composable
internal fun GplayTosDialog(alreadyPermitted: Boolean, onDismiss: () -> Unit, onAccept: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.app_store_tos_title)) },
        text = { Text(stringResource(if (alreadyPermitted) R.string.app_store_tos_active else R.string.app_store_tos_body), fontSize = 13.sp) },
        confirmButton = {
            if (!alreadyPermitted) Button(onClick = onAccept) { Text(stringResource(R.string.app_store_tos_accept)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.app_store_close)) } },
    )
}
