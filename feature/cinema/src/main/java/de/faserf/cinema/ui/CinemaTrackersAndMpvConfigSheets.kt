// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.engine.CinemaPlaybackDiagnostics
import de.faserf.cinema.engine.mpv.CinemaSubtitleFontAssets
import de.faserf.cinema.engine.mpv.MpvConfigValidator
import de.faserf.cinemaproto.trackers.ExternalTrackersClient
import de.faserf.cinemaproto.trackers.TrackerAuthConfig
import de.faserf.cinemaproto.trackers.TrackerProvider
import de.faserf.designsystem.tokens.FaserfDarkColors
import kotlinx.coroutines.launch
import java.io.File

/** Scrobble toggle flags persisted alongside external tracker credentials. */
data class TrackerScrobblePreferences(
    val traktEnabled: Boolean = true,
    val anilistEnabled: Boolean = true,
    val malEnabled: Boolean = true,
    val simklEnabled: Boolean = true,
) {
    fun enabledProviders(config: TrackerAuthConfig): Set<TrackerProvider> =
        config.configuredProviders().filter { p ->
            when (p) {
                TrackerProvider.TRAKT -> traktEnabled
                TrackerProvider.ANILIST -> anilistEnabled
                TrackerProvider.MYANIMELIST -> malEnabled
                TrackerProvider.SIMKL -> simklEnabled
            }
        }.toSet()
}

/** Persistent helper storing Trakt, AniList, MyAnimeList, and Simkl credentials & scrobble toggles. */
object ExternalTrackerPrefs {
    private const val PREFS = "cinema_external_trackers"

    fun load(context: Context): TrackerAuthConfig {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return TrackerAuthConfig(
            traktClientId = p.getString("trakt_client_id", null)?.takeIf { it.isNotBlank() },
            traktAccessToken = p.getString("trakt_token", null)?.takeIf { it.isNotBlank() },
            anilistAccessToken = p.getString("anilist_token", null)?.takeIf { it.isNotBlank() },
            malClientId = p.getString("mal_client_id", null)?.takeIf { it.isNotBlank() },
            malAccessToken = p.getString("mal_token", null)?.takeIf { it.isNotBlank() },
            simklClientId = p.getString("simkl_client_id", null)?.takeIf { it.isNotBlank() },
            simklAccessToken = p.getString("simkl_token", null)?.takeIf { it.isNotBlank() },
        )
    }

    fun loadToggles(context: Context): TrackerScrobblePreferences {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return TrackerScrobblePreferences(
            traktEnabled = p.getBoolean("scrobble_trakt", true),
            anilistEnabled = p.getBoolean("scrobble_anilist", true),
            malEnabled = p.getBoolean("scrobble_mal", true),
            simklEnabled = p.getBoolean("scrobble_simkl", true),
        )
    }

    fun save(context: Context, config: TrackerAuthConfig, toggles: TrackerScrobblePreferences = TrackerScrobblePreferences()) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("trakt_client_id", config.traktClientId.orEmpty())
            .putString("trakt_token", config.traktAccessToken.orEmpty())
            .putString("anilist_token", config.anilistAccessToken.orEmpty())
            .putString("mal_client_id", config.malClientId.orEmpty())
            .putString("mal_token", config.malAccessToken.orEmpty())
            .putString("simkl_client_id", config.simklClientId.orEmpty())
            .putString("simkl_token", config.simklAccessToken.orEmpty())
            .putBoolean("scrobble_trakt", toggles.traktEnabled)
            .putBoolean("scrobble_anilist", toggles.anilistEnabled)
            .putBoolean("scrobble_mal", toggles.malEnabled)
            .putBoolean("scrobble_simkl", toggles.simklEnabled)
            .apply()
    }
}

/** Redacts API tokens, Bearer headers, and private IPs before exporting Cinema diagnostics. */
object CinemaDiagnosticsExporter {
    private val TOKEN_REGEX = Regex("""(?i)(api_key|token|authorization|bearer|password|secret)([=:\s]+)([^\s,&"']+)""")
    private val PRIVATE_IP_REGEX = Regex("""\b(?:10\.\d{1,3}|192\.168|100\.64|172\.(?:1[6-9]|2\d|3[01]))\.\d{1,3}\.\d{1,3}\b""")

