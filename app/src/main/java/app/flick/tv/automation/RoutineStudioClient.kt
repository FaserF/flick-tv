// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import android.content.Context
import de.faserf.automation.ActionSpec
import de.faserf.automation.AlarmEventKind
import de.faserf.automation.AudioControlKind
import de.faserf.automation.AutomationDomain
import de.faserf.automation.AutomationRule
import de.faserf.automation.DeviceControlKind
import de.faserf.automation.MediaLifecycleKind
import de.faserf.automation.RoutineFleetSyncCodec
import de.faserf.automation.RoutineFleetSyncEnvelope
import de.faserf.automation.SensorGestureKind
import de.faserf.automation.TriggerSpec
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

enum class FleetSyncPhase {
    IDLE,
    SYNCING,
    SYNCED,
    OFFLINE,
    ERROR,
}

data class FleetSyncStatus(
    val phase: FleetSyncPhase = FleetSyncPhase.IDLE,
    val revision: Long = 0L,
    val lastSyncedAtMs: Long = 0L,
    val ruleCount: Int = 0,
    val message: String = "",
) {
    val isHealthy: Boolean get() = phase == FleetSyncPhase.SYNCED
    fun compactLabel(): String = when (phase) {
        FleetSyncPhase.SYNCING -> "Syncing…"
        FleetSyncPhase.SYNCED -> "Fleet r$revision"
        FleetSyncPhase.OFFLINE -> "Local only"
        FleetSyncPhase.ERROR -> "Sync retry"
        FleetSyncPhase.IDLE -> "Fleet ready"
    }
}

data class AiRoutineGenerationResult(
    val rule: AutomationRule,
    val source: String,
    val usedFallback: Boolean,
)

data class FleetSyncResponse(
    val ok: Boolean,
    val revision: Long,
    val rules: List<AutomationRule>,
    val message: String,
)

/**
 * Hub API client + pure offline helpers for Routine Studio v10:
 * - Hermes AI Natural-Language Generator (`POST /api/v1/launcher/routines/generate`) with offline fallback
 * - Fleet Sync (`GET`/`PUT /api/v1/launcher/routines/sync`) backed by [RoutineFleetSyncCodec]
 */
