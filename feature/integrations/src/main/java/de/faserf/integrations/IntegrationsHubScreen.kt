// SPDX-License-Identifier: MIT
package de.faserf.integrations

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.rounded.CloudOff
import de.faserf.common.FeatureAvailabilityResolver
import de.faserf.common.minios.MiniOsProviderBridge
import java.util.Locale
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.feature.integrations.R
import de.faserf.integration.IntegrationConnector
import de.faserf.integration.IntegrationId
import de.faserf.integration.IntegrationWidgetSnapshot
import de.faserf.integration.PwaLaunchSpec
import de.faserf.integrations.paperless.PaperlessClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Unified Integrations Hub displaying all registered connectors with live Bento metrics,
 * native quick actions (including Paperless document upload), and HA-authenticated embedded PWAs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntegrationsHubScreen(
    configStore: EcosystemConfigStore,
    onOpenVirtualAndroid: (() -> Unit)? = null,
    onConfigureSection: ((String) -> Unit)? = null,
    isTv: Boolean = false,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val registry = remember(configStore) { IntegrationsRegistryFactory.build(context, configStore) }
    val cfg = configStore.current
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.US
    val isDe = remember(activeLocale) { activeLocale.language.equals("de", ignoreCase = true) }
    val connectors = remember(registry, cfg) {
        registry.all().filter { conn ->
            if (!MiniOsProviderBridge.isPluginActive(pluginSlugForIntegration(conn.id.slug))) return@filter false
            if (!cfg.hideUnavailableFeatures) true
            else FeatureAvailabilityResolver.forFeature(cfg, integrationFeatureIdForSlug(conn.id.slug)).available
        }
    }
    var snapshots by remember { mutableStateOf<Map<IntegrationId, IntegrationWidgetSnapshot>>(emptyMap()) }
    var activePwa by remember { mutableStateOf<PwaLaunchSpec?>(null) }

    val paperlessPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val cfg = configStore.current
        val client = PaperlessClient({ cfg.paperlessUrl }, { cfg.paperlessToken })
        if (!client.isConfigured()) {
            Toast.makeText(context, context.getString(R.string.int_paperless_not_configured), Toast.LENGTH_LONG).show()
            return@rememberLauncherForActivityResult
        }
        Toast.makeText(context, context.getString(R.string.int_paperless_uploading), Toast.LENGTH_SHORT).show()
        scope.launch {
            val resultMsg = withContext(Dispatchers.IO) {
                val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val fileName = runCatching {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull() ?: "scan_${System.currentTimeMillis()}"
                val bytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                if (bytes == null || bytes.isEmpty()) {
                    context.getString(R.string.int_paperless_read_failed)
                } else {
                    client.uploadDocument(bytes, fileName, mime, title = fileName.substringBeforeLast('.'))
                        .fold(
                            onSuccess = { context.getString(R.string.int_paperless_uploaded, fileName) },
                            onFailure = { err ->
                                FaserfLogger.w("IntegrationsHub", "Paperless upload failed for $fileName", err)
                                context.getString(R.string.int_paperless_upload_failed, err.message.orEmpty())
                            },
                        )
                }
            }
            Toast.makeText(context, resultMsg, Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(connectors) {
        val loaded = linkedMapOf<IntegrationId, IntegrationWidgetSnapshot>()
        connectors.filter { it.isConfigured() }.forEach { conn ->
            runCatching { conn.fetchWidgetSnapshot() }.getOrNull()?.let { loaded[conn.id] = it }
        }
        snapshots = loaded
    }

    activePwa?.let { spec ->
        HaAuthenticatedPwaView(spec = spec, modifier = modifier, onClose = { activePwa = null })
        return
    }

    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = FaserfEcoAccents.Infra.accent,
    ) {
        FaserfVirtualAppShell(
            title = "Integrations",
            accentColor = FaserfEcoAccents.Infra.accent,
            isTv = isTv,
            onBack = { onBack?.invoke() },
            transparentBackground = true,
            actions = {
                IconButton(onClick = {
                    val stateJson = JSONObject()
                        .put("activePwa", activePwa?.title.orEmpty())
                        .put("connectorCount", connectors.size)
                        .toString()
                    UniversalHandoffBridgeHost.instance?.requestHandoff(
                        UniversalHandoffPayload(
                            kind = HandoffContentKind.VIRTUAL_APP,
                            title = "Integrations",
                            virtualAppId = "integrations",
                            virtualAppRoute = "faserf-app://integrations",
                            virtualAppStateJson = stateJson,
                        ),
                        "Integrations",
                    )
                }) {
                    Icon(Icons.Rounded.Cast, contentDescription = "Handoff Integrations", tint = MaterialTheme.colorScheme.primary)
                }
            },
        ) {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(connectors, key = { it.id.slug }) { conn: IntegrationConnector ->
            val snap = snapshots[conn.id]
            val avail = remember(cfg, conn.id.slug) {
                FeatureAvailabilityResolver.forFeature(cfg, integrationFeatureIdForSlug(conn.id.slug))
            }
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().alpha(if (avail.available) 1f else 0.48f),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(conn.displayName, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(
                                text = if (!avail.available) avail.localizedHint(isDe) else (snap?.subtitle ?: conn.connectionMode.name),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        if (!avail.available) {
                            Icon(Icons.Rounded.CloudOff, contentDescription = avail.localizedHint(isDe), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(
                                text = snap?.badge ?: conn.connectionMode.name,
                                color = if (snap?.isAlert == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (!avail.available && onConfigureSection != null) {
                        OutlinedButton(onClick = { onConfigureSection(avail.settingsSectionId) }) {
                            Text(if (isDe) "Jetzt konfigurieren" else "Configure Now")
                        }
                    }
                    if (!snap?.metrics.isNullOrEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            snap!!.metrics.forEach { metric ->
                                Surface(
                                    color = if (metric.isAlert) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text(
                                        text = "${metric.label}: ${metric.value}",
                                        color = if (metric.isAlert) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        conn.quickActions().take(2).forEach { act ->
                            OutlinedButton(
                                onClick = {
                                    if (conn.id == IntegrationId.VIRTUAL_ANDROID && act.id == "open" && onOpenVirtualAndroid != null) {
                                        onOpenVirtualAndroid()
                                    } else if (conn.id == IntegrationId.PAPERLESS_NGX && act.id == "scan") {
                                        paperlessPicker.launch(arrayOf("application/pdf", "image/*"))
                                    } else {
                                        scope.launch {
                                            val msg = conn.executeQuickAction(act.id)
                                                .fold(
                                                    onSuccess = { it },
                                                    onFailure = { it.message ?: context.getString(R.string.int_action_failed) },
                                                )
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            ) {
                                Text(act.label)
                            }
                        }
                        conn.pwaLaunchSpec()?.let { spec ->
                            Button(onClick = {
                                if (conn.id == IntegrationId.VIRTUAL_ANDROID && onOpenVirtualAndroid != null) {
                                    onOpenVirtualAndroid()
                                } else {
                                    activePwa = spec
                                }
                            }) {
                                Text(stringResource(R.string.int_open_pwa))
                            }
                        }
                    }
                }
            }
        }
            }
        }
    }
}

private fun pluginSlugForIntegration(slug: String): String {
    val s = slug.lowercase()
    return when {
        "paperless" in s -> "paperless"
        "shield" in s -> "shielddns"
        "aegis" in s -> "aegisbot"
        "tailscale" in s -> "tailscale"
        "dbf" in s || "transit" in s -> "dbf-transit"
        "virtual" in s -> "virtual-android"
        "openwrt" in s -> "openwrt"
        "finance" in s -> "finance-hub"
        "morphe" in s -> "morphe"
        "mqtt" in s -> "mqtt-bridge"
        "omni" in s -> "omniroute"
        else -> s
    }
}

private fun integrationFeatureIdForSlug(slug: String): String {
    val s = slug.lowercase()
    return when {
        "paperless" in s -> "paperless"
        "shield" in s -> "shielddns"
        "aegis" in s -> "aegisbot"
        "tailscale" in s -> "tailscale"
        "dbf" in s || "transit" in s -> "dbf"
        "virtual" in s -> "virtual_android"
        "openwrt" in s -> "openwrt"
        "finance" in s -> "finance"
        "morphe" in s -> "morphe"
        "mqtt" in s -> "mqtt"
        "omni" in s -> "omniroute"
        else -> s
    }
}