    fun redactDiagnosticsText(raw: String): String = raw
        .replace(TOKEN_REGEX) { m -> "${m.groupValues[1]}${m.groupValues[2]}<REDACTED>" }
        .replace(PRIVATE_IP_REGEX, "<PRIVATE_IP>")

    fun buildRedactedReport(diagnostics: Map<String, Any>, customMpvConf: String, fontNames: List<String>): String {
        val raw = buildString {
            appendLine("=== FaserF Cinema Diagnostics ===")
            diagnostics.toSortedMap().forEach { (k, v) -> appendLine("$k=$v") }
            appendLine("customFonts=${fontNames.joinToString(",")}")
            appendLine("--- mpv.conf ---")
            appendLine(customMpvConf.ifBlank { "(default)" })
        }
        return redactDiagnosticsText(raw)
    }
}

/**
 * External Trackers linking, per-provider scrobble toggles, and watchlist sync dialog
 * backed by [ExternalTrackersClient].
 */
@Composable
fun ExternalTrackersSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = remember { ExternalTrackerPrefs.load(context) }
    val initToggles = remember { ExternalTrackerPrefs.loadToggles(context) }

    var traktClient by remember { mutableStateOf(initial.traktClientId.orEmpty()) }
    var traktToken by remember { mutableStateOf(initial.traktAccessToken.orEmpty()) }
    var anilistToken by remember { mutableStateOf(initial.anilistAccessToken.orEmpty()) }
    var malClient by remember { mutableStateOf(initial.malClientId.orEmpty()) }
    var malToken by remember { mutableStateOf(initial.malAccessToken.orEmpty()) }
    var simklClient by remember { mutableStateOf(initial.simklClientId.orEmpty()) }
    var simklToken by remember { mutableStateOf(initial.simklAccessToken.orEmpty()) }
    var toggles by remember { mutableStateOf(initToggles) }
    var status by remember { mutableStateOf<String?>(null) }

    fun currentConfig(): TrackerAuthConfig = TrackerAuthConfig(
        traktClientId = traktClient.trim().ifBlank { null },
        traktAccessToken = traktToken.trim().ifBlank { null },
        anilistAccessToken = anilistToken.trim().ifBlank { null },
        malClientId = malClient.trim().ifBlank { null },
        malAccessToken = malToken.trim().ifBlank { null },
        simklClientId = simklClient.trim().ifBlank { null },
        simklAccessToken = simklToken.trim().ifBlank { null },
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text("External Trackers & Scrobble", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TrackerToggleHeader("Trakt Scrobble", toggles.traktEnabled) { toggles = toggles.copy(traktEnabled = it) }
                OutlinedTextField(value = traktClient, onValueChange = { traktClient = it }, label = { Text("Trakt Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = traktToken, onValueChange = { traktToken = it }, label = { Text("Trakt Access Token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                TrackerToggleHeader("AniList Scrobble", toggles.anilistEnabled) { toggles = toggles.copy(anilistEnabled = it) }
                OutlinedTextField(value = anilistToken, onValueChange = { anilistToken = it }, label = { Text("AniList Token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                TrackerToggleHeader("MyAnimeList Scrobble", toggles.malEnabled) { toggles = toggles.copy(malEnabled = it) }
                OutlinedTextField(value = malClient, onValueChange = { malClient = it }, label = { Text("MyAnimeList Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = malToken, onValueChange = { malToken = it }, label = { Text("MyAnimeList Token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                TrackerToggleHeader("Simkl Scrobble", toggles.simklEnabled) { toggles = toggles.copy(simklEnabled = it) }
                OutlinedTextField(value = simklClient, onValueChange = { simklClient = it }, label = { Text("Simkl Client ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = simklToken, onValueChange = { simklToken = it }, label = { Text("Simkl Access Token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(
                    onClick = {
                        val cfg = currentConfig()
                        val active = toggles.enabledProviders(cfg)
                        scope.launch {
                            runCatching { ExternalTrackersClient(cfg).syncWatchlist(active) }
                                .onSuccess { list -> status = "Synced ${list.size} watchlist entries" }
                                .onFailure { status = it.message ?: "Watchlist sync failed" }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Sync Watchlists Now") }
                status?.let { Text(it, color = CinemaColors.Accent, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cfg = currentConfig()
                    ExternalTrackerPrefs.save(context, cfg, toggles)
                    val active = toggles.enabledProviders(cfg)
                    val configured = active.joinToString(", ") { it.wireName }.ifBlank { "none" }
                    scope.launch {
                        val flushed = ExternalTrackersClient(cfg).flushScrobbleQueue(active)
                        status = "Saved ($configured) · Flushed ${flushed.size} queued"
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

/**
 * Validated live `mpv.conf` editor, custom `.ttf`/`.otf` subtitle font importer,
 * and redacted Cinema playback diagnostics exporter.
 */
@Composable
fun MpvConfigEditorDialog(
    initialConfigText: String,
    onApply: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val fontStore = remember(context) { CinemaSubtitleFontAssets.userFontStore(context) }
    var text by remember(initialConfigText) { mutableStateOf(initialConfigText) }
    var validation by remember(text) { mutableStateOf(MpvConfigValidator.validate(text)) }
    var fonts by remember { mutableStateOf(fontStore.listFonts()) }
    var notice by remember { mutableStateOf<String?>(null) }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected font")
            val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "custom_font.ttf" } ?: "custom_font.ttf"
            CinemaSubtitleFontAssets.importUserFont(context, name, bytes).getOrThrow()
        }.onSuccess { imported ->
            fonts = fontStore.listFonts()
            notice = "Imported font ${imported.name}"
        }.onFailure { err ->
            notice = err.message ?: "Font import failed"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.SurfaceElevated,
        title = { Text("mpv.conf, Fonts & Diagnostics", color = CinemaColors.TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it; validation = MpvConfigValidator.validate(it) },
                    label = { Text("Custom mpv.conf (UTF-8)") },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                val statusColor = if (validation.isValid) FaserfDarkColors.Ok else FaserfDarkColors.Warn
                Text(
                    if (validation.isValid) "Valid config (${validation.config.entries.size} options)" else "${validation.skippedCount} skipped line(s)",
                    color = statusColor,
                    fontSize = 12.sp,
                )
                validation.warnings.take(4).forEach { w ->
                    Text("• $w", color = FaserfDarkColors.Warn, fontSize = 11.sp)
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { fontPicker.launch(arrayOf("*/*")) }) { Text("Pick .ttf / .otf") }
                    Text("${fonts.size} custom font(s)", color = CinemaColors.TextMuted, fontSize = 12.sp)
                }
                fonts.take(4).forEach { f ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("• ${f.name}", color = CinemaColors.TextMuted, fontSize = 11.sp)
                        TextButton(onClick = { fontStore.deleteFont(f.name); fonts = fontStore.listFonts() }) {
                            Text("Remove", fontSize = 10.sp)
                        }
                    }
                }

                Surface(shape = RoundedCornerShape(8.dp), color = CinemaColors.Bg, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Diagnostics (redacted)", color = CinemaColors.TextPrimary, fontSize = 12.sp)
                        OutlinedButton(onClick = {
                            val report = CinemaDiagnosticsExporter.buildRedactedReport(
                                diagnostics = CinemaPlaybackDiagnostics.read(context),
                                customMpvConf = text,
                                fontNames = fonts.map { it.name },
                            )
                            clipboard.setText(AnnotatedString(report))
                            notice = "Copied redacted diagnostics (${report.length} chars)"
                        }) { Text("Copy Log", fontSize = 11.sp) }
                    }
                }
                notice?.let { Text(it, color = CinemaColors.Accent, fontSize = 11.sp) }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val confFile = File(context.applicationContext.filesDir, "mpv.conf")
                    MpvConfigValidator.saveConfig(confFile, text)
                    onApply(text)
                    onDismiss()
                },
            ) { Text("Validate & Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun TrackerToggleHeader(label: String, enabled: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = CinemaColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Switch(checked = enabled, onCheckedChange = onToggle)
    }
}
