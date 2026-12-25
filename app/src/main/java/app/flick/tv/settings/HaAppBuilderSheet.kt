// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import de.faserf.integration.companion.CompanionCategory
import de.faserf.integration.haapps.HaAppBlueprint
import de.faserf.integration.haapps.HaAppBlueprintCatalog
import de.faserf.integration.haapps.HaAppBlueprintStore
import de.faserf.integration.haapps.HaAppSource
import de.faserf.integration.haapps.HaEntityMapping

/**
 * Universal in-app builder for adding HA Ingress, HA Custom Panel, HA Native, or PWA-backed apps.
 * Fully navigable with both Touch (Phone/Tablet) and D-Pad Remote (Android TV).
 */
@Composable
fun HaAppBuilderSheet(
    onClose: () -> Unit,
    onOpenApp: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val store = remember(context) { HaAppBlueprintStore(context) }
    var userApps by remember { mutableStateOf(store.loadUserBlueprints()) }
    var title by remember { mutableStateOf("") }
    var panelOrSlug by remember { mutableStateOf("") }
    var entityPrefix by remember { mutableStateOf("") }
    var source by remember { mutableStateOf(HaAppSource.HA_INGRESS) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onClose) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.ha_builder_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.ha_builder_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.ha_builder_app_title_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HaAppSource.entries.forEach { src ->
                        FilterChip(selected = source == src, onClick = { source = src }, label = { Text(src.label) })
                    }
                }
                OutlinedTextField(
                    value = panelOrSlug,
                    onValueChange = { panelOrSlug = it },
                    label = { Text(if (source == HaAppSource.PWA_WITH_HA_SENSORS) "PWA Match Keyword" else "HA Panel / Ingress Path") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = entityPrefix,
                    onValueChange = { entityPrefix = it },
                    label = { Text(stringResource(R.string.ha_builder_entity_prefix_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        val cleanTitle = title.trim()
                        if (cleanTitle.isEmpty()) {
                            Toast.makeText(context, "Enter an app title", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val slug = cleanTitle.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
                        val bp = HaAppBlueprint(
                            id = slug,
                            title = cleanTitle,
                            subtitle = "${source.label} · ${entityPrefix.ifBlank { "no entities" }}",
                            category = CompanionCategory.PRODUCTIVITY,
                            source = source,
                            iconKey = "apps",
                            haPanelPath = if (source == HaAppSource.HA_PANEL || source == HaAppSource.HA_INGRESS) panelOrSlug.trim().ifBlank { null } else null,
                            ingressSlug = if (source == HaAppSource.HA_INGRESS) panelOrSlug.trim().ifBlank { slug } else null,
                            entityMapping = HaEntityMapping(entityPrefix = entityPrefix.trim()),
                            pwaKeywords = if (source == HaAppSource.PWA_WITH_HA_SENSORS) listOf(panelOrSlug.trim().ifBlank { slug }) else emptyList(),
                            isUserDefined = true,
                        )
                        store.upsertUserBlueprint(bp)
                        userApps = store.loadUserBlueprints()
                        title = ""
                        panelOrSlug = ""
                        entityPrefix = ""
                        Toast.makeText(context, "Saved $cleanTitle", Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.Add, null)
                    Text("  " + stringResource(R.string.ha_builder_add_button))
                }
            }
        }

        val allApps = remember(userApps) { HaAppBlueprintCatalog.mergeBlueprints(userDefined = userApps) }
        Text("Configured Apps (${allApps.size})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(allApps, key = { it.id }) { bp ->
                Surface(
                    onClick = { onOpenApp(bp.id) },
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(bp.title, fontWeight = FontWeight.SemiBold)
                            Text("${bp.source.label} · prefix: ${bp.entityMapping.entityPrefix.ifBlank { "none" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (bp.isUserDefined) {
                            IconButton(onClick = {
                                store.deleteUserBlueprint(bp.id)
                                userApps = store.loadUserBlueprints()
                            }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Remove")
                            }
                        }
                    }
                }
            }
        }
    }
}
