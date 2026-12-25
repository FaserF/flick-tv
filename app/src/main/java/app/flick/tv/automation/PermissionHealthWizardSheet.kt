// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.flick.tv.BuildConfig
import app.flick.tv.R
import de.faserf.automation.PermissionCategory
import de.faserf.automation.PermissionHealthItem
import de.faserf.automation.PermissionsHealthInspector
import de.faserf.designsystem.components.RoutineStepTokens
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.hamqtt.AutomationDeviceAdminReceiver
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.PrivilegeCommandExecutor
import kotlinx.coroutines.launch

/**
 * Material 3 Expressive Permission Health Center with progress indicator, category filtering,
 * 1-tap Shizuku / Loopback-ADB / Root auto-grant, and direct OS Settings deep links.
 */
@Composable
fun PermissionHealthWizardContent(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedCategory by remember { mutableStateOf<PermissionCategory?>(null) }
    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("") }
    var snapshot by remember { mutableStateOf(inspectAll(context)) }

    val visibleItems = remember(snapshot, selectedCategory) {
        if (selectedCategory == null) snapshot.items else snapshot.items.filter { it.id.category == selectedCategory }
    }
    val progress = if (snapshot.totalCount == 0) 1f else snapshot.grantedCount.toFloat() / snapshot.totalCount

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CircularProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.size(52.dp),
                    strokeWidth = 5.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.perm_wizard_status_fmt, snapshot.grantedCount, snapshot.totalCount),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (snapshot.allHealthy) stringResource(R.string.perm_wizard_all_ready)
                        else stringResource(R.string.perm_wizard_need_grant),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (statusMsg.isNotBlank()) {
                        Text(statusMsg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                TextButton(onClick = { snapshot = inspectAll(context) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.perm_wizard_refresh))
                }
            }
        }

        Button(
            onClick = {
                if (busy) return@Button
                busy = true
                scope.launch {
                    val res = AutomationRuntimeBridge.autoGrantAllPermissions(isFullFleet = BuildConfig.FULL_FLEET)
                    val ok = res.values.count { it }
                    statusMsg = context.getString(R.string.perm_wizard_grant_result_fmt, ok, res.size)
                    snapshot = inspectAll(context)
                    busy = false
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
        ) {
            Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(
                if (busy) stringResource(R.string.perm_wizard_granting) else stringResource(R.string.perm_wizard_auto_grant),
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text(stringResource(R.string.perm_wizard_filter_all)) },
                )
            }
            items(PermissionCategory.entries) { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat.label) },
                )
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visibleItems, key = { it.id.name }) { item ->
                PermissionHealthRow(
                    item = item,
                    onOpen = {
                        runCatching {
                            context.startActivity(PermissionsHealthInspector.buildSettingsIntent(item.id, context.packageName))
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun PermissionHealthRow(
    item: PermissionHealthItem,
    onOpen: () -> Unit,
) {
    val isDark = LocalFaserfIsDark.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = if (item.granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = if (item.granted) RoutineStepTokens.statusAccent(true, isDark) else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(item.id.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                val sub = item.id.whyNeeded.ifBlank { item.detail }
                if (sub.isNotBlank()) {
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (!item.granted) {
                TextButton(
                    onClick = onOpen,
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
                ) {
                    Text(stringResource(R.string.perm_wizard_open))
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.padding(start = 4.dp).size(14.dp))
                }
            }
        }
    }
}

private fun inspectAll(context: Context) = PermissionsHealthInspector.inspect(
    context = context,
    isFullFleet = BuildConfig.FULL_FLEET,
    accessibilityComponentName = "${context.packageName}/${LauncherAccessibilityService::class.java.name}",
    notificationListenerComponentName = "${context.packageName}/${LauncherNotificationListenerService::class.java.name}",
    deviceAdminComponentName = "${context.packageName}/${AutomationDeviceAdminReceiver::class.java.name}",
    shizukuAvailable = PrivilegeCommandExecutor.isShizukuAvailable(context),
    rootAvailable = PrivilegeCommandExecutor.isRootAvailable(),
)
