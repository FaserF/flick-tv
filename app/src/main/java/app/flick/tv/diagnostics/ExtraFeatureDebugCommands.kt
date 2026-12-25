// SPDX-License-Identifier: MIT
package app.flick.tv.diagnostics

import android.content.Context
import android.content.Intent
import de.faserf.feature.privatedns.PrivateDnsTileController
import de.faserf.feature.privatedns.PrivateDnsTileMode
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.NotificationHideRule
import de.faserf.hamqtt.NotificationHideStrategy
import de.faserf.hamqtt.NotificationHiderStore
import de.faserf.hamqtt.NotificationMatchMode
import de.faserf.hermesjarvis.tiles.AodTileHelper
import de.faserf.issuereporter.IssueEvent
import de.faserf.issuereporter.IssueSeverity
import org.json.JSONArray
import org.json.JSONObject

/**
 * ADB provisioning & automated E2E verification commands for Notification Hider,
 * Private DNS Quick Toggle, AOD Toggle, and Issue Reporter (DUMP-permission gated).
 */
internal object ExtraFeatureDebugCommands {
    fun handle(cmd: String, context: Context, intent: Intent): JSONObject? = when (cmd) {
        "notif_hide_add" -> {
            val pkg = intent.getStringExtra("pkg").orEmpty()
            val title = intent.getStringExtra("title").orEmpty()
            val text = intent.getStringExtra("text").orEmpty()
            val channel = intent.getStringExtra("channel").orEmpty()
            val label = intent.getStringExtra("label").orEmpty().ifBlank { title.ifBlank { pkg } }
            val mode = runCatching {
                NotificationMatchMode.valueOf(intent.getStringExtra("mode").orEmpty().uppercase())
            }.getOrDefault(NotificationMatchMode.CONTAINS)
            val strategy = runCatching {
                NotificationHideStrategy.valueOf(intent.getStringExtra("strategy").orEmpty().uppercase())
            }.getOrDefault(NotificationHideStrategy.AUTO)
            val id = intent.getStringExtra("id").orEmpty().ifBlank { "adb_${System.currentTimeMillis()}" }
            val rule = NotificationHideRule(
                id = id,
                label = label,
                packageName = pkg,
                titlePattern = title,
                textPattern = text,
                channelId = channel,
                matchMode = mode,
                strategy = strategy,
                enabled = true,
            )
            NotificationHiderStore.get(context).upsertRule(rule)
            val swept = LauncherNotificationListenerService.sweepHiddenNotifications()
            JSONObject().put("ok", true).put("id", id).put("swept", swept)
        }
        "notif_hide_list" -> {
            val store = NotificationHiderStore.get(context)
            val arr = JSONArray()
            store.loadRules().forEach { r ->
                arr.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("label", r.label)
                        .put("pkg", r.packageName)
                        .put("title", r.titlePattern)
                        .put("channel", r.channelId)
                        .put("strategy", r.strategy.name)
                        .put("enabled", r.enabled)
                        .put("blocked_count", r.blockedCount),
                )
            }
            JSONObject()
                .put("ok", true)
                .put("listener_connected", LauncherNotificationListenerService.instance != null)
                .put("rules", arr)
        }
        "notif_hide_remove" -> {
            val id = intent.getStringExtra("id").orEmpty()
            NotificationHiderStore.get(context).removeRule(id)
            JSONObject().put("ok", true).put("removed", id)
        }
        "notif_hide_sweep" -> {
            val swept = LauncherNotificationListenerService.sweepHiddenNotifications()
            JSONObject()
                .put("ok", true)
                .put("listener_connected", LauncherNotificationListenerService.instance != null)
                .put("swept", swept)
        }
        "pdns_set_tile_mode" -> {
            val raw = intent.getStringExtra("mode").orEmpty().uppercase()
            val mode = when (raw) {
                "OFF_ON_AUTO", "AUTO" -> PrivateDnsTileMode.OFF_ON_AUTO
                "CYCLE_ALL", "CYCLE" -> PrivateDnsTileMode.CYCLE_ALL
                else -> PrivateDnsTileMode.OFF_ON
            }
            val ctrl = PrivateDnsTileController.create(context)
            ctrl.setTileMode(mode)
            JSONObject().put("ok", true).put("tile_mode", mode.name)
        }
        "pdns_toggle" -> {
            val ctrl = PrivateDnsTileController.create(context)
            val res = ctrl.toggleNext()
            val state = ctrl.currentState()
            JSONObject()
                .put("ok", true)
                .put("result", res::class.java.simpleName)
                .put("mode", state.mode.settingValue)
                .put("hostname", state.hostname)
        }
        "aod_toggle" -> {
            val res = AodTileHelper.toggle(context)
            JSONObject()
                .put("ok", res.isSuccess)
                .put("enabled", res.getOrDefault(AodTileHelper.readEnabled(context)))
                .put("error", res.exceptionOrNull()?.message.orEmpty())
        }
        "issue_reporter_status" -> {
            val rep = LauncherIssueReporterBridge.get(context)
            val cfg = rep.getConfig()
            JSONObject()
                .put("ok", true)
                .put("enabled", cfg.enabled)
                .put("mode", cfg.mode.name)
                .put("auth", cfg.authMethod.name)
                .put("repo", cfg.repo)
                .put("drafts", rep.listDrafts().size)
        }
        "issue_reporter_dry_run" -> {
            val rep = LauncherIssueReporterBridge.get(context)
            val syntheticToken = "ghp_" + "1234567890abcdefghijklmno"
            val syntheticHost = listOf("node", "tail" + "net", "example", "org").joinToString(".")
            val syntheticIp = listOf("100", "64", "0", "9").joinToString(".")
            val sample = IssueEvent(
                severity = IssueSeverity.UI_BUG,
                source = "adb-dry-run",
                message = "Test error with token $syntheticToken and host $syntheticHost and ip $syntheticIp",
            )
            val draft = rep.previewEvent(sample)
            JSONObject()
                .put("ok", true)
                .put("title", draft.title)
                .put("fingerprint", draft.fingerprint)
                .put("body_preview", draft.body.take(400))
                .put("has_raw_token", draft.body.contains(syntheticToken))
                .put("has_raw_ip", draft.body.contains(syntheticIp))
        }
        else -> null
    }
}
