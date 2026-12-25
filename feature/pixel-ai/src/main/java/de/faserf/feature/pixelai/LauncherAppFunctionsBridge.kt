// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import de.faserf.pixelai.FaserfAgentToolSpec
import de.faserf.pixelai.FaserfAppFunctionsRegistry
import de.faserf.pixelai.ToolRiskLevel
import org.json.JSONObject

data class LauncherAppFunction(
    val id: String,
    val title: String,
    val deepLinkUri: String,
    val description: String,
)

/**
 * Host callbacks executed by [LauncherAppFunctionsBridge.registry] tools without creating a
 * dependency cycle back into `:app`.
 */
interface LauncherAppFunctionHost {
    suspend fun toggleHaEntity(entityId: String): Result<String>
    suspend fun activateHaScene(sceneId: String): Result<String>
    suspend fun executeRoutine(routineId: String): Result<String>
    suspend fun mediaControl(action: String): Result<String>
    suspend fun mediaSearch(query: String): Result<String>
    suspend fun tvRemoteAction(action: String): Result<String>
}

/**
 * Exposes core SmartHome Launcher actions as Android 16/17 QPR3/18 `AppFunctions` via
 * [FaserfAppFunctionsRegistry], publishes dynamic Magic Cue `LocusId` shortcuts, and
 * forwards Gemini / system invocations to the bound [LauncherAppFunctionHost].
 */
object LauncherAppFunctionsBridge {
    val registry: FaserfAppFunctionsRegistry = FaserfAppFunctionsRegistry()

    val defaultFunctions: List<LauncherAppFunction> = listOf(
        LauncherAppFunction("run_routine", "Routine starten", "faserf-app://routines", "Öffnet das Routine Studio und führt Aufgaben aus"),
        LauncherAppFunction("tv_remote", "TV-Fernbedienung", "faserf-app://tv_remote", "Steuert Android TV über das lokale Netzwerk"),
        LauncherAppFunction("private_dns", "Private DNS", "faserf-app://private_dns", "Schaltet Private DNS / ShieldDNS um"),
        LauncherAppFunction("media_hub", "Media Hub", "faserf-app://music", "Öffnet Musik, IPTV und Streaming Hub"),
        LauncherAppFunction("smarthome", "Smart Home", "faserf-app://settings", "Öffnet Home Assistant Steuerung & Geräte"),
    )

    val defaultToolSpecs: List<FaserfAgentToolSpec> = listOf(
        FaserfAgentToolSpec(
            id = "ha.toggle_entity",
            title = "Toggle Smart Home Entity",
            description = "Toggles a Home Assistant light, switch, cover, or script entity.",
            parametersSchemaJson = """{"type":"object","properties":{"entity_id":{"type":"string"}},"required":["entity_id"]}""",
            riskLevel = ToolRiskLevel.LOW,
            haDomain = "homeassistant",
            haService = "toggle",
            locusTag = "locus:smarthome",
        ),
        FaserfAgentToolSpec(
            id = "ha.activate_scene",
            title = "Activate Scene",
            description = "Activates a Home Assistant scene by entity id.",
            parametersSchemaJson = """{"type":"object","properties":{"scene_id":{"type":"string"}},"required":["scene_id"]}""",
            riskLevel = ToolRiskLevel.LOW,
            haDomain = "scene",
            haService = "turn_on",
            locusTag = "locus:smarthome",
        ),
        FaserfAgentToolSpec(
            id = "routine.execute",
            title = "Run Automation Routine",
            description = "Executes a configured SmartHome Launcher automation routine.",
            parametersSchemaJson = """{"type":"object","properties":{"routine_id":{"type":"string"}},"required":["routine_id"]}""",
            riskLevel = ToolRiskLevel.MEDIUM,
            locusTag = "locus:routines",
        ),
        FaserfAgentToolSpec(
            id = "media.control",
            title = "Control Media Playback",
            description = "Controls playback: play, pause, play_pause, next, or prev.",
            parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string"}},"required":["action"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:media",
        ),
        FaserfAgentToolSpec(
            id = "media.search",
            title = "Search Media",
            description = "Opens Media Hub search for the requested movie, series, or song.",
            parametersSchemaJson = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:media",
        ),
        FaserfAgentToolSpec(
            id = "tv.remote_action",
            title = "TV Remote Action",
            description = "Opens the TV remote surface or sends a named remote command.",
            parametersSchemaJson = """{"type":"object","properties":{"action":{"type":"string"}},"required":["action"]}""",
            riskLevel = ToolRiskLevel.LOW,
            locusTag = "locus:tv_remote",
        ),
    )

