// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import org.json.JSONObject

/**
 * Extracted TCL TV HTTP route dispatcher keeping `TvCompanionServer` under the 500-line CI limit.
 */
internal object TvCompanionTclRoutes {
    suspend fun handle(
        method: String,
        path: String,
        readBody: () -> JSONObject,
        actions: TvCompanionActions,
        broadcast: (String, JSONObject) -> Unit,
    ): JSONObject? = when {
        method == "GET" && path == "/api/v1/tv/tcl/state" -> actions.getTclTvStateJson()
        method == "POST" && path == "/api/v1/tv/tcl/audio_only" -> {
            val b = readBody()
            val enabled = if (b.has("enabled") && !b.isNull("enabled")) b.optBoolean("enabled") else null
            actions.setTclAudioOnly(enabled).also { if (it.optBoolean("ok", false)) broadcast("tcl_state", it) }
        }
        method == "POST" && path == "/api/v1/tv/tcl/audio_output" -> {
            val b = readBody()
            actions.setTclAudioOutput(b.optString("output")).also { if (it.optBoolean("ok", false)) broadcast("tcl_state", it) }
        }
        method == "POST" && path == "/api/v1/tv/tcl/settings" -> {
            actions.openTclTvSettings(readBody().optString("section", "main"))
        }
        method == "GET" && path == "/api/v1/tv/tcl/audit" -> actions.getTclTvAuditJson()
        method == "POST" && path == "/api/v1/tv/tcl/optimize" -> {
            actions.applyTclOptimization(readBody().optString("id", "all"))
        }
        else -> null
    }
}