object RoutineStudioClient {
    private val httpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 15_000)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun generateRoutine(
        context: Context,
        prompt: String,
        domainHint: String = "",
    ): AiRoutineGenerationResult = withContext(Dispatchers.IO) {
        val trimmed = prompt.trim()
        val cfg = EcosystemConfigStore.get(context).current
        val baseUrl = cfg.hermesHubUrl.ifBlank { cfg.mediaHubUrl }.trim().trimEnd('/')
        val token = cfg.hermesToken.ifBlank { cfg.mediaHubToken }.trim()

        if (baseUrl.isNotBlank()) {
            val remote = runCatching {
                val payload = JSONObject()
                    .put("prompt", trimmed)
                    .apply { if (domainHint.isNotBlank()) put("domain", domainHint) }
                val req = Request.Builder()
                    .url("$baseUrl/api/v1/launcher/routines/generate")
                    .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer $token") }
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = JSONObject(resp.body?.string().orEmpty())
                    val ruleObj = body.optJSONObject("rule") ?: body.optJSONObject("routine") ?: return@use null
                    val parsed = decodeSingleRuleJson(ruleObj) ?: return@use null
                    AiRoutineGenerationResult(
                        rule = parsed,
                        source = body.optString("source", "hermes"),
                        usedFallback = body.optBoolean("fallback", false),
                    )
                }
            }.getOrNull()
            if (remote != null) return@withContext remote
        }

        AiRoutineGenerationResult(
            rule = buildOfflineGeneratedRule(trimmed),
            source = "offline_template",
            usedFallback = true,
        )
    }

    suspend fun syncWithFleet(
        context: Context,
        localRules: List<AutomationRule>,
        currentRevision: Long,
        pushLocal: Boolean = true,
    ): FleetSyncResponse = withContext(Dispatchers.IO) {
        val cfg = EcosystemConfigStore.get(context).current
        val baseUrl = cfg.hermesHubUrl.ifBlank { cfg.mediaHubUrl }.trim().trimEnd('/')
        val token = cfg.hermesToken.ifBlank { cfg.mediaHubToken }.trim()
        val deviceId = cfg.deviceId.ifBlank { "android_launcher" }

        if (baseUrl.isBlank()) {
            return@withContext FleetSyncResponse(false, currentRevision, localRules, "Hub URL not configured")
        }

        runCatching {
            val getReq = Request.Builder()
                .url("$baseUrl/api/v1/launcher/routines/sync")
                .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer $token") }
                .get()
                .build()
            val pulled = httpClient.newCall(getReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                decodeSyncResponse(resp.body?.string().orEmpty())
            }
            val merged = mergeRules(localRules, pulled?.rules.orEmpty())
            val serverRev = pulled?.revision ?: currentRevision

            if (!pushLocal) {
                return@runCatching FleetSyncResponse(
                    ok = pulled != null,
                    revision = serverRev,
                    rules = merged,
                    message = if (pulled != null) "Pulled rev $serverRev (${merged.size} rules)" else "Pull failed",
                )
            }

            val bodyJson = encodeSyncRequestJson(
                rules = merged,
                deviceId = deviceId,
                revision = serverRev,
                timestampMs = System.currentTimeMillis(),
            )
            val putReq = Request.Builder()
                .url("$baseUrl/api/v1/launcher/routines/sync")
                .apply { if (token.isNotBlank()) addHeader("Authorization", "Bearer $token") }
                .put(bodyJson.toRequestBody(jsonMediaType))
                .build()
            httpClient.newCall(putReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    FleetSyncResponse(false, serverRev, merged, "HTTP ${resp.code}")
                } else {
                    val obj = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                    val nextRev = obj.optLong("revision", serverRev + 1L)
                    FleetSyncResponse(true, nextRev, merged, "Synced rev $nextRev (${merged.size} rules)")
                }
            }
        }.getOrElse { err ->
            FleetSyncResponse(false, currentRevision, localRules, err.message ?: "Offline")
        }
    }

    fun encodeSyncRequestJson(
        rules: List<AutomationRule>,
        deviceId: String,
        revision: Long,
        timestampMs: Long,
    ): String {
        val envelopeJson = RoutineFleetSyncCodec.encodeEnvelope(
            RoutineFleetSyncEnvelope(
                revision = revision.coerceAtLeast(0L),
                originDevice = deviceId.ifBlank { "android_launcher" },
                timestampMs = timestampMs.coerceAtLeast(1L),
                rules = rules,
            ),
        )
        val envObj = JSONObject(envelopeJson)
        val rulesArr = envObj.optJSONArray("rules") ?: JSONArray()
        return JSONObject()
            .put("schema_version", RoutineFleetSyncCodec.SCHEMA_VERSION)
            .put("device_id", deviceId.ifBlank { "android_launcher" })
            .put("base_revision", revision.coerceAtLeast(0L))
            .put("force", true)
            .put("rule_count", rules.size)
            .put("routines", rulesArr)
            .toString()
    }

    fun decodeSingleRuleJson(ruleObj: JSONObject): AutomationRule? {
        val wrapped = JSONObject()
            .put("schema_version", RoutineFleetSyncCodec.SCHEMA_VERSION)
            .put("revision", 1L)
            .put("origin_device", "hermes")
            .put("timestamp_ms", 1L)
            .put("encrypted", false)
            .put("rules", JSONArray().put(ruleObj))
            .toString()
        return RoutineFleetSyncCodec.decodeEnvelope(wrapped).getOrNull()?.rules?.firstOrNull()
    }

    fun decodeSyncResponse(rawJson: String): FleetSyncResponse? = runCatching {
        if (rawJson.isBlank()) return null
        val obj = JSONObject(rawJson)
        val rev = obj.optLong("revision", obj.optLong("version", 0L))
        val routinesArr = obj.optJSONArray("routines") ?: obj.optJSONArray("rules") ?: JSONArray()
        val wrapped = JSONObject()
            .put("schema_version", RoutineFleetSyncCodec.SCHEMA_VERSION)
            .put("revision", rev.coerceAtLeast(0L))
            .put("origin_device", obj.optString("device_id").ifBlank { "hub" })
            .put("timestamp_ms", System.currentTimeMillis().coerceAtLeast(1L))
            .put("encrypted", false)
            .put("rules", routinesArr)
            .toString()
        val decoded = RoutineFleetSyncCodec.decodeEnvelope(wrapped).getOrNull()?.rules.orEmpty()
        FleetSyncResponse(obj.optBoolean("ok", true), rev, decoded, "Pulled rev $rev")
    }.getOrNull()

    fun mergeRules(local: List<AutomationRule>, remote: List<AutomationRule>): List<AutomationRule> {
        if (remote.isEmpty()) return local
        val byId = LinkedHashMap<String, AutomationRule>()
        local.forEach { byId[it.id] = it }
        remote.forEach { r -> if (!byId.containsKey(r.id)) byId[r.id] = r }
        return byId.values.toList()
    }

    fun filterRulesByCategory(rules: List<AutomationRule>, category: String): List<AutomationRule> = when (category) {
        "media" -> rules.filter { r ->
            r.tags.any { it in setOf("media", "cinema", "music", "cast", "ambilight", "eq", "sponsorblock", "sleep") } ||
                r.triggers.any {
                    it is TriggerSpec.MediaPlaybackLifecycle ||
                        it is TriggerSpec.SponsorBlockTriggered ||
                        it is TriggerSpec.SleepTimerFinished ||
                        it is TriggerSpec.CastSessionChanged
                }
        }
        "household" -> rules.filter { it.domain == AutomationDomain.HOME_ASSISTANT || "household" in it.tags }
        "device" -> rules.filter { it.domain == AutomationDomain.DEVICE || it.domain == AutomationDomain.LAUNCHER }
        "personal" -> rules.filter { "personal" in it.tags || it.domain == AutomationDomain.HERMES || "ai-generated" in it.tags }
        else -> rules
    }

    fun buildOfflineGeneratedRule(raw: String): AutomationRule {
        val p = raw.trim()
        val low = p.lowercase()
        val timeMatch = Regex("(\\d{1,2}:\\d{2})").find(p)
        val triggers = when {
            low.contains("sleep") || low.contains("schlaf") -> listOf(TriggerSpec.SleepTimerFinished)
            low.contains("sponsor") -> listOf(TriggerSpec.SponsorBlockTriggered("sponsor"))
            low.contains("cast") -> listOf(TriggerSpec.CastSessionChanged(connected = true))
            low.contains("movie") || low.contains("kino") || low.contains("cinema") ->
                listOf(TriggerSpec.MediaPlaybackLifecycle(MediaLifecycleKind.STARTED, "video"))
            low.contains("alarm") || low.contains("wecker") -> listOf(TriggerSpec.AlarmClockEvent(AlarmEventKind.RINGING))
            timeMatch != null -> listOf(TriggerSpec.TimeScheduleCron(timeMatch.groupValues[1]))
            low.contains("shake") || low.contains("schüttel") -> listOf(TriggerSpec.SensorGesture(SensorGestureKind.SHAKE, 12f))
            low.contains("home") || low.contains("zuhause") -> listOf(TriggerSpec.WifiSsidState("HOME_WIFI"))
            else -> listOf(TriggerSpec.QuickTileTapped(1))
        }
        val actions = buildList {
            if (low.contains("cinema") || low.contains("kino") || low.contains("ambilight")) {
                add(ActionSpec.SwitchAmbilightPreset(if (low.contains("off") || low.contains("aus")) "off" else "cinema"))
            }
            if (low.contains("eq") || low.contains("cinema") || low.contains("kino")) {
                add(ActionSpec.SetAudioEqProfile(if (low.contains("voice") || low.contains("radio")) "morning_voice" else "cinema"))
            }
            if (low.contains("radio") || low.contains("music") || low.contains("musik")) {
                add(ActionSpec.PlayMediaTarget("radio://morning", mode = "audio", deviceTarget = "local"))
            }
            if (low.contains("cast")) add(ActionSpec.TransferCastPlayback("Living Room TV"))
            if (low.contains("dnd") || low.contains("nicht stören")) add(ActionSpec.AudioVolumeDnd(AudioControlKind.ENABLE_DND))
            if (low.contains("airplane") || low.contains("flugmodus")) add(ActionSpec.DeviceControlAction(DeviceControlKind.AIRPLANE_MODE, "off"))
            if (low.contains("silent") || low.contains("lautlos")) add(ActionSpec.DeviceControlAction(DeviceControlKind.RING_MODE, "silent"))
            if (low.contains("doorbell") || low.contains("klingel")) add(ActionSpec.PlayCustomSound("doorbell_chime", bypassSilent = true))
            if (low.contains("torch") || low.contains("taschenlampe")) add(ActionSpec.TorchToggle(!low.contains("aus") && !low.contains("off")))
            if (low.contains("dns")) add(ActionSpec.SetPrivateDns("opportunistic"))
            if (isEmpty()) add(ActionSpec.LocalOrTvNotice(p.ifBlank { "Routine triggered" }))
        }
        val domain = if (low.contains("cinema") || low.contains("kino") || low.contains("music") || low.contains("cast")) {
            AutomationDomain.LAUNCHER
        } else {
            AutomationDomain.DEVICE
        }
        return AutomationRule(
            id = "ai_${System.currentTimeMillis()}",
            name = p.take(42).ifBlank { "AI Routine" },
            description = p,
            domain = domain,
            enabled = true,
            triggers = triggers,
            actions = actions,
            tags = listOf("ai-generated"),
        )
    }
}
