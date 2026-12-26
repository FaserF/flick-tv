package de.faserf.pluginstore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginValidationError

/**
 * Schema-driven configuration form rendering every option and secret declared
 * in a plugin's HA-style `config.yaml`.
 */
@Composable
fun PluginConfigForm(
    item: PluginCardItem,
    validationErrors: List<PluginValidationError>,
    onSave: (options: Map<String, Any?>, secrets: Map<String, String?>) -> Unit,
    onReset: () -> Unit,
    onExportJson: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val manifest = item.manifest
    val errorByField = remember(validationErrors) { validationErrors.associateBy { it.field } }
    var draftOptions by remember(item.slug, item.config.updatedAtEpochMs) {
        mutableStateOf(item.config.options.toMap())
    }
    var draftSecrets by remember(item.slug) {
        mutableStateOf(manifest.allSecretKeys().associateWith { "" })
    }
    var revealSecrets by remember { mutableStateOf(false) }

    Surface(
        color = PluginStoreDesign.SurfaceElevated,
        shape = RoundedCornerShape(PluginStoreDesign.CardRadius),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = androidx.compose.ui.graphics.Color.White,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "v${manifest.version} · ${manifest.engine}" + when {
                            manifest.coreProtected -> " · Core OS (protected)"
                            manifest.builtin -> " · Official"
                            else -> ""
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = PluginStoreDesign.AccentPrimary,
                    )
                }
                OutlinedButton(onClick = onClose) { Text(stringResource(R.string.plugin_store_close)) }
            }

            PluginDetailMetaSection(item = item)

            manifest.schema.entries.forEach { (key, spec) ->
                val label = item.translations?.resolve("configuration.$key.name", key) ?: key
                val errorText = errorByField[key]?.message
                SchemaOptionRow(
                    key = key,
                    label = label,
                    spec = spec,
                    value = draftOptions[key] ?: manifest.options[key],
                    error = errorText,
                    onChange = { next -> draftOptions = draftOptions + (key to next) },
                )
            }

            if (manifest.allSecretKeys().isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.plugin_store_encrypted_secrets),
                        style = MaterialTheme.typography.labelLarge,
                        color = PluginStoreDesign.AccentSecondary,
                    )
                    FilterChip(
                        selected = revealSecrets,
                        onClick = { revealSecrets = !revealSecrets },
                        label = { Text(stringResource(if (revealSecrets) R.string.plugin_store_hide else R.string.plugin_store_show)) },
                    )
                }
                manifest.allSecretKeys().forEach { secretKey ->
                    OutlinedTextField(
                        value = draftSecrets[secretKey].orEmpty(),
                        onValueChange = { draftSecrets = draftSecrets + (secretKey to it) },
                        label = { Text(secretKey) },
                        placeholder = { Text(stringResource(R.string.plugin_store_secret_placeholder)) },
                        singleLine = true,
                        visualTransformation = if (revealSecrets) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { onSave(draftOptions, draftSecrets) }) { Text(stringResource(R.string.plugin_store_save)) }
                OutlinedButton(onClick = onExportJson) { Text(stringResource(R.string.plugin_store_export_json)) }
                OutlinedButton(onClick = onReset) { Text(stringResource(R.string.plugin_store_reset)) }
            }
        }
    }
}

@Composable
private fun SchemaOptionRow(
    key: String,
    label: String,
    spec: PluginOptionSpec,
    value: Any?,
    error: String?,
    onChange: (Any?) -> Unit,
) {
    when (spec.type) {
        PluginOptionType.BOOL -> {
            val checked = value as? Boolean ?: false
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = androidx.compose.ui.graphics.Color.White)
                Switch(checked = checked, onCheckedChange = onChange)
            }
        }

        PluginOptionType.LIST -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(label, color = androidx.compose.ui.graphics.Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    spec.choices.forEach { choice ->
                        FilterChip(
                            selected = value?.toString() == choice,
                            onClick = { onChange(choice) },
                            label = { Text(choice) },
                        )
                    }
                }
            }
        }

        PluginOptionType.INT -> {
            OutlinedTextField(
                value = value?.toString().orEmpty(),
                onValueChange = { raw -> onChange(raw.toIntOrNull() ?: raw) },
                label = { Text(label) },
                isError = error != null,
                supportingText = error?.let { msg -> { Text(msg) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        PluginOptionType.FLOAT -> {
            OutlinedTextField(
                value = value?.toString().orEmpty(),
                onValueChange = { raw -> onChange(raw.toDoubleOrNull() ?: raw) },
                label = { Text(label) },
                isError = error != null,
                supportingText = error?.let { msg -> { Text(msg) } },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        PluginOptionType.STR, PluginOptionType.URL, PluginOptionType.PASSWORD -> {
            OutlinedTextField(
                value = value?.toString().orEmpty(),
                onValueChange = onChange,
                label = { Text(if (key == label) key else label) },
                isError = error != null,
                supportingText = error?.let { msg -> { Text(msg) } },
                singleLine = true,
                visualTransformation = if (spec.type == PluginOptionType.PASSWORD) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
