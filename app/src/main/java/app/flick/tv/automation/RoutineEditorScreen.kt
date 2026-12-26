// SPDX-License-Identifier: MIT
package app.flick.tv.automation

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import de.faserf.automation.ActionSpec
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.AutomationStepDescriptors
import de.faserf.automation.AutomationXmlCodec
import de.faserf.automation.ConditionSpec
import de.faserf.automation.TriggerSpec
import de.faserf.designsystem.components.FaserfRoutineQuickAction
import de.faserf.designsystem.components.FaserfRoutineQuickActionRow
import de.faserf.designsystem.components.FaserfRoutineStepCard
import de.faserf.designsystem.components.RoutineStepRole
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.tokens.FaserfEcoAccents
import java.util.Locale

private sealed interface StepEditTarget {
    data class Trigger(val index: Int, val spec: TriggerSpec) : StepEditTarget
    data class Condition(val index: Int, val spec: ConditionSpec) : StepEditTarget
    data class Action(val index: Int, val spec: ActionSpec) : StepEditTarget
    data class ExitAction(val index: Int, val spec: ActionSpec) : StepEditTarget
}

/**
 * Routine Studio v10 Visual Editor built on [FaserfVirtualAppShell] & [FaserfRoutineStepCard].
 * Eliminates raw `.toString()` dumps in favor of localized step cards and typed parameter pickers.
 */
