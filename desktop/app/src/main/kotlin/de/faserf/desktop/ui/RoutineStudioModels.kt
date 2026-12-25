// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import de.faserf.desktop.state.DesktopHubApiClient
import org.json.JSONArray
import org.json.JSONObject

enum class DesktopRoutineTab(val id: String, val label: String) {
    ROUTINES("routines", "Routines"),
    TEMPLATES("templates", "Templates & AI"),
    HEALTH("health", "Log & Health"),
}

data class DesktopRoutineStep(
    val role: String,
    val title: String,
    val summary: String,
    val category: String,
    val rawJson: JSONObject,
)

data class DesktopRoutineRule(
    val id: String,
    val name: String,
    val description: String = "",
    val domain: String = "DEVICE",
    val enabled: Boolean = true,
    val isPreset: Boolean = false,
    val tags: List<String> = emptyList(),
    val triggers: List<JSONObject> = emptyList(),
    val conditions: List<JSONObject> = emptyList(),
    val actions: List<JSONObject> = emptyList(),
    val exitActions: List<JSONObject> = emptyList(),
) {
    fun toWireJson(): JSONObject = JSONObject()
        .put("v", 2)
        .put("id", id)
        .put("name", name)
        .put("description", description)
        .put("domain", domain)
        .put("enabled", enabled)
        .put("is_preset", isPreset)
        .put("tags", JSONArray(tags))
        .put("triggers", JSONArray().apply { triggers.forEach(::put) })
        .put("conditions", JSONArray().apply { conditions.forEach(::put) })
        .put("actions", JSONArray().apply { actions.forEach(::put) })
        .put("exit_actions", JSONArray().apply { exitActions.forEach(::put) })

    companion object {
        fun fromWireJson(obj: JSONObject): DesktopRoutineRule? {
            val id = obj.optString("id").ifBlank { obj.optString("routine_id") }.trim()
            if (id.isEmpty()) return null
            return DesktopRoutineRule(
                id = id,
                name = obj.optString("name", id).ifBlank { id },
                description = obj.optString("description"),
                domain = obj.optString("domain", "DEVICE").uppercase(),
                enabled = obj.optBoolean("enabled", true),
                isPreset = obj.optBoolean("is_preset", false),
                tags = jsonStrings(obj.optJSONArray("tags")),
                triggers = jsonObjects(obj.optJSONArray("triggers")),
                conditions = jsonObjects(obj.optJSONArray("conditions")),
                actions = jsonObjects(obj.optJSONArray("actions")),
                exitActions = jsonObjects(obj.optJSONArray("exit_actions")),
            )
        }

        private fun jsonStrings(arr: JSONArray?): List<String> =
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }

        private fun jsonObjects(arr: JSONArray?): List<JSONObject> =
            if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }
}

