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
    val type: String, // "launch_app" | "open_continue" | "toggle_ambilight" | "screensaver" | "open_ha" | "open_media"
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
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val openPrefixes = listOf("öffne ", "oeffne ", "offne ", "open ", "starte ", "start ", "launch ", "zeig ", "show ")
    private val playPrefixes = listOf("spiele ", "spiel ", "play ", "schau ", "schauen ", "watch ", "fortsetzen ", "resume ")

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
        if (lower.contains("licht") || lower.contains("light") || lower.contains("wohnzimmer") || lower.contains("lamp")) {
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

        // 2. Continue Watching / Movie resume (check before app launch when play prefix matches)
        playPrefixes.firstOrNull { lower.startsWith(it) }?.let { prefix ->
            val target = lower.removePrefix(prefix).trim()
            val match = bestMatch(target, continueItems)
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
