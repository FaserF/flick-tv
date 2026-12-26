package de.faserf.hermesjarvis

import de.faserf.hermesjarvis.R
import androidx.compose.ui.res.stringResource
import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.filled.Mic
import java.util.Locale
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Storage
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.EcosystemConfigStore
import de.faserf.hermesjarvis.assistant.HermesSpeechHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

private data class HermesQuickCommand(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val accent: Color,
)

/**
 * Intelligent TV-first Hermes AI & Fleet Command Center:
 *  - Auto-loads a live Home Assistant + Seerr + Hermes + TV Health overview immediately on open
 *  - Live Ecosystem service status strip (HA, MQTT, Media Hub, Hermes, ADB, Ambilight)
 *  - Interactive quick-action chips including Ambilight toggle & real movie picks
 *  - Scrollable insight history cards (last 4 entries) + bottom TV vitals bar
 */
@Composable
fun HermesAgentScreen(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
    ambilightEnabled: Boolean = false,
    onToggleAmbilight: () -> Unit = {},
    installedApps: List<Pair<String, String>> = emptyList(),
    continueItems: List<Pair<String, String>> = emptyList(),
    onLaunchApp: (String) -> Unit = {},
    onOpenContinueUri: (String) -> Unit = {},
    onOpenHaTab: () -> Unit = {},
    onOpenMediaTab: () -> Unit = {},
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onMediaPlayQuery: (String) -> Unit = {},
    onMediaNext: () -> Unit = {},
    onMediaPause: () -> Unit = {},
    onMediaResume: () -> Unit = {},
    onToggleDjMix: (Boolean?) -> Unit = {},
    onCinemaMode: (Boolean?) -> Unit = {},
    onMediaAiPlaylist: (String) -> Unit = {},
    onOpenMusicTab: () -> Unit = {},
    onMediaCastQuery: (String) -> Unit = {},
    onMediaSkipSegment: (String) -> Unit = {},
    onMediaQueueNext: (String) -> Unit = {},
    onCreateRoutine: (String) -> Unit = {},
    onMediaSearchVideo: (String) -> Unit = {},
    onMediaSearchCinema: (String) -> Unit = {},
    topContentInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val context = LocalContext.current
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: Locale.US
    val cfg = configStore.current
    val scope = rememberCoroutineScope()
    val entryFocus = remember { FocusRequester() }
    var vitals by remember { mutableStateOf(JSONObject()) }
    var history by remember { mutableStateOf<List<HermesInsight>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    fun pushInsight(insight: HermesInsight) {
        history = (listOf(insight) + history.filterNot { it.id == insight.id }).take(4)
    }

    fun executeAction(chip: HermesActionChip) {
        when (chip.type) {
            "launch_app" -> onLaunchApp(chip.target)
            "open_continue" -> onOpenContinueUri(chip.target)
            "toggle_ambilight" -> onToggleAmbilight()
            "open_ha" -> onOpenHaTab()
            "open_media" -> onOpenMediaTab()
            "open_music" -> onOpenMusicTab()
            "media_ai_playlist" -> onMediaAiPlaylist(chip.target)
            "media_play_query" -> onMediaPlayQuery(chip.target)
            "media_next" -> onMediaNext()
            "media_pause" -> onMediaPause()
            "media_resume" -> onMediaResume()
            "media_skip_intro", "media_skip_sponsor" -> onMediaNext()
            "media_queue_query" -> onMediaPlayQuery(chip.target)
            "cast_handoff", "search_cinema", "search_video" -> onOpenMediaTab()
            "create_routine" -> {
                runCatching {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse("faserf-app://routines"))
                            .setPackage(context.packageName)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
            "toggle_dj_mix" -> onToggleDjMix(when (chip.target) { "on" -> true; "off" -> false; else -> null })
            "cinema_mode" -> onCinemaMode(when (chip.target) { "on" -> true; "off" -> false; else -> null })
            "cast_handoff", "media_cast_query" -> onMediaCastQuery(chip.target)
            "media_skip_intro" -> onMediaSkipSegment("intro")
            "media_skip_sponsor" -> onMediaSkipSegment("sponsor")
            "media_skip_segment" -> onMediaSkipSegment(chip.target)
            "media_queue_query", "media_queue_next" -> onMediaQueueNext(chip.target)
            "create_routine" -> onCreateRoutine(chip.target)
            "search_video", "media_search_video" -> onMediaSearchVideo(chip.target)
            "search_cinema", "media_search_cinema" -> onMediaSearchCinema(chip.target)
            "screensaver" -> runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    fun handleUserQuery(rawQuery: String) {
        val clean = rawQuery.trim()
        if (clean.isEmpty()) return
        val local = HermesCommandRouter.routeLocalCommand(clean, installedApps, continueItems, ambilightEnabled)
        if (local != null) {
            pushInsight(HermesInsight("cmd_${System.currentTimeMillis()}", local.badge, local.title, local.body, local.accentHex, actions = local.actions))
            if (local.autoExecuted && local.actions.isNotEmpty()) executeAction(local.actions.first())
            return
        }
        busy = true
        scope.launch {
            val movie = HermesIntelligenceClient.fetchMovieInsight(cfg)
            val ai = HermesCommandRouter.askAiFast(cfg, clean, movie.body)
            val actions = continueItems.take(2).map { (t, u) -> HermesActionChip("Resume $t", "open_continue", u) } +
                listOf(HermesActionChip("Movies & TV", "open_media", ""))
            pushInsight(HermesInsight("ai_${System.currentTimeMillis()}", "HERMES AI", clean, ai ?: movie.body, "#A78BFA", actions = actions))
            busy = false
        }
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            val lastQuery = history.firstOrNull { it.badge == "HERMES AI" }?.title.orEmpty()
            if (spoken.isNotBlank() && !HermesSpeechHelper.shouldIgnoreDuplicateResult(spoken, lastQuery, busy)) {
                handleUserQuery(spoken)
            }
        }
    }

    LaunchedEffect(cfg.haUrl, cfg.haToken, cfg.hermesHubUrl, ambilightEnabled) {
        busy = true
        val freshVitals = withContext(Dispatchers.IO) { HermesSystemInspector.getVitals(context) }
        vitals = freshVitals
        val auto = HermesIntelligenceClient.fetchAutoBriefing(cfg, freshVitals, ambilightEnabled)
        if (history.isEmpty() || history.first().badge == "LIVE OVERVIEW") {
            history = listOf(auto) + history.drop(if (history.firstOrNull()?.badge == "LIVE OVERVIEW") 1 else 0)
        }
        busy = false
    }
    LaunchedEffect(onBindFocusAction) {
        onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    val services = remember(cfg, ambilightEnabled) {
        HermesIntelligenceClient.buildServiceHealth(cfg, ambilightEnabled)
    }

    val commands = remember(ambilightEnabled) {
        listOf(
            HermesQuickCommand("voice", "Speak", Icons.Default.Mic, M3ExpressiveTokens.AccentPrimary),
            HermesQuickCommand("briefing", "Refresh Briefing", Icons.Default.Refresh, FaserfDarkColors.Info),
            HermesQuickCommand("lights", "Lights & Rooms", Icons.Default.Lightbulb, FaserfDarkColors.Warn),
            HermesQuickCommand(
                "ambilight",
                if (ambilightEnabled) "Ambilight: ON" else "Ambilight: OFF",
                Icons.Default.AutoAwesome,
                if (ambilightEnabled) FaserfDarkColors.Ok else M3ExpressiveTokens.OnSurfaceSubtle,
            ),
            HermesQuickCommand("movie", "Movie Pick", Icons.Default.Movie, M3ExpressiveTokens.AccentTertiary),
            HermesQuickCommand("fleet", "Fleet Health", Icons.Default.SmartToy, M3ExpressiveTokens.AccentSecondary),
            HermesQuickCommand("handoff", "Handoff", Icons.Default.Cast, M3ExpressiveTokens.AccentPrimary),
            HermesQuickCommand("voice_handoff", "Voice Handoff", Icons.Default.Mic, FaserfDarkColors.Ok),
            HermesQuickCommand("dream", "Screensaver", Icons.Default.Slideshow, M3ExpressiveTokens.AccentDanger),
        )
    }

    fun runCommand(cmd: HermesQuickCommand) {
        when (cmd.id) {
            "voice" -> runCatching {
                val intent = HermesSpeechHelper.applyLowLatencyExtras(
                    Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, activeLocale)
                        .putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask Hermes AI…")
                )
                voiceLauncher.launch(intent)
            }.onFailure {
                pushInsight(HermesInsight("voice_err", "VOICE", "Speech input unavailable", "No speech recognizer installed on this TV.", "#F59E0B"))
            }
            "handoff" -> {
                val ctx = JSONObject()
                    .put("lastBadge", history.firstOrNull()?.badge.orEmpty())
                    .put("lastTitle", history.firstOrNull()?.title.orEmpty())
                    .put("ambilight", ambilightEnabled)
                    .toString()
                HermesHandoffHelper.handoffConversation("hermes-main", "", ctx, "Hermes AI")
            }
            "voice_handoff" -> HermesHandoffHelper.handoffVoiceCall("hermes-main", "Hermes Voice")
            "dream" -> runCatching {
                context.startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .setClassName("com.android.systemui", "com.android.systemui.Somnambulator")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            "ambilight" -> {
                onToggleAmbilight()
                pushInsight(
                    HermesInsight(
                        id = "ambi_${System.currentTimeMillis()}",
                        badge = "AMBILIGHT",
                        title = if (!ambilightEnabled) "Ambilight Enabled" else "Ambilight Disabled",
                        body = if (!ambilightEnabled) "Syncing screen colors to active Home Assistant lights."
                        else "Stopped capture and restored previous light states.",
                        accentHex = if (!ambilightEnabled) "#34D399" else "#94A3B8",
                    ),
                )
            }
            else -> {
                busy = true
                scope.launch {
                    val fresh = withContext(Dispatchers.IO) { HermesSystemInspector.getVitals(context) }
                    vitals = fresh
                    val insight = when (cmd.id) {
                        "briefing" -> HermesIntelligenceClient.fetchAutoBriefing(cfg, fresh, ambilightEnabled)
                        "lights" -> HermesIntelligenceClient.fetchLightsInsight(cfg, ambilightEnabled)
                        "movie" -> HermesIntelligenceClient.fetchMovieInsight(cfg)
                        "fleet" -> HermesIntelligenceClient.buildFleetInsight(cfg, fresh, ambilightEnabled)
                        else -> HermesIntelligenceClient.buildFleetInsight(cfg, fresh, ambilightEnabled)
                    }
                    pushInsight(insight)
                    busy = false
                }
            }
        }
    }

    val cpuPct = vitals.optInt("cpu_percent", 0).coerceIn(0, 100)
    val ramPct = vitals.optInt("ram_used_pct", 0).coerceIn(0, 100)
    val storageFree = vitals.optDouble("storage_free_gb", 0.0)
    val storageTotal = vitals.optDouble("storage_total_gb", 1.0).coerceAtLeast(0.1)
    val storageUsedPct = (((storageTotal - storageFree) / storageTotal) * 100.0).toInt().coerceIn(0, 100)
    val netKbps = vitals.optDouble("net_kbps", 0.0)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 44.dp, end = 44.dp, top = topContentInset + 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header + live status
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(9.dp).background(if (busy) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.AccentPositive, CircleShape))
                    Text(stringResource(R.string.hermes_ai_title), style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.SemiBold)
                    if (busy) Text(stringResource(R.string.hermes_updating), color = FaserfDarkColors.Info, fontSize = 11.sp)
                }
                Text(stringResource(R.string.hermes_overview_sub), color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f), fontSize = 12.sp)
            }
            Surface(
                onClick = onOpenSettings,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.27f), contentColor = Color.White, focusedContainerColor = Color.White, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
                border = ClickableSurfaceDefaults.border(border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.20f)), shape = RoundedCornerShape(999.dp))),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Settings, null, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.hermes_configure), fontSize = 12.5.sp)
                }
            }
        }

        // Ecosystem service health strip
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(services, key = { it.name }) { svc ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f))
                        .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 11.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(7.dp).background(if (svc.ok) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentWarning, CircleShape))
                    Text(svc.name, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
                    Text(svc.detail, color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Quick Command Chips
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
            itemsIndexed(commands, key = { _, c -> c.id }) { idx, cmd ->
                Surface(
                    onClick = { runCommand(cmd) },
                    modifier = if (idx == 0) Modifier.focusRequester(entryFocus) else Modifier,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.40f),
                        contentColor = Color.White,
                        focusedContainerColor = cmd.accent,
                        focusedContentColor = M3ExpressiveTokens.SurfaceBase,
                    ),
                    border = ClickableSurfaceDefaults.border(
                        border = Border(BorderStroke(1.dp, cmd.accent.copy(alpha = 0.45f)), shape = RoundedCornerShape(999.dp)),
                        focusedBorder = Border(BorderStroke(2.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                    ),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Icon(cmd.icon, null, modifier = Modifier.size(16.dp))
                        Text(cmd.label, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Scrollable Insight History Cards
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 4.dp),
        ) {
            items(history, key = { it.id }) { insight ->
                val accent = remember(insight.accentHex) {
                    runCatching { Color(android.graphics.Color.parseColor(insight.accentHex)) }.getOrDefault(M3ExpressiveTokens.AccentPrimary)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.44f))
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(insight.badge, color = accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            Text(insight.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(insight.timestamp, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 10.5.sp)
                    }
                    Text(insight.body, color = FaserfDarkColors.Text, fontSize = 13.sp, lineHeight = 20.sp)
                    if (insight.actions.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                            items(insight.actions, key = { "${insight.id}_${it.label}" }) { chip ->
                                Surface(
                                    onClick = { executeAction(chip) },
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                                    colors = ClickableSurfaceDefaults.colors(containerColor = accent.copy(alpha = 0.22f), contentColor = Color.White, focusedContainerColor = accent, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
                                ) {
                                    Text(chip.label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Bottom TV Vitals Strip
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CompactVitalCard(Icons.Default.Speed, "CPU", "$cpuPct%", cpuPct / 100f, M3ExpressiveTokens.AccentPrimary, Modifier.weight(1f))
            CompactVitalCard(Icons.Default.Memory, "RAM", "$ramPct%", ramPct / 100f, if (ramPct > 85) M3ExpressiveTokens.AccentDanger else M3ExpressiveTokens.AccentSecondary, Modifier.weight(1f))
            CompactVitalCard(Icons.Default.Storage, "Free", "${"%.1f".format(storageFree)} GB", storageUsedPct / 100f, M3ExpressiveTokens.AccentTertiary, Modifier.weight(1f))
            CompactVitalCard(Icons.Default.NetworkCheck, "Net", "${"%.0f".format(netKbps)} kB/s", (netKbps / 2048.0).toFloat().coerceIn(0.05f, 1f), FaserfDarkColors.Warn, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CompactVitalCard(icon: ImageVector, label: String, value: String, progress: Float, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.33f))
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, tint = accent, modifier = Modifier.size(15.dp))
                Text(label, color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 11.sp)
            }
            Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.14f), CircleShape)) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(accent, CircleShape))
        }
    }
}