data class DesktopRoutineRunLog(
    val id: String,
    val ruleId: String,
    val ruleName: String,
    val status: String,
    val succeeded: Boolean,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class DesktopRoutineSyncState(
    val revision: Long = 0L,
    val online: Boolean = false,
    val syncing: Boolean = false,
    val statusText: String = "Local catalog",
)

/**
 * Human-readable formatter mirroring `de.faserf.automation.AutomationHumanFormatter`
 * for v2 AutomationRule wire payloads so Desktop cards never display raw JSON dumps.
 */
object DesktopRoutineFormatter {
    fun formatTrigger(o: JSONObject): DesktopRoutineStep = when (o.optString("t")) {
        "media_life" -> {
            val k = pretty(o.optString("k", "STARTED"))
            val src = o.optString("src").takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            DesktopRoutineStep("WHEN", "Media Playback", "Media $k$src", "Media", o)
        }
        "sponsorblock" -> {
            val cat = o.optString("cat").ifBlank { "any segment" }
            DesktopRoutineStep("WHEN", "SponsorBlock Skip", "Skipped $cat", "Media", o)
        }
        "sleep_timer" -> DesktopRoutineStep("WHEN", "Sleep Timer", "Sleep timer finished", "Media", o)
        "cast_session" -> {
            val state = if (o.optBoolean("c", true)) "connected" else "disconnected"
            val tg = o.optString("tg").takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            DesktopRoutineStep("WHEN", "Cast Session", "Cast $state$tg", "Media", o)
        }
        "cron" -> DesktopRoutineStep("WHEN", "Time Schedule", "At ${o.optString("expr", "07:30")}", "Schedule", o)
        "alarm" -> DesktopRoutineStep("WHEN", "Alarm Clock", "Alarm ${pretty(o.optString("ev", "RINGING"))}", "Schedule", o)
        "wifi" -> {
            val ssid = o.optString("ssid").ifBlank { "any Wi-Fi" }
            val verb = if (o.optBoolean("inv", false)) "Left Wi-Fi" else "Connected to Wi-Fi"
            DesktopRoutineStep("WHEN", "Wi-Fi Network", "$verb: $ssid", "Network", o)
        }
        "ha" -> DesktopRoutineStep("WHEN", "HA State", "${o.optString("eid")} = ${o.optString("st")}", "Smart Home", o)
        "sensor" -> DesktopRoutineStep("WHEN", "Sensor Gesture", pretty(o.optString("k", "SHAKE")), "Sensors", o)
        "tile" -> DesktopRoutineStep("WHEN", "Quick Tile", "Quick Tile #${o.optInt("slot", 1)}", "Input", o)
        "voice" -> DesktopRoutineStep("WHEN", "Voice Command", "\"${o.optString("ph")}\"", "Assistant", o)
        else -> DesktopRoutineStep("WHEN", pretty(o.optString("t", "trigger")), o.optString("expr", o.optString("id", "Event")), "Automation", o)
    }

    fun formatCondition(o: JSONObject): DesktopRoutineStep = when (o.optString("t")) {
        "time" -> DesktopRoutineStep("IF", "Time Window", "${o.optInt("s", 0)}:00 – ${o.optInt("e", 23)}:00", "Schedule", o)
        "home" -> DesktopRoutineStep("IF", "Home Presence", if (o.optBoolean("v", true)) "At home" else "Away from home", "Location", o)
        "batt" -> DesktopRoutineStep("IF", "Battery Range", "${o.optInt("min", 0)}% – ${o.optInt("max", 100)}%", "Power", o)
        "days" -> DesktopRoutineStep("IF", "Days of Week", "Selected weekdays", "Schedule", o)
        else -> DesktopRoutineStep("IF", pretty(o.optString("t", "condition")), "Condition active", "Guard", o)
    }

    fun formatAction(o: JSONObject, role: String = "THEN"): DesktopRoutineStep = when (o.optString("t")) {
        "play_media" -> {
            val dest = o.optString("dev").takeIf { it.isNotBlank() }?.let { " → $it" }.orEmpty()
            DesktopRoutineStep(role, "Play Media", "Play ${o.optString("mode", "video")}: ${o.optString("uri")}$dest", "Media", o)
        }
        "switch_av_mode" -> DesktopRoutineStep(role, "Audio / Video Mode", "Switch A/V mode: ${pretty(o.optString("mode", "audio"))}", "Media", o)
        "set_eq" -> DesktopRoutineStep(role, "Audio EQ Profile", "Audio EQ: ${pretty(o.optString("profile", "balanced"))}", "Audio", o)
        "ambilight_preset" -> DesktopRoutineStep(role, "Ambilight Preset", "Ambilight: ${pretty(o.optString("preset", "cinema"))}", "Ambilight", o)
        "transfer_cast" -> DesktopRoutineStep(role, "Transfer Cast", "Transfer Cast to ${o.optString("dev", "TV")}", "Media", o)
        "media" -> DesktopRoutineStep(role, "Media Control", pretty(o.optString("a", "PAUSE")), "Media", o)
        "ha" -> {
            val target = o.optString("dev").takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            DesktopRoutineStep(role, "HA Service", "${o.optString("d")}.${o.optString("s")}$target", "Smart Home", o)
        }
        "audio" -> DesktopRoutineStep(role, "Audio & DND", pretty(o.optString("c", "ENABLE_DND")), "Audio", o)
        "dev" -> DesktopRoutineStep(role, "Device Control", "${pretty(o.optString("k"))}: ${o.optString("v")}", "Device", o)
        "notice" -> DesktopRoutineStep(role, "Show Notice", o.optString("m", "Notice"), "Notifications", o)
        "torch" -> DesktopRoutineStep(role, "Flashlight", if (o.optBoolean("on", true)) "Turn on" else "Turn off", "Device", o)
        "sound" -> DesktopRoutineStep(role, "Play Sound", pretty(o.optString("preset", "doorbell_chime")), "Audio", o)
        "dns" -> DesktopRoutineStep(role, "Private DNS", "Mode: ${o.optString("mode", "opportunistic")}", "Network", o)
        else -> DesktopRoutineStep(role, pretty(o.optString("t", "action")), o.optString("m", o.optString("service", "Run action")), "Action", o)
    }

    fun formatRuleSummary(rule: DesktopRoutineRule): String {
        val whenText = rule.triggers.joinToString(" + ") { formatTrigger(it).summary }
        val thenText = rule.actions.take(2).joinToString(", ") { formatAction(it).summary }
        val extra = if (rule.actions.size > 2) " (+${rule.actions.size - 2})" else ""
        return when {
            whenText.isNotBlank() && thenText.isNotBlank() -> "$whenText → $thenText$extra"
            whenText.isNotBlank() -> whenText
            thenText.isNotBlank() -> "$thenText$extra"
            else -> rule.description.ifBlank { rule.name }
        }
    }

    private fun pretty(raw: String): String =
        raw.replace('_', ' ').replace('-', ' ').lowercase().replaceFirstChar { it.uppercase() }
}

object DesktopRoutinePresets {
    fun all(): List<DesktopRoutineRule> = listOf(
        DesktopRoutineRule(
            id = "preset_cinema_movie_start",
            name = "Cinema Movie Start (Lights + Ambilight + EQ)",
            description = "Dim HA lights, switch Ambilight to cinema, and apply cinema EQ when video playback starts after 19:00.",
            domain = "LAUNCHER",
            enabled = false,
            isPreset = true,
            tags = listOf("media", "cinema", "ambilight", "eq"),
            triggers = listOf(JSONObject().put("t", "media_life").put("k", "STARTED").put("src", "video")),
            conditions = listOf(JSONObject().put("t", "time").put("s", 19).put("e", 2)),
            actions = listOf(
                JSONObject().put("t", "ha").put("d", "light").put("s", "turn_on").put("dev", "area.living_room").put("data", JSONObject().put("brightness_pct", 15)),
                JSONObject().put("t", "ambilight_preset").put("preset", "cinema"),
                JSONObject().put("t", "set_eq").put("profile", "cinema"),
            ),
            exitActions = listOf(
                JSONObject().put("t", "ambilight_preset").put("preset", "bias"),
                JSONObject().put("t", "set_eq").put("profile", "balanced"),
            ),
        ),
        DesktopRoutineRule(
            id = "preset_morning_alarm_radio",
            name = "Morning Alarm → Start Music Radio",
            description = "Switches to audio mode, enables vocal clarity EQ, and starts morning radio on alarm dismiss.",
            domain = "LAUNCHER",
            enabled = false,
            isPreset = true,
            tags = listOf("morning", "music", "media", "alarm"),
            triggers = listOf(JSONObject().put("t", "alarm").put("ev", "DISMISSED")),
            actions = listOf(
                JSONObject().put("t", "switch_av_mode").put("mode", "audio"),
                JSONObject().put("t", "set_eq").put("profile", "morning_voice"),
                JSONObject().put("t", "play_media").put("uri", "radio://morning").put("mode", "audio").put("dev", "local"),
            ),
        ),
        DesktopRoutineRule(
            id = "preset_sleep_timer_shutdown",
            name = "Sleep Timer Finished → Dim & Pause",
            description = "Pauses media, disables Ambilight, and enables Do Not Disturb when the sleep timer completes.",
            domain = "LAUNCHER",
            enabled = false,
            isPreset = true,
            tags = listOf("media", "sleep", "ambilight"),
            triggers = listOf(JSONObject().put("t", "sleep_timer")),
            actions = listOf(
                JSONObject().put("t", "media").put("a", "PAUSE"),
                JSONObject().put("t", "ambilight_preset").put("preset", "off"),
                JSONObject().put("t", "audio").put("c", "ENABLE_DND"),
            ),
        ),
        DesktopRoutineRule(
            id = "preset_cast_handoff_cinema",
            name = "Cast Session Connected → Cinema Preset",
            description = "Activates cinema Ambilight and shows a notice when Cast connects.",
            domain = "LAUNCHER",
            enabled = false,
            isPreset = true,
            tags = listOf("cast", "media", "ambilight"),
            triggers = listOf(JSONObject().put("t", "cast_session").put("c", true)),
            actions = listOf(
                JSONObject().put("t", "ambilight_preset").put("preset", "cinema"),
                JSONObject().put("t", "notice").put("m", "Cast session active").put("tv", true),
            ),
        ),
        DesktopRoutineRule(
            id = "preset_sponsorblock_notify",
            name = "SponsorBlock Skip Notice",
            description = "Displays a subtle notification whenever SponsorBlock skips a sponsor segment.",
            domain = "LAUNCHER",
            enabled = false,
            isPreset = true,
            tags = listOf("media", "sponsorblock"),
            triggers = listOf(JSONObject().put("t", "sponsorblock").put("cat", "sponsor")),
            actions = listOf(JSONObject().put("t", "notice").put("m", "Skipped sponsored segment").put("tv", false)),
        ),
    )
}

/** Hub API client for `/api/v1/launcher/routines/{sync,generate,trigger}` with offline fallback. */
class DesktopRoutineService(private val api: DesktopHubApiClient) {
    suspend fun fetchSync(): Pair<DesktopRoutineSyncState, List<DesktopRoutineRule>> {
        val res = api.getJson("/api/v1/launcher/routines/sync")
        val ok = res.optBoolean("ok", false) && !res.optBoolean("offline", false)
        val rev = res.optLong("revision", res.optLong("version", 0L))
        val arr = res.optJSONArray("routines") ?: res.optJSONArray("rules") ?: JSONArray()
        val parsed = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(DesktopRoutineRule::fromWireJson) }
        val state = DesktopRoutineSyncState(
            revision = rev,
            online = ok,
            syncing = false,
            statusText = if (ok) "Synced · rev $rev (${parsed.size} rules)" else "Offline · local templates",
        )
        return state to parsed
    }

    suspend fun pushSync(rules: List<DesktopRoutineRule>, deviceId: String, baseRevision: Long): DesktopRoutineSyncState {
        val body = JSONObject()
            .put("schema_version", 1)
            .put("device_id", deviceId.ifBlank { "desktop_launcher" })
            .put("base_revision", baseRevision)
            .put("force", true)
            .put("rule_count", rules.size)
            .put("routines", JSONArray().apply { rules.forEach { put(it.toWireJson()) } })
        val res = api.putJson("/api/v1/launcher/routines/sync", body)
        val ok = res.optBoolean("ok", false)
        val rev = res.optLong("revision", baseRevision)
        return DesktopRoutineSyncState(
            revision = rev,
            online = ok,
            syncing = false,
            statusText = if (ok) "Synced · rev $rev (${rules.size} rules)" else (res.optString("error").ifBlank { "Sync failed" }),
        )
    }

    suspend fun generateFromPrompt(prompt: String): Pair<DesktopRoutineRule, String> {
        val res = api.postJson("/api/v1/launcher/routines/generate", JSONObject().put("prompt", prompt.trim()))
        val ruleObj = res.optJSONObject("rule") ?: res.optJSONObject("routine")
        val remote = ruleObj?.let(DesktopRoutineRule::fromWireJson)
        if (remote != null) {
            return remote to res.optString("source", "hermes")
        }
        return buildOfflineRule(prompt) to "offline_template"
    }

    suspend fun triggerRule(rule: DesktopRoutineRule, dryRun: Boolean = false): DesktopRoutineRunLog {
        val body = JSONObject()
            .put("routine_id", rule.id)
            .put("rule", rule.toWireJson())
            .put("dry_run", dryRun)
        val res = api.postJson("/api/v1/launcher/routines/trigger", body)
        val ok = res.optBoolean("ok", false)
        val status = res.optString("status", if (ok) (if (dryRun) "dry_run" else "triggered") else "offline")
        val detail = if (ok) "Hub responded: $status" else res.optString("error", "Hub unavailable")
        return DesktopRoutineRunLog(
            id = "${rule.id}_${System.currentTimeMillis()}",
            ruleId = rule.id,
            ruleName = rule.name,
            status = status,
            succeeded = ok,
            detail = detail,
        )
    }

    companion object {
        fun buildOfflineRule(prompt: String): DesktopRoutineRule {
            val text = prompt.trim()
            val low = text.lowercase()
            val triggers = when {
                low.contains("cinema") || low.contains("kino") || low.contains("movie") ->
                    listOf(JSONObject().put("t", "media_life").put("k", "STARTED").put("src", "video"))
                low.contains("sleep") || low.contains("schlaf") -> listOf(JSONObject().put("t", "sleep_timer"))
                low.contains("cast") -> listOf(JSONObject().put("t", "cast_session").put("c", true))
                low.contains("alarm") || low.contains("wecker") -> listOf(JSONObject().put("t", "alarm").put("ev", "RINGING"))
                else -> listOf(JSONObject().put("t", "tile").put("slot", 1))
            }
            val actions = buildList {
                if (low.contains("cinema") || low.contains("kino") || low.contains("ambilight")) {
                    add(JSONObject().put("t", "ambilight_preset").put("preset", "cinema"))
                }
                if (low.contains("eq") || low.contains("cinema") || low.contains("kino")) {
                    add(JSONObject().put("t", "set_eq").put("profile", "cinema"))
                }
                if (low.contains("radio") || low.contains("music") || low.contains("musik")) {
                    add(JSONObject().put("t", "play_media").put("uri", "radio://morning").put("mode", "audio").put("dev", "local"))
                }
                if (low.contains("light") || low.contains("licht")) {
                    add(JSONObject().put("t", "ha").put("d", "light").put("s", "turn_on").put("dev", "area.living_room"))
                }
                if (isEmpty()) add(JSONObject().put("t", "notice").put("m", text.ifBlank { "Routine triggered" }).put("tv", false))
            }
            return DesktopRoutineRule(
                id = "ai_${System.currentTimeMillis()}",
                name = text.take(44).ifBlank { "AI Routine" },
                description = text,
                domain = if (low.contains("light") || low.contains("licht")) "HOME_ASSISTANT" else "LAUNCHER",
                enabled = true,
                tags = listOf("ai-generated"),
                triggers = triggers,
                actions = actions,
            )
        }
    }
}
