// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.hamqtt.digest.AppShadeMode
import de.faserf.hamqtt.digest.DigestClusterSummary
import de.faserf.hamqtt.digest.NotificationDigestCategory
import de.faserf.hamqtt.digest.NotificationDigestConfig

@Composable
internal fun DigestClusterCard(
    cluster: DigestClusterSummary,
    mode: AppShadeMode,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onCycleMode: (AppShadeMode) -> Unit,
    onOpenApp: () -> Unit,
    onClear: () -> Unit,
) {
    val context = LocalContext.current
    val accentColor = when (cluster.category) {
        NotificationDigestCategory.PRIORITY_VIP -> Color(0xFFF97316)
        NotificationDigestCategory.MESSAGING -> Color(0xFF38BDF8)
        NotificationDigestCategory.SOCIAL_NOISE -> Color(0xFFA78BFA)
        NotificationDigestCategory.PROMO_SHOPPING_NEWS -> Color(0xFF94A3B8)
        NotificationDigestCategory.SYSTEM_OTHER -> Color(0xFF64748B)
    }
    Card(
        shape = LauncherShapeTokens.CardLarge,
        colors = CardDefaults.cardColors(containerColor = Color(0xFF131D31)),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpand),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = cluster.headline,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "×${cluster.itemCount}",
                    color = accentColor,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(LauncherShapeTokens.Pill)
                        .background(accentColor.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = Color(0xFF94A3B8),
                )
            }
            Text(
                text = cluster.summaryText,
                color = Color(0xFFCBD5E1),
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) 6 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded && cluster.previewLines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    cluster.previewLines.forEach { line ->
                        Text(
                            text = "• $line",
                            color = Color(0xFF94A3B8),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AssistChip(
                    onClick = {
                        val next = when (mode) {
                            AppShadeMode.PASSIVE_MIRROR -> AppShadeMode.REPLACE_WITH_DIGEST
                            AppShadeMode.REPLACE_WITH_DIGEST -> AppShadeMode.SILENT_HUB_ONLY
                            AppShadeMode.SILENT_HUB_ONLY -> AppShadeMode.PASSIVE_MIRROR
                        }
                        onCycleMode(next)
                    },
                    label = { Text(modeLabel(context, mode), maxLines = 1) },
                )
                IconButton(onClick = onOpenApp) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = stringResource(R.string.ai_notif_open_app), tint = Color(0xFF38BDF8))
                }
                TextButton(onClick = onClear) {
                    Text(stringResource(R.string.notif_blocker_clear_history), color = Color(0xFFFCA5A5))
                }
            }
        }
    }
}

@Composable
internal fun AiDigestSettingsDialog(
    config: NotificationDigestConfig,
    onUpdate: ((NotificationDigestConfig) -> NotificationDigestConfig) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ai_notif_settings)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_master_toggle),
                    checked = config.masterEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(masterEnabled = checked) } },
                )
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_snapchat_title),
                    checked = config.snapchatSmartModeEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(snapchatSmartModeEnabled = checked) } },
                )
                SettingsToggleRow(
                    label = stringResource(R.string.ai_notif_on_device_ai_toggle),
                    checked = config.aiEnabled,
                    onCheckedChange = { checked -> onUpdate { it.copy(aiEnabled = checked) } },
                )
                Text(
                    text = stringResource(R.string.ai_notif_privacy_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("OK") }
        },
    )
}

@Composable
private fun SettingsToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

internal fun modeLabel(context: Context, mode: AppShadeMode): String = when (mode) {
    AppShadeMode.PASSIVE_MIRROR -> context.getString(R.string.ai_notif_mode_mirror)
    AppShadeMode.REPLACE_WITH_DIGEST -> context.getString(R.string.ai_notif_mode_replace)
    AppShadeMode.SILENT_HUB_ONLY -> context.getString(R.string.ai_notif_mode_hub_only)
}

internal fun openPackage(context: Context, packageName: String) {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}
