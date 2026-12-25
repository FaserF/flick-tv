package de.faserf.hermesjarvis

import de.faserf.common.FaserfRuntimeConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class HermesActionChip(
    val label: String,
    val type: String, // "launch_app" | "open_continue" | "toggle_ambilight" | "screensaver" | "open_ha" | "open_media" | "open_music" | "media_ai_playlist" | "media_play_query" | "media_next" | "media_pause" | "media_resume" | "toggle_dj_mix" | "cinema_mode"
    val target: String = "",
)

data class HermesCommandResult(
    val badge: String,
    val title: String,
    val body: String,
    val accentHex: String = "#38BDF8",
    val actions: List<HermesActionChip> = emptyList(),
    val autoExecuted: Boolean = false,
)

/**
 * Fast, bilingual (DE + EN) local intent router + strict-timeout AI fallback for Hermes AI.
 * Common TV actions (open app, resume movie/show, ambilight, screensaver, lights) execute
 * in < 50ms locally without waiting on any remote LLM round-trip.
 */
object HermesCommandRouter {
    private val http by lazy {
        de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000)
    }

    private val openPrefixes = listOf("öffne ", "oeffne ", "offne ", "open ", "starte ", "start ", "launch ", "zeig ", "show ")
    private val playPrefixes = listOf("spiele ", "spiel ", "play ", "schau ", "schauen ", "watch ", "fortsetzen ", "resume ")
    private val musicPrefixes = listOf("musik ", "music ")
    private val pausePhrases = setOf("pause", "pausieren", "stop musik", "musik stop", "musik pause", "stop music", "pause music", "halt")
    private val resumePhrases = setOf("weiter spielen", "weiterspielen", "resume", "fortsetzen", "weiter abspielen", "play again")
    private val nextPhrases = setOf("nächster track", "naechster track", "nächster song", "naechster song", "nächstes lied", "naechstes lied", "next song", "next track", "skip", "weiter", "überspringen", "ueberspringen")
    private val offRegex = Regex("\\b(aus|off|stop|deaktivier\\w*|disable)\\b")
    private val onRegex = Regex("\\b(an|ein|on|start|aktivier\\w*|enable)\\b")
    private val aiPlaylistPrefixes = listOf(
        "mach mir eine ", "mache mir eine ", "mach mir ein ", "mache mir ein ",
        "mach mir ne ", "mache mir ne ", "mach mir ", "mache mir ",
        "mach eine ", "mache eine ", "mach ein ", "mache ein ", "mach ne ", "mache ne ",
        "erstelle mir eine ", "erstell mir eine ", "erstelle mir ein ", "erstell mir ein ",
        "erstelle mir ne ", "erstell mir ne ", "erstelle mir ", "erstell mir ",
        "erstelle eine ", "erstell eine ", "erstelle ein ", "erstell ein ",
        "erstelle ne ", "erstell ne ", "erstelle ", "erstell ",
        "make me the ", "make me an ", "make me a ", "make me ",
        "generate the ", "generate an ", "generate a ", "generate ",
        "create the ", "create an ", "create a ", "create ",
        "make the ", "make an ", "make a ", "make ",
    )
    private val musicRecPhrases = setOf(
        "spotify empfehlungen",
        "musik vorschläge",
        "musik vorschlaege",
        "musik empfehlungen",
        "musikempfehlungen",
        "music recommendations",
    )

    fun routeLocalCommand(
        rawQuery: String,
        installedApps: List<Pair<String, String>>,
        continueItems: List<Pair<String, String>>,
        ambilightEnabled: Boolean,
    ): HermesCommandResult? {
        val q = rawQuery.trim()
        if (q.isBlank()) return null
        val lower = q.lowercase(Locale.ROOT)

        // 1. Ambilight / Lights / Screensaver instant actions
        if (lower.contains("ambilight")) {
            val turnOn = when {
                lower.contains("aus") || lower.contains("off") || lower.contains("stop") -> false
                lower.contains("an") || lower.contains("ein") || lower.contains("on") || lower.contains("start") -> true
                else -> !ambilightEnabled
            }
            return HermesCommandResult(
                badge = "INSTANT ACTION",
                title = if (turnOn) "Ambilight eingeschaltet" else "Ambilight ausgeschaltet",
                body = if (turnOn) "Bildschirm-Farben werden mit deinen aktiven Lichtern synchronisiert."
                else "Sync gestoppt und vorherige Lichtzustände wiederhergestellt.",
                accentHex = if (turnOn) "#34D399" else "#94A3B8",
                actions = listOf(HermesActionChip(if (turnOn) "Ambilight OFF" else "Ambilight ON", "toggle_ambilight", "")),
                autoExecuted = true,
            )
        }
        if (lower.contains("screensaver") || lower.contains("bildschirmschoner") || lower.contains("kiosk")) {
            return HermesCommandResult(
                badge = "INSTANT ACTION",
                title = "Screensaver wird gestartet",
                body = "Starte Home Assistant Kiosk-Screensaver direkt auf dem TV.",
                accentHex = "#FB7185",
                actions = listOf(HermesActionChip("Screensaver", "screensaver", "")),
                autoExecuted = true,
            )
        }
        // 1a-ext. Explicit Routine Studio, Cast Handoff, Skip Intro/Sponsor, Queue & Video/Cinema Search
        val extended = HermesMediaCommandParser.parseExtendedIntent(q, lower)
        if (extended != null) return extended
        if (!lower.contains("routine") && !lower.contains("regel") && (lower.contains("licht") || lower.contains("light") || lower.contains("wohnzimmer") || lower.contains("lamp"))) {
            return HermesCommandResult(
                badge = "SMART HOME",
                title = "Home Assistant Steuerung",
                body = "Öffne den Home-Assistant-Tab für Räume, Lichter und Szenen.",
                accentHex = "#FBBF24",
                actions = listOf(
                    HermesActionChip("Open Lights", "open_ha", ""),
                    HermesActionChip(if (ambilightEnabled) "Ambilight OFF" else "Ambilight ON", "toggle_ambilight", ""),
                ),
            )
        }

        // 1b. Fast DJ AutoMix & Cinema Mode toggles (< 10ms local)
        if (lower.contains("dj automix") || lower.contains("dj mix") || lower.contains("dj-mix")) {
            val state = parseOnOff(lower)
            val title = when (state) {
                "on" -> "DJ AutoMix aktiviert"
                "off" -> "DJ AutoMix deaktiviert"
                else -> "DJ AutoMix umgeschaltet"
            }
            return HermesCommandResult(
                badge = "AI DJ",
                title = title,
                body = "Nahtlose Beat- & Crossfade-Übergänge im Media Hub.",
                accentHex = "#2DD4BF",
                actions = listOf(HermesActionChip(if (state == "off") "DJ Mix OFF" else "DJ Mix ON", "toggle_dj_mix", state)),
                autoExecuted = true,
            )
        }
        if (lower.contains("kino modus") || lower.contains("kinomodus") || lower.contains("cinema mode")) {
            val state = parseOnOff(lower)
            val title = when (state) {
                "on" -> "Kino-Modus aktiviert"
                "off" -> "Kino-Modus deaktiviert"
                else -> "Kino-Modus umgeschaltet"
            }
            return HermesCommandResult(
                badge = "CINEMA MODE",
                title = title,
                body = "Licht dimmen & Ambilight für Filmabend anpassen.",
                accentHex = "#F59E0B",
                actions = listOf(HermesActionChip(if (state == "off") "Cinema OFF" else "Cinema ON", "cinema_mode", state)),
                autoExecuted = true,
            )
        }

        // 1c. Fast Media transport voice intents
        if (pausePhrases.contains(lower)) {
            return HermesCommandResult(
                badge = "MEDIA",
                title = "Wiedergabe pausiert",
                body = "Aktuelle Musik- oder Stream-Wiedergabe pausiert.",
                accentHex = "#94A3B8",
                actions = listOf(HermesActionChip("Pause", "media_pause", "")),
                autoExecuted = true,
            )
        }
        if (resumePhrases.contains(lower)) {
            return HermesCommandResult(
                badge = "MEDIA",
                title = "Wiedergabe fortgesetzt",
                body = "Setze die zuletzt aktive Wiedergabe sofort fort.",
                accentHex = "#34D399",
                actions = listOf(HermesActionChip("Resume", "media_resume", "")),
                autoExecuted = true,
            )
        }
        if (nextPhrases.contains(lower)) {
            return HermesCommandResult(
                badge = "AI DJ",
                title = "Nächster Track",
                body = "Springe direkt zum nächsten Titel in der Queue.",
                accentHex = "#38BDF8",
                actions = listOf(HermesActionChip("Next Track", "media_next", "")),
                autoExecuted = true,
            )
        }

        // 1d. Fast AI Music Playlist & Recommendation intents (< 10ms, BEFORE musicPrefixes / async section)
        val playlistMood = if (lower.endsWith("playlist")) {
            aiPlaylistPrefixes.firstOrNull { lower.startsWith(it) }?.let { prefix ->
                val rest = q.substring(prefix.length).trim()
                if (rest.length > "playlist".length && rest[rest.length - "playlist".length - 1].isWhitespace()) {
                    rest.dropLast("playlist".length).trim().takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        } else {
            null
        }
        if (playlistMood != null) {
            return HermesCommandResult(
                badge = "AI DJ PLAYLIST",
                title = "AI Mix · $playlistMood",
                body = "Erstelle eine personalisierte $playlistMood-Playlist im Music-Tab.",
                accentHex = "#A78BFA",
                actions = listOf(HermesActionChip("Play $playlistMood Mix", "media_ai_playlist", playlistMood)),
                autoExecuted = true,
            )
        }
        if (musicRecPhrases.contains(lower)) {
            return HermesCommandResult(
                badge = "MUSIC DISCOVERY",
                title = "Musik-Empfehlungen",
                body = "Öffne AI Smart Picks & Spotify Discovery im Music-Tab.",
                accentHex = "#22C55E",
                actions = listOf(HermesActionChip("Open Music", "open_music", "")),
                autoExecuted = true,
            )
        }

        // 2. Continue Watching / Movie resume OR DJ Music Play Query
        playPrefixes.firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val targetRaw = q.substring(prefix.length).trim()
            val targetLower = targetRaw.lowercase(Locale.ROOT)
            val match = bestMatch(targetLower, continueItems)
            if (match != null) {
                return HermesCommandResult(
                    badge = "NOW PLAYING",
                    title = "Starte ${match.first}",
                    body = "Setze die Wiedergabe direkt über Continue Watching fort.",
                    accentHex = "#818CF8",
                    actions = listOf(HermesActionChip("Resume ${match.first}", "open_continue", match.second)),
                    autoExecuted = true,
                )
            }
            if (targetRaw.isNotBlank() && (prefix == "spiel " || prefix == "spiele " || prefix == "play ")) {
                return HermesCommandResult(
                    badge = "AI DJ",
                    title = "Spiele \"$targetRaw\"",
                    body = "Suche und starte den Track sofort im Media Hub.",
                    accentHex = "#2DD4BF",
                    actions = listOf(HermesActionChip("Play $targetRaw", "media_play_query", targetRaw)),
                    autoExecuted = true,
                )
            }
        }
        musicPrefixes.firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val targetRaw = q.substring(prefix.length).trim()
            if (targetRaw.isNotBlank()) {
                return HermesCommandResult(
                    badge = "AI DJ",
                    title = "Musik: \"$targetRaw\"",
                    body = "Starte Suche & Wiedergabe im Media Hub.",
                    accentHex = "#2DD4BF",
                    actions = listOf(HermesActionChip("Play $targetRaw", "media_play_query", targetRaw)),
                    autoExecuted = true,
                )
            }
        }
        if (lower.contains("weiter schauen") || lower.contains("continue watching") || lower.contains("resume")) {
            val first = continueItems.firstOrNull()
            if (first != null) {
                return HermesCommandResult(
                    badge = "CONTINUE WATCHING",
                    title = "Weiter mit ${first.first}",
                    body = "Zuletzt pausierter Titel sofort bereit.",
                    accentHex = "#818CF8",
                    actions = continueItems.take(3).map { (title, uri) -> HermesActionChip(title, "open_continue", uri) },
                    autoExecuted = lower.contains("weiter schauen"),
                )
            }
        }

        // 3. Installed app launch
        val appQuery = openPrefixes.firstOrNull { lower.startsWith(it) }?.let { lower.removePrefix(it).trim() } ?: lower
        if (appQuery.length >= 2) {
            val appMatch = bestMatch(appQuery, installedApps)
            val explicitOpen = openPrefixes.any { lower.startsWith(it) }
            if (appMatch != null && (explicitOpen || appMatch.first.equals(appQuery, ignoreCase = true))) {
                return HermesCommandResult(
                    badge = "APP LAUNCH",
                    title = "Öffne ${appMatch.first}",
                    body = "Lokal in < 50 ms gefunden und direkt gestartet.",
                    accentHex = "#38BDF8",
                    actions = listOf(HermesActionChip("Open ${appMatch.first}", "launch_app", appMatch.second)),
                    autoExecuted = true,
                )
            }
        }

        // 4. Recommendation intent handled by async personalized recommender
        if (lower.contains("empfehl") || lower.contains("recommend") || lower.contains("was soll ich") ||
            lower.contains("film") || lower.contains("movie") || lower.contains("serie") || lower.contains("show")
        ) {
            return null
        }

        return null
    }

    private fun parseOnOff(lower: String): String = when {
        offRegex.containsMatchIn(lower) -> "off"
        onRegex.containsMatchIn(lower) -> "on"
        else -> ""
    }

    private fun bestMatch(needle: String, candidates: List<Pair<String, String>>): Pair<String, String>? {
        val clean = needle.trim().lowercase(Locale.ROOT)
        if (clean.isBlank()) return null
        return candidates.firstOrNull { it.first.equals(clean, ignoreCase = true) }
            ?: candidates.firstOrNull { it.first.lowercase(Locale.ROOT).startsWith(clean) }
            ?: candidates.firstOrNull { it.first.lowercase(Locale.ROOT).contains(clean) }
            ?: candidates.firstOrNull { clean.contains(it.first.lowercase(Locale.ROOT)) && it.first.length >= 3 }
    }

    suspend fun askAiFast(
        cfg: FaserfRuntimeConfig,
        query: String,
        contextSummary: String,
    ): String? = withContext(Dispatchers.IO) {
        val base = cfg.omniRouteUrl.trimEnd('/')
        val apiKey = cfg.omniRouteApiKey.trim()
        if (base.isNotBlank()) {
            val reply = runCatching {
                val payload = JSONObject()
                    .put("model", "auto/fast")
                    .put("max_tokens", 160)
                    .put(
                        "messages",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("role", "system")
                                    .put("content", "You are Hermes TV Assistant. Reply concisely in <= 3 short bullet lines matching the user's language (DE/EN). Context: $contextSummary"),
                            )
                            .put(JSONObject().put("role", "user").put("content", query)),
                    )
                val req = Request.Builder()
                    .url("$base/chat/completions")
                    .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    JSONObject(resp.body?.string().orEmpty())
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content")
                        ?.trim()
                }
            }.getOrNull()
            if (!reply.isNullOrBlank()) return@withContext reply
        }
        null
    }
}
