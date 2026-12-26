// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import android.content.Context
import android.provider.Settings
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LoopbackAdbClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Universal TCL TV settings audit & one-click optimizer (Android/TCL native read + ADB apply).
 */
class TclTvOptimizer(
    private val context: Context,
    private val adb: LoopbackAdbClient,
    private val adbHost: () -> String,
    private val adbPort: () -> Int,
) {
    private val defaultDnsHost = "dns.adguard-dns.com"

    suspend fun runAuditJson(): JSONObject {
        val anim = readGlobal("animator_duration_scale") ?: "1.0"
        val animF = anim.toFloatOrNull() ?: 1.0f
        val loc = readSecure("location_mode") ?: "3"
        val dns = readGlobal("private_dns_mode") ?: "off"
        val a11y = readSecure("enabled_accessibility_services").orEmpty()
        val a11yReady = LauncherAccessibilityService.instance != null || (a11y.isNotBlank() && a11y != "null")
        val dreamCur = readSecure("screensaver_components").orEmpty()
        val dreamDef = readSecure("screensaver_default_component").orEmpty()
        val sleepMs = readSecure("sleep_timeout")?.toLongOrNull() ?: 14_400_000L
        val earc = readGlobal("earc_control_enabled") ?: "0"
        val cec = readGlobal("hdmi_control_enabled") ?: "0"
        val outVal = readGlobal(TclTvProtocol.GLOBAL_AUDIO_OUT_KEY)?.toIntOrNull()
        val outLabel = TclTvProtocol.outputFromVendorValue(outVal)?.label ?: "Unknown ($outVal)"
        val appStats = adb.shell("getprop persist.tcl.feature.appStartStats.enable", adbHost(), adbPort()).getOrDefault("").trim()
        val bootRec = adb.shell("getprop persist.tcl.feature.bootRecord.enable", adbHost(), adbPort()).getOrDefault("").trim()

        val items = JSONArray()
        fun add(
            id: String,
            title: String,
            category: String,
            current: String,
            recommended: String,
            optimal: Boolean,
            impact: String,
            canAutoApply: Boolean,
        ) {
            items.put(
                JSONObject()
                    .put("id", id)
                    .put("title", title)
                    .put("category", category)
                    .put("current", current)
                    .put("recommended", recommended)
                    .put("is_optimal", optimal)
                    .put("impact", impact)
                    .put("can_auto_apply", canAutoApply),
            )
        }

        add("animation_scale", "Animation Scale", "Performance", "${anim}x", "0.5x", animF <= 0.5f, "Snappier TV UI & transitions", true)
        add("location_mode", "Background Location", "Privacy", if (loc == "0") "Off" else "On ($loc)", "Off", loc == "0", "Stops unnecessary TV location polling", true)
        add("private_dns", "Private DNS (Ad-Block)", "Privacy", dns, "hostname ($defaultDnsHost)", dns.equals("hostname", true), "Blocks trackers/ads system-wide", true)
        add("accessibility_service", "Launcher Accessibility", "Integration", if (a11yReady) "Enabled" else "Disabled", "Enabled", a11yReady, "Enables zero-ADB remote keys & TCL Quick Menu fallback", true)
        add("screensaver_default", "Default Screensaver", "Consistency", dreamDef.ifBlank { "unset" }, dreamCur.ifBlank { "active dream" }, dreamCur.isNotBlank() && dreamCur == dreamDef, "Replaces stale legacy dream component", dreamCur.isNotBlank())
        add("tcl_telemetry_app_stats", "TCL App Start Telemetry", "Privacy", appStats.ifBlank { "unknown" }, "false", appStats.equals("false", true), "SELinux-locked on non-root firmware; disable in TCL privacy menu", false)
        add("tcl_telemetry_boot_record", "TCL Boot Record Telemetry", "Privacy", bootRec.ifBlank { "unknown" }, "false", bootRec.equals("false", true), "SELinux-locked on non-root firmware; disable in TCL privacy menu", false)
        add("sleep_timeout", "Idle Sleep Timeout", "Energy", "${sleepMs / 60_000L} min", "120 min", sleepMs in 1..7_200_000L, "Saves standby energy when idle", true)
        add("hdmi_cec_earc", "HDMI-CEC & eARC", "Audio", "CEC=$cec · eARC=$earc", "CEC=1 · eARC=1", cec == "1" && earc == "1", "Enables ARC/eARC receiver audio & power sync", true)
        add("tcl_audio_output", "Active Audio Output", "Audio", outLabel, "Speaker or HDMI ARC / eARC", outVal == 2 || outVal == 16, "Avoids mirroring to unused headphone jack", false)

        val optimalCount = (0 until items.length()).count { items.getJSONObject(it).optBoolean("is_optimal") }
        val fixableCount = (0 until items.length()).count {
            val o = items.getJSONObject(it)
            !o.optBoolean("is_optimal") && o.optBoolean("can_auto_apply")
        }
        return JSONObject()
            .put("ok", true)
            .put("total", items.length())
            .put("optimal_count", optimalCount)
            .put("fixable_count", fixableCount)
            .put("items", items)
    }

    suspend fun applyOptimization(rawId: String): JSONObject {
        val id = rawId.trim().lowercase()
        if (id == "all") {
            val audit = runAuditJson().optJSONArray("items") ?: JSONArray()
            val results = JSONObject()
            for (i in 0 until audit.length()) {
                val item = audit.getJSONObject(i)
                if (!item.optBoolean("is_optimal") && item.optBoolean("can_auto_apply")) {
                    val iid = item.getString("id")
                    results.put(iid, applySingle(iid))
                }
            }
            return runAuditJson().put("applied", results)
        }
        val ok = applySingle(id)
        return runAuditJson()
            .put("ok", ok)
            .put("applied_id", id)
            .apply { if (!ok) put("error", "Optimization '$id' failed or requires manual/root action") }
    }

    private suspend fun applySingle(id: String): Boolean = when (id) {
        "animation_scale" -> adb.shell(
            "settings put global window_animation_scale 0.5 && settings put global transition_animation_scale 0.5 && settings put global animator_duration_scale 0.5",
            adbHost(),
            adbPort(),
        ).isSuccess
        "location_mode" -> adb.shell("settings put secure location_mode 0", adbHost(), adbPort()).isSuccess
        "private_dns" -> adb.shell(
            "settings put global private_dns_mode hostname && settings put global private_dns_specifier $defaultDnsHost",
            adbHost(),
            adbPort(),
        ).isSuccess
        "accessibility_service" -> {
            val svc = "${context.packageName}/de.faserf.hamqtt.LauncherAccessibilityService"
            adb.shell(
                "settings put secure enabled_accessibility_services $svc && settings put secure accessibility_enabled 1",
                adbHost(),
                adbPort(),
            ).isSuccess
        }
        "screensaver_default" -> {
            val cur = readSecure("screensaver_components").orEmpty()
            if (cur.isBlank()) false
            else adb.shell("settings put secure screensaver_default_component $cur", adbHost(), adbPort()).isSuccess
        }
        "sleep_timeout" -> adb.shell("settings put secure sleep_timeout 7200000", adbHost(), adbPort()).isSuccess
        "hdmi_cec_earc" -> adb.shell(
            "settings put global hdmi_control_enabled 1 && settings put global earc_control_enabled 1",
            adbHost(),
            adbPort(),
        ).isSuccess
        else -> false
    }

    private fun readGlobal(key: String): String? = runCatching {
        Settings.Global.getString(context.contentResolver, key)
    }.getOrNull()

    private fun readSecure(key: String): String? = runCatching {
        Settings.Secure.getString(context.contentResolver, key)
    }.getOrNull()
}
