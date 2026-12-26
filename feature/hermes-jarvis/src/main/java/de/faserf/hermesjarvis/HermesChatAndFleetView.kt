package de.faserf.hermesjarvis

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import de.faserf.hermesjarvis.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

data class CanonicalTopicUi(val slug: String, val badge: String, val title: String)

private val CANONICAL_TOPICS = listOf(
    CanonicalTopicUi("infra", "🛡️ Infra", "Infra & Ops"),
    CanonicalTopicUi("code", "💻 Code", "Code & Architecture"),
    CanonicalTopicUi("smarthome", "🏠 Smart Home", "Smart Home & Media"),
    CanonicalTopicUi("comms", "📬 Comms & Office", "Comms & Office"),
    CanonicalTopicUi("qa", "🔍 QA", "QA & Inspection"),
    CanonicalTopicUi("finance", "💶 Finance", "Finance, Contracts & Shopping"),
    CanonicalTopicUi("devices", "🎮 Devices", "Devices & Gaming PC"),
    CanonicalTopicUi("commute", "🚆 Mobility & Wetter", "Health, Commute & Weather"),
    CanonicalTopicUi("janitor", "🧹 Janitor", "Janitor & Self-Healing"),
    CanonicalTopicUi("assistant", "✨ Assistenz", "Assistenz & Diverses"),
)

private const val CHAT_THREADS_PATH = "/api/v1/chats/threads"
private const val FALLBACK_THREADS_PATH = "/api/v1/threads"

/**
 * Compact Hermes 10-topic chat, SSE sync, expandable details, and Fleet panel.
 */
