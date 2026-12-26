// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfScrollableLazyColumn
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopHubApiClient
import kotlinx.coroutines.launch

/**
 * Desktop Routine Studio v10 view with Routines, Templates & Hermes AI, and Log & Health tabs,
 * visual When/If/Then cards via [DesktopRoutineFormatter], Fleet Sync, and 1-tap Test Run against
 * `/api/v1/launcher/routines/`.
 */
@Composable
fun RoutineStudioView(controller: DesktopAppController) {
    val uiState by controller.state.collectAsState()
    RoutineStudioView(hubApi = controller.hubApi, deviceName = uiState.preferences.receiverName)
}

@Composable
fun RoutineStudioView(hubApi: DesktopHubApiClient, deviceName: String = "pc") {
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    val service = remember(hubApi) { DesktopRoutineService(hubApi) }

    var activeTab by remember { mutableStateOf(DesktopRoutineTab.ROUTINES) }
    var category by remember { mutableStateOf("all") }
    var rules by remember { mutableStateOf(DesktopRoutinePresets.all()) }
    var syncState by remember { mutableStateOf(DesktopRoutineSyncState()) }
    var runLogs by remember { mutableStateOf<List<DesktopRoutineRunLog>>(emptyList()) }
    var banner by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }

    val deviceId = remember(deviceName) {
        "desktop-${deviceName.lowercase().replace(Regex("[^a-z0-9]+"), "-").ifBlank { "pc" }}"
    }

    fun pullFromHub() {
        syncState = syncState.copy(syncing = true)
        scope.launch {
            val (nextState, remote) = service.fetchSync()
            syncState = nextState
            if (remote.isNotEmpty()) {
                val merged = LinkedHashMap<String, DesktopRoutineRule>()
                remote.forEach { merged[it.id] = it }
                rules.forEach { r -> if (!merged.containsKey(r.id)) merged[r.id] = r }
                rules = merged.values.toList()
            }
        }
    }

    fun pushToHub(nextRules: List<DesktopRoutineRule>) {
        rules = nextRules
        syncState = syncState.copy(syncing = true)
        scope.launch {
            val res = service.pushSync(nextRules, deviceId, syncState.revision)
            syncState = res
            banner = res.statusText
        }
    }

    LaunchedEffect(Unit) { pullFromHub() }

    if (showCreateDialog) {
        NewDesktopRoutineDialog(
            onCreate = { created ->
                showCreateDialog = false
                pushToHub(listOf(created) + rules)
                banner = "Created & synced: ${created.name}"
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("route/routines")
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                SectionHeader(
                    title = "Routine Studio",
                    subtitle = "${rules.count { it.enabled }}/${rules.size} active · ${syncState.statusText}",
                )
            }
            StatusPill(
                label = if (syncState.online) "Fleet r${syncState.revision}" else "Local",
                active = syncState.online,
            )
            FaserfTooltipBox(text = "Pull latest routines from fleet") {
                OutlinedButton(modifier = Modifier.faserfPointerHand(), onClick = { pullFromHub() }) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text("Sync", modifier = Modifier.padding(start = 6.dp), maxLines = 1, softWrap = false)
                }
            }
            Button(modifier = Modifier.faserfPointerHand(), onClick = { showCreateDialog = true }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Text("New Routine", modifier = Modifier.padding(start = 6.dp), maxLines = 1, softWrap = false)
            }
        }

        if (banner.isNotBlank()) {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = banner,
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.accent,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DesktopRoutineTab.entries.forEach { tab ->
                val selected = activeTab == tab
                val bg = if (selected) palette.selectedPill else palette.surfaceElevated
                val fg = if (selected) palette.text else palette.textMuted
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(bg)
                        .border(1.dp, if (selected) palette.accent.copy(alpha = 0.5f) else palette.hairline, CircleShape)
                        .faserfPointerHand()
                        .clickable(role = Role.Tab) { activeTab = tab }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = tab.label,
                        color = fg,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        when (activeTab) {
            DesktopRoutineTab.ROUTINES -> DesktopRoutinesListTab(
                rules = rules,
                category = category,
                onCategoryChange = { category = it },
                onToggle = { rule, enabled ->
                    pushToHub(rules.map { if (it.id == rule.id) it.copy(enabled = enabled) else it })
                },
                onTestRun = { rule, dryRun ->
                    scope.launch {
                        val log = service.triggerRule(rule, dryRun)
                        runLogs = (listOf(log) + runLogs).take(30)
                        banner = "${rule.name}: ${log.detail}"
                    }
                },
                onDelete = { rule -> pushToHub(rules.filterNot { it.id == rule.id }) },
                modifier = Modifier.weight(1f),
            )
            DesktopRoutineTab.TEMPLATES -> DesktopTemplatesAndAiTab(
                service = service,
                onAddRule = { generated, source ->
                    pushToHub(listOf(generated) + rules.filterNot { it.id == generated.id })
                    activeTab = DesktopRoutineTab.ROUTINES
                    banner = "Added \"${generated.name}\" ($source)"
                },
                modifier = Modifier.weight(1f),
            )
            DesktopRoutineTab.HEALTH -> DesktopHealthAndLogsTab(
                syncState = syncState,
                ruleCount = rules.size,
                logs = runLogs,
                onPull = { pullFromHub() },
                onPush = { pushToHub(rules) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DesktopRoutinesListTab(
    rules: List<DesktopRoutineRule>,
    category: String,
    onCategoryChange: (String) -> Unit,
    onToggle: (DesktopRoutineRule, Boolean) -> Unit,
    onTestRun: (DesktopRoutineRule, Boolean) -> Unit,
    onDelete: (DesktopRoutineRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalFaserfPalette.current
    val filtered = remember(rules, category) {
        when (category) {
            "media" -> rules.filter { r -> r.tags.any { it in setOf("media", "cinema", "music", "cast", "ambilight", "eq", "sleep", "sponsorblock") } }
            "ha" -> rules.filter { it.domain == "HOME_ASSISTANT" || "household" in it.tags }
            "device" -> rules.filter { it.domain == "DEVICE" || it.domain == "LAUNCHER" }
            "ai" -> rules.filter { "ai-generated" in it.tags }
            else -> rules
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("all" to "All", "media" to "Media & Cast", "ha" to "Smart Home", "device" to "Device", "ai" to "AI Drafts").forEach { (id, label) ->
                FilterChip(
                    selected = category == id,
                    onClick = { onCategoryChange(id) },
                    label = { Text(label, maxLines = 1, softWrap = false) },
                )
            }
        }
        FaserfScrollableLazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(filtered, key = { it.id }) { rule ->
                val summary = remember(rule) { DesktopRoutineFormatter.formatRuleSummary(rule) }
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(rule.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(summary, style = MaterialTheme.typography.bodySmall, color = palette.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Switch(checked = rule.enabled, onCheckedChange = { onToggle(rule, it) })
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            rule.triggers.forEach { t -> StepFlowPill(DesktopRoutineFormatter.formatTrigger(t)) }
                            rule.conditions.forEach { c -> StepFlowPill(DesktopRoutineFormatter.formatCondition(c)) }
                            rule.actions.forEach { a -> StepFlowPill(DesktopRoutineFormatter.formatAction(a, "THEN")) }
                            rule.exitActions.forEach { a -> StepFlowPill(DesktopRoutineFormatter.formatAction(a, "EXIT")) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { onTestRun(rule, false) }) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text("Test Run", modifier = Modifier.padding(start = 4.dp), maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(onClick = { onTestRun(rule, true) }) { Text("Dry Run", maxLines = 1, softWrap = false) }
                            if (!rule.isPreset) {
                                TextButton(onClick = { onDelete(rule) }) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = palette.error)
                                    Text("Delete", color = palette.error, modifier = Modifier.padding(start = 4.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
