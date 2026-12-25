// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.antigravity.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.designsystem.dpad.faserfFocus

/**
 * Full-height M3 Expressive sessions list combining Antigravity chat sessions and active
 * Paseo / Code Agent workers with search, project filter chips, and Auto-Route toggle.
 */
@Composable
internal fun AgySessionListPane(
    sessions: List<AgyChatSession>,
    paseoWorkers: List<AgyPaseoWorker>,
    projects: List<String>,
    selectedProject: String,
    autoRouteNewTasks: Boolean,
    activeSessionId: String?,
    search: String,
    de: Boolean,
    onSearchChange: (String) -> Unit,
    onSelectSession: (String) -> Unit,
    onNewSession: () -> Unit,
    onSelectProject: (String) -> Unit,
    onToggleAutoRoute: () -> Unit,
    onStopPaseoWorker: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val filtered = if (search.isBlank()) sessions else {
        sessions.filter { it.title.contains(search, true) || it.project.contains(search, true) }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = onSearchChange,
                placeholder = { Text(if (de) "Sessions suchen…" else "Search sessions…", maxLines = 1) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = onNewSession,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.faserfFocus(RoundedCornerShape(16.dp)),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(if (de) "Neu" else "New", maxLines = 1, softWrap = false)
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item(key = "auto_route") {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (autoRouteNewTasks) cs.primaryContainer else cs.surfaceContainer,
                    border = BorderStroke(1.dp, if (autoRouteNewTasks) cs.primary else cs.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)).clickable(onClick = onToggleAutoRoute),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Rounded.Bolt, null, tint = if (autoRouteNewTasks) cs.primary else cs.onSurfaceVariant, modifier = Modifier.size(14.dp))
                        Text(
                            text = if (autoRouteNewTasks) "Auto-Route" else (if (de) "Manuell" else "Manual"),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (autoRouteNewTasks) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
            items(projects.take(12), key = { "proj_$it" }) { proj ->
                val active = proj == selectedProject
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (active) cs.secondaryContainer else cs.surfaceContainer,
                    border = BorderStroke(1.dp, if (active) cs.secondary else cs.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)).clickable { onSelectProject(if (active) "" else proj) },
                ) {
                    Text(
                        text = proj,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) cs.onSecondaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        maxLines = 1,
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (paseoWorkers.isNotEmpty()) {
                item(key = "paseo_header") {
                    Text(
                        text = "CODE AGENTS (${paseoWorkers.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                    )
                }
                items(paseoWorkers, key = { "paseo_${it.id}" }) { worker ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cs.surfaceContainer,
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(worker.title, color = cs.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    text = listOfNotNull(worker.status.uppercase(), worker.node.ifBlank { null }, worker.repo.ifBlank { null }).joinToString(" · "),
                                    color = cs.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onStopPaseoWorker(worker.id) }) {
                                Icon(Icons.Rounded.Stop, contentDescription = "Stop worker", tint = cs.error)
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "empty_sessions") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = cs.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(if (de) "Keine Sessions gefunden" else "No sessions yet", color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (de) "Starte einen neuen Task oder prüfe deine Verbindung." else "Tap New to start a task or connect Home Assistant / Hermes Hub.",
                                color = cs.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            } else {
                items(filtered, key = { it.id }) { session ->
                    val selected = session.id == activeSessionId
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = if (selected) cs.primaryContainer.copy(alpha = 0.52f) else cs.surfaceContainer,
                        border = BorderStroke(1.dp, if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier.fillMaxWidth().faserfFocus(RoundedCornerShape(18.dp)).clickable { onSelectSession(session.id) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(session.title.ifBlank { session.id.take(12) }, color = cs.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val meta = listOfNotNull(session.project.ifBlank { null }, session.status.takeIf { it.isNotBlank() && it != "idle" }).joinToString(" · ")
                                if (meta.isNotBlank()) Text(meta, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (session.pinned) Icon(Icons.Rounded.PushPin, null, tint = cs.primary, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }
    }
}