@Composable
fun RoutineEditorScreen(
    initialRule: AutomationRule,
    onSave: (AutomationRule) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTv = remember(context) { detectRoutineIsTv(context) }
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val localeTag = remember(currentLocale) { currentLocale.language.ifBlank { "en" } }
    val homeSsid = remember { de.faserf.hamqtt.HomePresenceMonitor.getHomeSsidPattern(context).ifBlank { "HOME_WIFI" } }

    var name by remember { mutableStateOf(initialRule.name) }
    var domain by remember { mutableStateOf(initialRule.domain) }
    var proMode by remember { mutableStateOf(false) }
    var triggers by remember { mutableStateOf(initialRule.triggers) }
    var conditions by remember { mutableStateOf(initialRule.conditions) }
    var actions by remember { mutableStateOf(initialRule.actions) }
    var exitActions by remember { mutableStateOf(initialRule.exitActions) }
    var confirmBeforeRun by remember { mutableStateOf(initialRule.confirmBeforeRun) }
    var confirmPrompt by remember { mutableStateOf(initialRule.confirmPrompt) }
    var xmlText by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }

    var addPickerRole by remember { mutableStateOf<RoutineStepRole?>(null) }
    var editTarget by remember { mutableStateOf<StepEditTarget?>(null) }

    val varSnapshot = remember { de.faserf.hamqtt.AutomationRuntimeBridge.engine?.variables?.snapshot().orEmpty() }
    val buildUpdatedRule = {
        initialRule.copy(
            name = name.ifBlank { initialRule.name },
            domain = domain,
            triggers = triggers,
            conditions = conditions,
            actions = actions,
            exitActions = exitActions,
            confirmBeforeRun = confirmBeforeRun,
            confirmPrompt = confirmPrompt,
        )
    }

    if (addPickerRole != null) {
        when (addPickerRole) {
            RoutineStepRole.TRIGGER -> RoutineStepPickerDialog(
                title = stringResource(R.string.routine_v10_add_trigger),
                role = RoutineStepRole.TRIGGER,
                items = remember(homeSsid, localeTag) { triggerCatalog(homeSsid).map { it to AutomationStepDescriptors.describe(it, localeTag) } },
                isTv = isTv,
                onPick = { triggers = triggers + it; addPickerRole = null },
                onDismiss = { addPickerRole = null },
            )
            RoutineStepRole.CONDITION -> RoutineStepPickerDialog(
                title = stringResource(R.string.routine_v10_add_condition),
                role = RoutineStepRole.CONDITION,
                items = remember(localeTag) { conditionCatalog().map { it to AutomationStepDescriptors.describe(it, localeTag) } },
                isTv = isTv,
                onPick = { conditions = conditions + it; addPickerRole = null },
                onDismiss = { addPickerRole = null },
            )
            RoutineStepRole.ACTION -> RoutineStepPickerDialog(
                title = stringResource(R.string.routine_v10_add_action),
                role = RoutineStepRole.ACTION,
                items = remember(proMode, localeTag) { actionCatalog(proMode).map { it to AutomationStepDescriptors.describe(it, localeTag) } },
                isTv = isTv,
                onPick = { actions = actions + it; addPickerRole = null },
                onDismiss = { addPickerRole = null },
            )
            RoutineStepRole.EXIT_ACTION -> RoutineStepPickerDialog(
                title = stringResource(R.string.routine_v10_add_exit),
                role = RoutineStepRole.EXIT_ACTION,
                items = remember(proMode, localeTag) { actionCatalog(proMode).map { it to AutomationStepDescriptors.describe(it, localeTag) } },
                isTv = isTv,
                onPick = { exitActions = exitActions + it; addPickerRole = null },
                onDismiss = { addPickerRole = null },
            )
            null -> Unit
        }
    }

    editTarget?.let { target ->
        val desc = remember(target, localeTag) {
            when (target) {
                is StepEditTarget.Trigger -> AutomationStepDescriptors.describe(target.spec, localeTag)
                is StepEditTarget.Condition -> AutomationStepDescriptors.describe(target.spec, localeTag)
                is StepEditTarget.Action -> AutomationStepDescriptors.describe(target.spec, localeTag)
                is StepEditTarget.ExitAction -> AutomationStepDescriptors.describe(target.spec, localeTag)
            }
        }
        RoutineStepParamDialog(
            descriptor = desc,
            isTv = isTv,
            onApply = { edits ->
                when (target) {
                    is StepEditTarget.Trigger -> triggers = triggers.replaceAt(target.index, applyTriggerEdits(target.spec, edits))
                    is StepEditTarget.Condition -> conditions = conditions.replaceAt(target.index, applyConditionEdits(target.spec, edits))
                    is StepEditTarget.Action -> actions = actions.replaceAt(target.index, applyActionEdits(target.spec, edits))
                    is StepEditTarget.ExitAction -> exitActions = exitActions.replaceAt(target.index, applyActionEdits(target.spec, edits))
                }
                editTarget = null
            },
            onDismiss = { editTarget = null },
        )
    }

    FaserfVirtualAppShell(
        title = stringResource(R.string.routine_edit_title),
        subtitle = name.ifBlank { initialRule.name },
        accentColor = FaserfEcoAccents.Ha.accent,
        isTv = isTv,
        onBack = onCancel,
        modifier = modifier,
        actions = {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 6.dp)) {
                Text(stringResource(R.string.routine_v10_pro_short), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                Switch(checked = proMode, onCheckedChange = { proMode = it }, modifier = Modifier.padding(start = 4.dp))
            }
        },
        primaryAction = {
            Button(
                onClick = { onSave(buildUpdatedRule()) },
                shape = RoundedCornerShape(FaserfGlass.RadiusMd),
                modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(FaserfGlass.RadiusMd)) else Modifier,
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null)
                Text(stringResource(R.string.routine_save), modifier = Modifier.padding(start = 6.dp), maxLines = 1, softWrap = false)
            }
        },
    ) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = if (isTv) 28.dp else 14.dp)
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(FaserfGlass.RadiusLg)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it },
                            label = { Text(stringResource(R.string.routine_name_label)) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AutomationDomain.entries.forEach { d ->
                                FilterChip(
                                    selected = domain == d,
                                    onClick = { domain = d },
                                    label = { Text(d.name.replace("_", " ").lowercase().replaceFirstChar(Char::uppercase), maxLines = 1, softWrap = false) },
                                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                                )
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.routine_confirm_toggle), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            Switch(checked = confirmBeforeRun, onCheckedChange = { confirmBeforeRun = it })
                        }
                        if (confirmBeforeRun) {
                            OutlinedTextField(
                                value = confirmPrompt,
                                onValueChange = { confirmPrompt = it },
                                label = { Text(stringResource(R.string.routine_confirm_prompt_label)) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                            )
                        }
                        if (feedback.isNotBlank()) {
                            Text(feedback, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            item {
                FaserfRoutineQuickActionRow(
                    isTv = isTv,
                    actions = listOf(
                        FaserfRoutineQuickAction("add_trig", stringResource(R.string.routine_v10_add_trigger), Icons.Rounded.Bolt, emphasized = true) { addPickerRole = RoutineStepRole.TRIGGER },
                        FaserfRoutineQuickAction("add_cond", stringResource(R.string.routine_v10_add_condition), Icons.Rounded.FilterAlt) { addPickerRole = RoutineStepRole.CONDITION },
                        FaserfRoutineQuickAction("add_act", stringResource(R.string.routine_v10_add_action), Icons.Rounded.Add, emphasized = true) { addPickerRole = RoutineStepRole.ACTION },
                        FaserfRoutineQuickAction("add_exit", stringResource(R.string.routine_v10_add_exit), Icons.Rounded.Undo) { addPickerRole = RoutineStepRole.EXIT_ACTION },
                    ),
                )
            }

            item { SectionHeading(stringResource(R.string.routine_when_section)) }
            if (triggers.isEmpty()) {
                item { EmptyStepNote(stringResource(R.string.routine_v10_empty_triggers)) }
            }
            itemsIndexed(triggers) { idx, t ->
                val desc = remember(t, localeTag) { AutomationStepDescriptors.describe(t, localeTag) }
                FaserfRoutineStepCard(
                    title = desc.title,
                    summary = desc.subtitle,
                    categoryLabel = desc.category,
                    icon = stepIconFor(desc.iconKey),
                    role = RoutineStepRole.TRIGGER,
                    stepNumber = idx + 1,
                    isTv = isTv,
                    onClick = { editTarget = StepEditTarget.Trigger(idx, t) },
                    onEdit = { editTarget = StepEditTarget.Trigger(idx, t) },
                    onDelete = { triggers = triggers.filterIndexed { i, _ -> i != idx } },
                )
            }

            if (conditions.isNotEmpty() || proMode) {
                item { SectionHeading(stringResource(R.string.routine_v10_conditions_section)) }
                itemsIndexed(conditions) { idx, c ->
                    val desc = remember(c, localeTag) { AutomationStepDescriptors.describe(c, localeTag) }
                    FaserfRoutineStepCard(
                        title = desc.title,
                        summary = desc.subtitle,
                        categoryLabel = desc.category,
                        icon = stepIconFor(desc.iconKey),
                        role = RoutineStepRole.CONDITION,
                        stepNumber = idx + 1,
                        isTv = isTv,
                        onClick = { editTarget = StepEditTarget.Condition(idx, c) },
                        onEdit = { editTarget = StepEditTarget.Condition(idx, c) },
                        onDelete = { conditions = conditions.filterIndexed { i, _ -> i != idx } },
                    )
                }
            }

            item { SectionHeading(stringResource(R.string.routine_then_section)) }
            if (actions.isEmpty()) {
                item { EmptyStepNote(stringResource(R.string.routine_v10_empty_actions)) }
            }
            itemsIndexed(actions) { idx, a ->
                val desc = remember(a, localeTag) { AutomationStepDescriptors.describe(a, localeTag) }
                FaserfRoutineStepCard(
                    title = desc.title,
                    summary = desc.subtitle,
                    categoryLabel = desc.category,
                    icon = stepIconFor(desc.iconKey),
                    role = RoutineStepRole.ACTION,
                    stepNumber = idx + 1,
                    isTv = isTv,
                    onClick = { editTarget = StepEditTarget.Action(idx, a) },
                    onEdit = { editTarget = StepEditTarget.Action(idx, a) },
                    onDelete = { actions = actions.filterIndexed { i, _ -> i != idx } },
                )
            }

            if (exitActions.isNotEmpty() || proMode) {
                item { SectionHeading(stringResource(R.string.routine_exit_section)) }
                itemsIndexed(exitActions) { idx, a ->
                    val desc = remember(a, localeTag) { AutomationStepDescriptors.describe(a, localeTag) }
                    FaserfRoutineStepCard(
                        title = desc.title,
                        summary = desc.subtitle,
                        categoryLabel = desc.category,
                        icon = stepIconFor(desc.iconKey),
                        role = RoutineStepRole.EXIT_ACTION,
                        stepNumber = idx + 1,
                        isTv = isTv,
                        onClick = { editTarget = StepEditTarget.ExitAction(idx, a) },
                        onEdit = { editTarget = StepEditTarget.ExitAction(idx, a) },
                        onDelete = { exitActions = exitActions.filterIndexed { i, _ -> i != idx } },
                    )
                }
            }

            if (proMode) {
                item {
                    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(FaserfGlass.RadiusLg)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Rounded.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text(stringResource(R.string.routine_vars_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            }
                            if (varSnapshot.isEmpty()) {
                                Text(stringResource(R.string.routine_vars_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                varSnapshot.entries.take(12).forEach { (k, v) ->
                                    Text("%$k = $v", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                item {
                    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(FaserfGlass.RadiusLg)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.routine_xml_title), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            OutlinedTextField(
                                value = xmlText,
                                onValueChange = { xmlText = it },
                                label = { Text(stringResource(R.string.routine_xml_payload)) },
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = 4,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    xmlText = AutomationXmlCodec.exportXml(listOf(buildUpdatedRule()))
                                    feedback = "Exported (${xmlText.length} chars)"
                                }) { Text(stringResource(R.string.routine_xml_export)) }
                                OutlinedButton(onClick = {
                                    AutomationXmlCodec.importXml(xmlText).onSuccess { imported ->
                                        val first = imported.firstOrNull()
                                        if (first != null) {
                                            name = first.name
                                            triggers = first.triggers
                                            conditions = first.conditions
                                            actions = first.actions
                                            exitActions = first.exitActions
                                            feedback = "Imported: ${first.name}"
                                        }
                                    }.onFailure { feedback = "XML error: ${it.message}" }
                                }) { Text(stringResource(R.string.routine_xml_import)) }
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun EmptyStepNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
    )
}

private fun <T> List<T>.replaceAt(index: Int, value: T): List<T> =
    mapIndexed { i, item -> if (i == index) value else item }

internal fun detectRoutineIsTv(context: Context): Boolean {
    val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}
