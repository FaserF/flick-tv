// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.common.JellyfinLibraryBadgeMapper
import de.faserf.common.JellyfinLibraryBadgeMapper.LibraryBadgeRule

/**
 * Interactive Phone/TV dialog allowing users to freely add, remove, or reset
 * Jellyfin library name -> Continue/Media card badge mappings.
 * Any library without a rule automatically displays its exact library name.
 */
@Composable
internal fun LibraryBadgeMappingDialog(
    currentSpec: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    val rules = remember(currentSpec) {
        mutableStateListOf<LibraryBadgeRule>().apply {
            addAll(JellyfinLibraryBadgeMapper.parseRules(currentSpec))
        }
    }
    var newLibrary by remember { mutableStateOf("") }
    var newBadge by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Jellyfin Library Badge Mapping") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "Matched library names show the mapped badge. Any other library automatically displays its exact library name.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (rules.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            "No overrides active — every library shows its real library name.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 190.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(rules, key = { idx, r -> "${r.libraryName.lowercase()}_$idx" }) { idx, rule ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        "${rule.libraryName}  →  ${rule.badgeLabel}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    IconButton(onClick = { rules.removeAt(idx) }) {
                                        Icon(Icons.Rounded.Close, contentDescription = "Remove ${rule.libraryName}")
                                    }
                                }
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newLibrary,
                        onValueChange = { newLibrary = it },
                        label = { Text("Library") },
                        placeholder = { Text("Serien") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = newBadge,
                        onValueChange = { newBadge = it },
                        label = { Text("Badge") },
                        placeholder = { Text("Jellyfin") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        enabled = newLibrary.isNotBlank() && newBadge.isNotBlank(),
                        onClick = {
                            val lib = newLibrary.trim()
                            val badge = newBadge.trim()
                            val existingIdx = rules.indexOfFirst { it.libraryName.equals(lib, ignoreCase = true) }
                            if (existingIdx >= 0) {
                                rules[existingIdx] = LibraryBadgeRule(lib, badge)
                            } else {
                                rules.add(LibraryBadgeRule(lib, badge))
                            }
                            newLibrary = ""
                            newBadge = ""
                        },
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = "Add mapping")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            rules.clear()
                            rules.addAll(JellyfinLibraryBadgeMapper.parseRules(JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC))
                        },
                    ) {
                        Text("Reset defaults")
                    }
                    OutlinedButton(onClick = { rules.clear() }) {
                        Text("All real names")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val pendingLib = newLibrary.trim()
                    val pendingBadge = newBadge.trim()
                    val finalRules = rules.toMutableList()
                    if (pendingLib.isNotEmpty() && pendingBadge.isNotEmpty()) {
                        val existingIdx = finalRules.indexOfFirst { it.libraryName.equals(pendingLib, ignoreCase = true) }
                        if (existingIdx >= 0) finalRules[existingIdx] = LibraryBadgeRule(pendingLib, pendingBadge)
                        else finalRules.add(LibraryBadgeRule(pendingLib, pendingBadge))
                    }
                    onSave(JellyfinLibraryBadgeMapper.serializeRules(finalRules))
                },
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
internal fun MpvConfEditDialog(
    initialConfig: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(initialConfig) { mutableStateOf(initialConfig) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(androidx.compose.ui.res.stringResource(de.faserf.cinema.R.string.cinema_mpv_conf)) },
        text = {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                minLines = 5,
                maxLines = 12,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val sanitized = de.faserf.cinema.player.CinemaTrackAndSyncHelper.sanitizeMpvConf(draft)
                onSave(sanitized)
            }) { Text(androidx.compose.ui.res.stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(androidx.compose.ui.res.stringResource(android.R.string.cancel))
            }
        },
    )
}
