// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.automation.AutomationEditableField
import de.faserf.automation.AutomationStepDescriptor
import de.faserf.automation.EditableFieldKind
import de.faserf.designsystem.components.FaserfRoutineStepCard
import de.faserf.designsystem.components.RoutineStepRole
import de.faserf.designsystem.dpad.faserfFocus

/**
 * Accessible picker dialog for adding a Trigger, Condition, or Action step.
 * Works on both Phone touch and Android TV 10-ft D-Pad (`faserfFocus`, `48dp+` targets).
 */
@Composable
fun <T> RoutineStepPickerDialog(
    title: String,
    role: RoutineStepRole,
    items: List<Pair<T, AutomationStepDescriptor>>,
    isTv: Boolean,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val categories = remember(items) { listOf("All") + items.map { it.second.category }.distinct() }
    var selectedCat by remember { mutableStateOf("All") }
    val visible = remember(items, selectedCat) {
        if (selectedCat == "All") items else items.filter { it.second.category == selectedCat }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().focusGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEach { cat ->
                        FilterChip(
                            selected = selectedCat == cat,
                            onClick = { selectedCat = cat },
                            label = { Text(cat, maxLines = 1, softWrap = false) },
                            modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                        )
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visible) { (spec, desc) ->
                        FaserfRoutineStepCard(
                            title = desc.title,
                            summary = desc.subtitle,
                            categoryLabel = desc.category,
                            icon = stepIconFor(desc.iconKey),
                            role = role,
                            isTv = isTv,
                            onClick = { onPick(spec) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
            ) { Text("Close") }
        },
    )
}

/**
 * Dynamic parameter editor dialog driven by [AutomationStepDescriptor.editableFields].
 * Replaces raw Kotlin `.toString()` dumps with typed text, numeric, boolean, list, and select pickers.
 */
@Composable
fun RoutineStepParamDialog(
    descriptor: AutomationStepDescriptor,
    isTv: Boolean,
    onApply: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val values = remember(descriptor) {
        mutableStateMapOf<String, String>().apply {
            descriptor.editableFields.forEach { put(it.key, it.value) }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(descriptor.title, fontWeight = FontWeight.SemiBold)
                Text(
                    descriptor.category,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            if (descriptor.editableFields.isEmpty()) {
                Text(descriptor.subtitle, style = MaterialTheme.typography.bodyMedium)
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(descriptor.editableFields, key = { it.key }) { field ->
                        StepFieldEditorRow(
                            field = field,
                            currentValue = values[field.key].orEmpty(),
                            isTv = isTv,
                            onValueChange = { values[field.key] = it },
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onApply(values.toMap()) },
                modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
            ) { Text("Apply") }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
            ) { Text("Cancel") }
        },
    )
}

@Composable
private fun StepFieldEditorRow(
    field: AutomationEditableField,
    currentValue: String,
    isTv: Boolean,
    onValueChange: (String) -> Unit,
) {
    when (field.kind) {
        EditableFieldKind.BOOLEAN -> Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(field.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(
                checked = currentValue.equals("true", ignoreCase = true),
                onCheckedChange = { onValueChange(it.toString()) },
            )
        }
        EditableFieldKind.SELECT -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(field.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                field.options.forEach { opt ->
                    val label = opt.ifBlank { "Any" }
                    FilterChip(
                        selected = currentValue.equals(opt, ignoreCase = true),
                        onClick = { onValueChange(opt) },
                        label = { Text(label, maxLines = 1, softWrap = false) },
                        modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier,
                    )
                }
            }
        }
        else -> OutlinedTextField(
            value = currentValue,
            onValueChange = onValueChange,
            label = { Text(field.label) },
            singleLine = field.kind != EditableFieldKind.LIST,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