@Composable
fun HermesChatAndFleetStrip(
    configStore: EcosystemConfigStore,
    modifier: Modifier = Modifier,
) {
    val cfg = configStore.current
    val scope = rememberCoroutineScope()
    val http = remember { FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 8_000) }
    var activeTopic by remember { mutableStateOf(CANONICAL_TOPICS.last()) }
    var statusText by remember { mutableStateOf("Bereit · ${if (cfg.hermesConfigured) "Hermes Hub verbunden" else "Offline-Modus"}") }
    var detailsExpanded by remember { mutableStateOf(false) }
    var resolvedBy by remember { mutableStateOf("") }
    var detailsText by remember { mutableStateOf("Threads synchronisiert über $CHAT_THREADS_PATH (SSE: draft/message/action_sync/pin_update)") }

    LaunchedEffect(cfg.hermesUrl, activeTopic.slug) {
        val baseUrl = cfg.hermesUrl.trimEnd('/')
        if (baseUrl.isBlank()) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val loaded = runCatching {
                val req = Request.Builder().url("$baseUrl$CHAT_THREADS_PATH").build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        val fb = Request.Builder().url("$baseUrl$FALLBACK_THREADS_PATH").build()
                        http.newCall(fb).execute().use { r2 -> if (r2.isSuccessful) r2.body?.string() else null }
                    } else {
                        resp.body?.string()
                    }
                }
            }.getOrNull()
            if (!loaded.isNullOrBlank()) {
                val count = runCatching { JSONObject(loaded).optJSONArray("threads")?.length() ?: 0 }.getOrDefault(0)
                detailsText = "$count Threads aktiv · Topic: ${activeTopic.title} · Live-SSE bereit"
            }
        }
    }

    fun triggerAction(actionId: String, label: String) {
        val baseUrl = cfg.hermesUrl.trimEnd('/')
        resolvedBy = "tv:$label"
        statusText = "Aktion '$label' in ${activeTopic.badge} gesendet."
        if (baseUrl.isBlank()) return
        scope.launch(Dispatchers.IO) {
            val body = JSONObject()
                .put("action_id", actionId)
                .put("resolved_by", "android-tv")
                .toString()
                .toRequestBody("application/json; charset=utf-8".toMediaType())
            runCatching {
                val req = Request.Builder()
                    .url("$baseUrl$CHAT_THREADS_PATH/sp_default_${activeTopic.slug}/actions")
                    .post(body)
                    .build()
                http.newCall(req).execute().use { it.isSuccessful }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(M3ExpressiveTokens.GlassFill)
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(18.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.SmartToy, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.hermes_quick_commands), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (resolvedBy.isNotBlank()) {
                Text("✓ $resolvedBy", color = M3ExpressiveTokens.AccentPositive, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
            CANONICAL_TOPICS.forEach { topic ->
                val selected = topic.slug == activeTopic.slug
                Surface(
                    onClick = {
                        activeTopic = topic
                        resolvedBy = ""
                        statusText = "Thread gewechselt: Hermes · ${topic.title}"
                    },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (selected) M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.67f) else M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.27f),
                        contentColor = Color.White,
                        focusedContainerColor = M3ExpressiveTokens.AccentPrimary,
                        focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.13f)), shape = RoundedCornerShape(999.dp)),
                    ),
                ) {
                    Text(topic.badge, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.20f)).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Default.PushPin, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(14.dp))
            Text("Hermes · ${activeTopic.title}: $statusText", color = M3ExpressiveTokens.OnSurface, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Surface(
                onClick = { detailsExpanded = !detailsExpanded },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.20f), contentColor = FaserfDarkColors.Text),
            ) {
                Icon(if (detailsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null, modifier = Modifier.padding(4.dp).size(16.dp))
            }
        }
        if (detailsExpanded) {
            Text(detailsText, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 6.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            listOf("fb:up" to "👍 Hilfreich", "fb:snooze_2h" to "⏰ 2h Snooze", "ack:status" to "✓ Status").forEach { (id, label) ->
                Surface(
                    onClick = { triggerAction(id, label) },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.27f), contentColor = FaserfDarkColors.Text, focusedContainerColor = M3ExpressiveTokens.AccentPrimary, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
                ) {
                    Text(label, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                }
            }
            Surface(
                onClick = {
                    val ctx = JSONObject().put("topic", activeTopic.slug).put("status", statusText).put("resolvedBy", resolvedBy).toString()
                    HermesHandoffHelper.handoffConversation("sp_default_${activeTopic.slug}", "", ctx, "Hermes · ${activeTopic.title}")
                },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.27f), contentColor = FaserfDarkColors.Info, focusedContainerColor = M3ExpressiveTokens.AccentPrimary, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Cast, null, modifier = Modifier.size(13.dp))
                    Text(stringResource(R.string.hj_handoff), fontSize = 11.sp)
                }
            }
            Surface(
                onClick = { HermesHandoffHelper.handoffVoiceCall("sp_default_${activeTopic.slug}") },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.27f), contentColor = FaserfDarkColors.Ok, focusedContainerColor = FaserfDarkColors.Ok, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Mic, null, modifier = Modifier.size(13.dp))
                    Text(stringResource(R.string.hj_voice_handoff), fontSize = 11.sp)
                }
            }
            Surface(
                onClick = { HermesHandoffHelper.triggerContinuityCamera("camera") },
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.27f), contentColor = M3ExpressiveTokens.AccentTertiary, focusedContainerColor = M3ExpressiveTokens.AccentTertiary, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
            ) {
                Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.Videocam, null, modifier = Modifier.size(13.dp))
                    Text(stringResource(R.string.hj_cam), fontSize = 11.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FleetMiniCard(Icons.Default.Memory, "Primary VM", "24/7 Aktiv", M3ExpressiveTokens.AccentPositive, Modifier.weight(1f))
            FleetMiniCard(Icons.Default.Computer, "Build Worker", "Auto-WoL DinD", M3ExpressiveTokens.AccentPrimary, Modifier.weight(1f))
            FleetMiniCard(Icons.Default.Schedule, "Cron Jobs", "Über Hub gesteuert", M3ExpressiveTokens.AccentTertiary, Modifier.weight(1f))
        }
    }
}

@Composable
private fun FleetMiniCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.20f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).background(accent, CircleShape))
        Icon(icon, null, tint = accent, modifier = Modifier.size(16.dp))
        Column {
            Text(title, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.sp)
        }
    }
}
