// SPDX-License-Identifier: MIT
package app.flick.tv.diagnostics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.R
import app.flick.tv.phone.LauncherShapeTokens
import de.faserf.issuereporter.IssueAuthMethod
import de.faserf.issuereporter.IssueDraft
import de.faserf.issuereporter.IssueReportMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IssueReporterSettingsScreen(
    onBack: () -> Unit,
    onMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reporter = remember { LauncherIssueReporterBridge.get(context) }

    var cfg by remember { mutableStateOf(reporter.getConfig()) }
    var drafts by remember { mutableStateOf(reporter.listDrafts()) }
    var inspectingDraft by remember { mutableStateOf<IssueDraft?>(null) }

    fun save(next: de.faserf.issuereporter.IssueReporterConfig) {
        cfg = next
        reporter.updateConfig(next)
    }

    inspectingDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = { inspectingDraft = null },
            shape = LauncherShapeTokens.Dialog,
            title = { Text(draft.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Text(
                    text = draft.body.take(1200),
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                Button(
                    shape = LauncherShapeTokens.Pill,
                    onClick = {
                        val id = draft.id
                        inspectingDraft = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { reporter.submitDraft(id) }
                            drafts = reporter.listDrafts()
                            onMessage(res.message.ifBlank { res.status.name })
                        }
                    },
                ) { Text(stringResource(R.string.issue_reporter_submit)) }
            },
            dismissButton = {
                TextButton(onClick = { inspectingDraft = null }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1221))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
                Icon(Icons.Rounded.BugReport, contentDescription = null, tint = Color(0xFFFBBF24))
                Text(
                    text = stringResource(R.string.issue_reporter_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
            }
        }

        item {
            Card(
                shape = LauncherShapeTokens.CardLarge,
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.issue_reporter_opt_in),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = cfg.enabled, onCheckedChange = { save(cfg.copy(enabled = it)) })
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = Color(0xFF34D399))
                        Text(
                            text = stringResource(R.string.issue_reporter_disclosure),
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFFCBD5E1),
                        )
                    }
                }
            }
        }

        item {
            Card(
                shape = LauncherShapeTokens.CardLarge,
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.issue_reporter_mode), color = Color.White, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IssueReportMode.entries.forEach { m ->
                            FilterChip(
                                selected = cfg.mode == m,
                                onClick = { save(cfg.copy(mode = m)) },
                                label = { Text(m.name.replace("_", " ")) },
                            )
                        }
                    }
                    Text(stringResource(R.string.issue_reporter_auth), color = Color.White, fontWeight = FontWeight.SemiBold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IssueAuthMethod.entries.forEach { a ->
                            FilterChip(
                                selected = cfg.authMethod == a,
                                onClick = { save(cfg.copy(authMethod = a)) },
                                label = { Text(a.name.replace("_", " ")) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = cfg.repo,
                        onValueChange = { save(cfg.copy(repo = it)) },
                        label = { Text(stringResource(R.string.issue_reporter_repo)) },
                        singleLine = true,
                        shape = LauncherShapeTokens.Tile,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    when (cfg.authMethod) {
                        IssueAuthMethod.HERMES_RELAY -> {
                            OutlinedTextField(
                                value = cfg.relayUrl,
                                onValueChange = { save(cfg.copy(relayUrl = it)) },
                                label = { Text(stringResource(R.string.issue_reporter_relay_url)) },
                                singleLine = true,
                                shape = LauncherShapeTokens.Tile,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = cfg.relayToken,
                                onValueChange = { save(cfg.copy(relayToken = it)) },
                                label = { Text(stringResource(R.string.issue_reporter_relay_token)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                shape = LauncherShapeTokens.Tile,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        IssueAuthMethod.GITHUB_APP -> {
                            OutlinedTextField(
                                value = cfg.githubAppId,
                                onValueChange = { save(cfg.copy(githubAppId = it)) },
                                label = { Text(stringResource(R.string.issue_reporter_app_id)) },
                                singleLine = true,
                                shape = LauncherShapeTokens.Tile,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = cfg.githubInstallationId,
                                onValueChange = { save(cfg.copy(githubInstallationId = it)) },
                                label = { Text(stringResource(R.string.issue_reporter_install_id)) },
                                singleLine = true,
                                shape = LauncherShapeTokens.Tile,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = cfg.githubPrivateKeyPem,
                                onValueChange = { save(cfg.copy(githubPrivateKeyPem = it)) },
                                label = { Text(stringResource(R.string.issue_reporter_pem)) },
                                minLines = 3,
                                visualTransformation = PasswordVisualTransformation(),
                                shape = LauncherShapeTokens.Tile,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        IssueAuthMethod.GITHUB_TOKEN -> {
                            OutlinedTextField(
                                value = cfg.githubToken,
                                onValueChange = { save(cfg.copy(githubToken = it)) },
                                label = { Text(stringResource(R.string.issue_reporter_pat)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                shape = LauncherShapeTokens.Tile,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Button(
                        shape = LauncherShapeTokens.Pill,
                        onClick = {
                            val res = reporter.runSelfTest()
                            inspectingDraft = res.draft
                            onMessage(res.message)
                        },
                    ) { Text(stringResource(R.string.issue_reporter_self_test)) }
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.issue_reporter_drafts, drafts.size),
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                fontWeight = FontWeight.Bold,
            )
        }

        items(drafts, key = { it.id }) { draft ->
            Card(
                shape = LauncherShapeTokens.Group,
                colors = CardDefaults.cardColors(containerColor = Color(0xFF151F33)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(draft.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${draft.severity.name} · ${draft.fingerprint}", color = Color(0xFF94A3B8), style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(shape = LauncherShapeTokens.Pill, onClick = { inspectingDraft = draft }) {
                        Text(stringResource(R.string.issue_reporter_submit))
                    }
                    TextButton(onClick = {
                        reporter.dismissDraft(draft.id)
                        drafts = reporter.listDrafts()
                    }) { Text(stringResource(R.string.issue_reporter_dismiss), color = Color(0xFFF87171)) }
                }
            }
        }
    }
}