    @Volatile
    private var host: LauncherAppFunctionHost? = null

    init {
        defaultToolSpecs.forEach { registry.register(it) }
    }

    fun bindHost(actionHost: LauncherAppFunctionHost) {
        host = actionHost
        registry.register(defaultToolSpecs[0]) { args ->
            val entityId = JSONObject(args).optString("entity_id").trim()
            if (entityId.isEmpty()) Result.failure(IllegalArgumentException("Missing entity_id"))
            else actionHost.toggleHaEntity(entityId)
        }
        registry.register(defaultToolSpecs[1]) { args ->
            val sceneId = JSONObject(args).optString("scene_id").trim()
            if (sceneId.isEmpty()) Result.failure(IllegalArgumentException("Missing scene_id"))
            else actionHost.activateHaScene(sceneId)
        }
        registry.register(defaultToolSpecs[2]) { args ->
            val routineId = JSONObject(args).optString("routine_id").trim()
            if (routineId.isEmpty()) Result.failure(IllegalArgumentException("Missing routine_id"))
            else actionHost.executeRoutine(routineId)
        }
        registry.register(defaultToolSpecs[3]) { args ->
            val action = JSONObject(args).optString("action", "play_pause").trim()
            actionHost.mediaControl(action)
        }
        registry.register(defaultToolSpecs[4]) { args ->
            val query = JSONObject(args).optString("query").trim()
            actionHost.mediaSearch(query)
        }
        registry.register(defaultToolSpecs[5]) { args ->
            val action = JSONObject(args).optString("action", "open").trim()
            actionHost.tvRemoteAction(action)
        }
    }

    suspend fun executeFunction(
        functionId: String,
        argsJson: String = "{}",
        confirmed: Boolean = false,
    ): Result<String> {
        if (host == null && registry.get(functionId) == null) {
            return Result.failure(NoSuchElementException("Unknown AppFunction: $functionId"))
        }
        return registry.execute(functionId, argsJson, confirmed)
    }

    fun capabilityManifestJson(): String =
        registry.toCapabilityManifestJson(namespace = "smarthome_launcher", version = "11.0.0")

    fun setLocusContext(activity: Activity?, tag: String, extras: Bundle? = null) {
        FaserfAppFunctionsRegistry.setLocusContext(activity, tag, extras)
    }

    fun publishDynamicShortcuts(context: Context) {
        val shortcuts = defaultFunctions.take(4).map { fn ->
            ShortcutInfoCompat.Builder(context, fn.id)
                .setShortLabel(fn.title)
                .setLongLabel(fn.description)
                .setIcon(IconCompat.createWithResource(context, android.R.drawable.ic_menu_compass))
                .setIntent(
                    Intent(Intent.ACTION_VIEW, Uri.parse(fn.deepLinkUri))
                        .setPackage(context.packageName),
                )
                .build()
        }
        runCatching {
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        }
        defaultToolSpecs.forEach { spec ->
            val deepLink = when (spec.id) {
                "routine.execute" -> "faserf-app://routines"
                "tv.remote_action" -> "faserf-app://tv_remote"
                "media.control", "media.search" -> "faserf-app://music"
                else -> "faserf-app://settings"
            }
            val launchIntent = Intent(Intent.ACTION_VIEW, Uri.parse(deepLink))
                .setPackage(context.packageName)
            FaserfAppFunctionsRegistry.publishLocusShortcut(context, spec, launchIntent)
        }
    }
}
