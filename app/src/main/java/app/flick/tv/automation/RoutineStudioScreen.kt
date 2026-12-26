// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationHumanFormatter
import de.faserf.automation.AutomationLocale
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationStepDescriptors
import de.faserf.automation.TriggerSpec
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.components.FaserfRoutineHeaderPill
import de.faserf.designsystem.components.FaserfRoutineQuickAction
import de.faserf.designsystem.components.FaserfRoutineQuickActionRow
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.hamqtt.HomePresenceMonitor
import kotlinx.coroutines.launch
import java.util.Locale

private const val TAB_ROUTINES = "routines"
private const val TAB_TEMPLATES = "templates"
private const val TAB_HEALTH = "health"

/**
 * Routine Studio v10 built on [FaserfVirtualAppShell] with:
 * - Non-truncating scrollable pill tabs on Phone and 10-ft D-Pad side rail on Android TV
 * - Human-readable When/If/Then summaries via [AutomationHumanFormatter] & [AutomationStepDescriptors]
 * - Hermes AI Natural-Language Generator (`/api/v1/launcher/routines/generate`) + offline fallback
 * - Fleet Sync status & manual Sync (`/api/v1/launcher/routines/sync`)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutineStudioScreen(
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val engine = remember(context) { AutomationRuntimeBridge.ensureInitialized(context) }
    val ecoCfg by EcosystemConfigStore.get(context).state.collectAsState()
    val isTv = remember(context, ecoCfg.formFactorOverride) {
        !DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    }
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val localeTag = remember(currentLocale) { currentLocale.language }
    val autoLocale = remember(localeTag) { AutomationLocale.fromLanguageTag(localeTag) }
    val scope = rememberCoroutineScope()

    val rules by engine.rules.collectAsState()
    val history by engine.history.collectAsState()
    val isAtHome by HomePresenceMonitor.atHomeFlow.collectAsState()

    var selectedTab by remember { mutableStateOf(TAB_ROUTINES) }
    var selectedCategory by remember { mutableStateOf("all") }
    var editingRule by remember { mutableStateOf<AutomationRule?>(null) }
    var wizardRule by remember { mutableStateOf<AutomationRule?>(null) }
    var statusBanner by remember { mutableStateOf("") }
    var syncStatus by remember { mutableStateOf(FleetSyncStatus(ruleCount = rules.size)) }

    val filteredRules = remember(rules, selectedCategory) {
        RoutineStudioClient.filterRulesByCategory(rules, selectedCategory)
    }

    fun triggerFleetSync(pushLocal: Boolean = true) {
        if (syncStatus.phase == FleetSyncPhase.SYNCING) return
        syncStatus = syncStatus.copy(phase = FleetSyncPhase.SYNCING)
        scope.launch {
            val res = RoutineStudioClient.syncWithFleet(context, rules, syncStatus.revision, pushLocal)
            if (res.ok && res.rules.size >= rules.size) {
                engine.setRules(res.rules)
                AutomationRuntimeBridge.syncMonitors()
            }
            syncStatus = FleetSyncStatus(
                phase = if (res.ok) FleetSyncPhase.SYNCED else FleetSyncPhase.OFFLINE,
                revision = res.revision,
                lastSyncedAtMs = if (res.ok) System.currentTimeMillis() else syncStatus.lastSyncedAtMs,
                ruleCount = res.rules.size,
                message = res.message,
            )
            statusBanner = res.message
        }
    }

    BackHandler(onBack = {
        when {
            editingRule != null -> editingRule = null
            wizardRule != null -> wizardRule = null
            else -> onClose()
        }
    })

    if (editingRule != null) {
        RoutineEditorScreen(
            initialRule = editingRule!!,
            onSave = { updated ->
                engine.upsertRule(updated)
                AutomationRuntimeBridge.syncMonitors()
                editingRule = null
                statusBanner = context.getString(R.string.routine_saved_fmt, updated.name)
            },
            onCancel = { editingRule = null },
            modifier = modifier,
        )
        return
    }

    if (wizardRule != null) {
        ModalBottomSheet(onDismissRequest = { wizardRule = null }) {
            AutomationPresetWizardContent(
                rule = wizardRule!!,
                onSave = { updated ->
                    engine.upsertRule(updated)
                    AutomationRuntimeBridge.syncMonitors()
                    wizardRule = null
                    statusBanner = context.getString(R.string.routine_saved_fmt, updated.name)
                },
                onCancel = { wizardRule = null },
            )
        }
    }

    val tabs = listOf(
        FaserfVirtualTab(TAB_ROUTINES, stringResource(R.string.routine_tab_routines), Icons.Rounded.Bolt, rules.count { it.enabled }),
        FaserfVirtualTab(TAB_TEMPLATES, "Templates", Icons.Rounded.AutoAwesome),
        FaserfVirtualTab(TAB_HEALTH, "Activity", Icons.Rounded.HealthAndSafety),
    )

    de.faserf.designsystem.stage.FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = FaserfEcoAccents.Ha.accent,
    ) {
    FaserfVirtualAppShell(
        title = stringResource(R.string.routine_studio_title),
        subtitle = "${rules.count { it.enabled }}/${rules.size} active",
        accentColor = FaserfEcoAccents.Ha.accent,
        isTv = isTv,
        onBack = onClose,
        tabs = tabs,
        selectedTabId = selectedTab,
        onSelectTab = { selectedTab = it },
        isSyncing = syncStatus.phase == FleetSyncPhase.SYNCING,
        preferScrollableTabs = false,
        useTvTopPillBar = false,
        transparentBackground = true,
        statusChip = {
            FaserfRoutineHeaderPill(
                label = "${stringResource(if (isAtHome) R.string.routine_status_home else R.string.routine_status_away)} · ${syncStatus.compactLabel()}",
                active = isAtHome || syncStatus.isHealthy,
                icon = if (syncStatus.isHealthy) Icons.Rounded.CloudDone else Icons.Rounded.CloudSync,
                isTv = isTv,
                onClick = { triggerFleetSync(pushLocal = true) },
            )
        },
        actions = {
            IconButton(
                onClick = { triggerFleetSync(pushLocal = true) },
                modifier = Modifier.size(48.dp).clip(CircleShape).let { if (isTv) it.faserfFocus(CircleShape) else it },
            ) {
                Icon(Icons.Rounded.Sync, contentDescription = "Fleet Sync", tint = MaterialTheme.colorScheme.onSurface)
            }
            IconButton(
                onClick = {
                    editingRule = AutomationRule(
                        id = "custom_${System.currentTimeMillis()}",
                        name = context.getString(R.string.routine_new_default),
                        domain = AutomationDomain.DEVICE,
                        enabled = true,
                        triggers = listOf(TriggerSpec.QuickTileTapped(1)),
                        actions = listOf(ActionSpec.LocalOrTvNotice(context.getString(R.string.routine_started_notice))),
                    )
                },
                modifier = Modifier.size(48.dp).clip(CircleShape).let { if (isTv) it.faserfFocus(CircleShape) else it },
            ) {
                Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.routine_new_default), tint = MaterialTheme.colorScheme.onSurface)
            }
        },
    ) {
        val hPad = if (isTv) 28.dp else 14.dp
        Column(
            modifier = Modifier.fillMaxSize().focusGroup().padding(horizontal = hPad, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (statusBanner.isNotBlank()) {
                GlassSurface(shape = RoundedCornerShape(FaserfGlass.RadiusMd), modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = statusBanner,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            androidx.compose.animation.AnimatedContent(
                targetState = selectedTab,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                transitionSpec = {
                    val dir = if (targetState >= initialState) 1 else -1
                    val spec = de.faserf.designsystem.motion.FaserfMotion.spatialStandard<androidx.compose.ui.unit.IntOffset>()
                    androidx.compose.animation.ContentTransform(
                        targetContentEnter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(190, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized)) +
                            androidx.compose.animation.slideInHorizontally(spec) { dir * (it / 18) },
                        initialContentExit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(130)) +
                            androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(150)) { -dir * (it / 24) },
                    )
                },
                label = "routine_tab_transition",
            ) { tab ->
            when (tab) {
                TAB_ROUTINES -> RoutinesListTab(
                    rules = filteredRules,
                    selectedCategory = selectedCategory,
                    onSelectCategory = { selectedCategory = it },
                    locale = autoLocale,
                    localeTag = localeTag,
                    isTv = isTv,
                    onToggle = { rule, enabled ->
                        engine.setRuleEnabled(rule.id, enabled)
                        AutomationRuntimeBridge.syncMonitors()
                    },
                    onConfigure = { wizardRule = it },
                    onEdit = { editingRule = it },
                    onTest = { rule ->
                        scope.launch {
                            val res = engine.testRun(rule.id)
                            statusBanner = context.getString(
                                if (res?.allSucceeded == true) R.string.routine_test_ok_fmt else R.string.routine_test_done_fmt,
                                rule.name,
                            )
                        }
                    },
                    onDelete = { rule ->
                        engine.deleteRule(rule.id)
                        AutomationRuntimeBridge.syncMonitors()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                TAB_TEMPLATES -> TemplatesAndHermesAiTab(
                    locale = autoLocale,
                    isTv = isTv,
                    activePreset = de.faserf.common.LauncherPreset.fromId(ecoCfg.activePreset),
                    onGenerate = { prompt ->
                        val res = RoutineStudioClient.generateRoutine(context, prompt)
                        statusBanner = if (res.usedFallback) "Drafted via offline template" else "Generated by Hermes AI (${res.source})"
                        editingRule = res.rule
                    },
                    onConfigurePreset = { wizardRule = it },
                    onCustomizePreset = { editingRule = it.copy(enabled = true) },
                    modifier = Modifier.fillMaxSize(),
                )
                TAB_HEALTH -> HealthAndSyncTab(
                    history = history,
                    syncStatus = syncStatus,
                    isTv = isTv,
                    onPull = { triggerFleetSync(pushLocal = false) },
                    onPush = { triggerFleetSync(pushLocal = true) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            }
        }
    }
    }
}

@Composable
private fun RoutinesListTab(
    rules: List<AutomationRule>,
    selectedCategory: String,
    onSelectCategory: (String) -> Unit,
    locale: AutomationLocale,
    localeTag: String,
    isTv: Boolean,
    onToggle: (AutomationRule, Boolean) -> Unit,
    onConfigure: (AutomationRule) -> Unit,
    onEdit: (AutomationRule) -> Unit,
    onTest: (AutomationRule) -> Unit,
    onDelete: (AutomationRule) -> Unit,
    modifier: Modifier = Modifier,
) {
    val categories = listOf(
        "all" to stringResource(R.string.routine_cat_all),
        "media" to "Media & Cast",
        "household" to stringResource(R.string.routine_cat_household),
        "device" to stringResource(R.string.routine_cat_device),
        "personal" to stringResource(R.string.routine_cat_personal),
    )

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categories.forEach { (id, label) ->
                FilterChip(
                    selected = selectedCategory == id,
                    onClick = { onSelectCategory(id) },
                    label = { Text(label, maxLines = 1, softWrap = false) },
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                )
            }
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(rules, key = { it.id }) { rule ->
                RoutineGlassCard(
                    rule = rule,
                    locale = locale,
                    localeTag = localeTag,
                    isTv = isTv,
                    onToggle = { onToggle(rule, it) },
                    onConfigure = { onConfigure(rule) },
                    onEdit = { onEdit(rule) },
                    onTest = { onTest(rule) },
                    onDelete = { onDelete(rule) },
                )
            }
        }
    }
}

@Composable
private fun RoutineGlassCard(
    rule: AutomationRule,
    locale: AutomationLocale,
    localeTag: String,
    isTv: Boolean,
    onToggle: (Boolean) -> Unit,
    onConfigure: () -> Unit,
    onEdit: () -> Unit,
    onTest: () -> Unit,
    onDelete: () -> Unit,
) {
    val firstTrigger = remember(rule.triggers, localeTag) {
        rule.triggers.firstOrNull()?.let { AutomationStepDescriptors.describe(it, localeTag) }
    }
    val firstAction = remember(rule.actions, localeTag) {
        rule.actions.firstOrNull()?.let { AutomationStepDescriptors.describe(it, localeTag) }
    }
    val summary = remember(firstTrigger, firstAction, rule.conditions.size, rule.actions.size) {
        buildString {
            append(firstTrigger?.title ?: "Manual")
            if (rule.conditions.isNotEmpty()) append(" (${rule.conditions.size} if)")
            append(" → ")
            append(firstAction?.title ?: "Action")
            if (rule.actions.size > 1) append(" +${rule.actions.size - 1}")
        }
    }
    val onOpen = if (rule.isPreset) onConfigure else onEdit
    val accent = MaterialTheme.colorScheme.primary

    GlassSurface(
        shape = RoundedCornerShape(FaserfGlass.RadiusLg),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FaserfGlass.RadiusLg))
            .let { if (isTv) it.faserfFocus(RoundedCornerShape(FaserfGlass.RadiusLg)) else it }
            .clickable(onClick = onOpen),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (rule.enabled) accent.copy(alpha = 0.20f) else MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Icon(
                    imageVector = stepIconFor(firstTrigger?.iconKey.orEmpty()),
                    contentDescription = null,
                    tint = if (rule.enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    rule.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onTest,
                modifier = Modifier.size(36.dp).clip(CircleShape).background(accent.copy(alpha = 0.14f)),
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.routine_test), tint = accent, modifier = Modifier.size(18.dp))
            }
            Switch(checked = rule.enabled, onCheckedChange = onToggle)
        }
    }
}
