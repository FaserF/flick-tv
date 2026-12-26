package app.flick.tv

import android.content.Context
import android.content.Intent
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import org.json.JSONObject

/**
 * Extended ADB diagnostic & media control commands delegated from `FaserfConfigReceiver`
 * (protected by `android.permission.DUMP`).
 */
object ExtraDebugCommands {
    fun handle(cmd: String, context: Context, intent: Intent, host: FaserfEcosystemHost): JSONObject? {
        return when (cmd) {
        "set_debug_hud" -> {
            val enabled = intent.getBooleanExtra("enabled", true)
            DebugHudState.setEnabled(enabled)
            JSONObject().put("ok", true).put("debug_hud", enabled)
        }
        "dump_state" -> {
            val cfg = host.configStore.current
            val isPhone = !BuildConfig.TV_ONLY && DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
            val pb = host.playbackController.uiState.value
            JSONObject()
                .put("ok", true)
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("is_tv", !isPhone)
                .put("is_phone", isPhone)
                .put("server_url", cfg.mediaHubUrl)
                .put("overlay", host.overlay.value?.javaClass?.simpleName ?: "none")
                .put("debug_hud", DebugHudState.enabled.value)
                .put(
                    "playback",
                    JSONObject()
                        .put("is_playing", pb.isPlaying)
                        .put("title", pb.track?.title.orEmpty())
                        .put("artist", pb.track?.artist.orEmpty())
                        .put("position_ms", pb.positionMs)
                        .put("duration_ms", pb.durationMs),
                )
        }
        "media_cmd" -> {
            val action = intent.getStringExtra("action").orEmpty().lowercase()
            val ctl = host.playbackController
            val err = when (action) {
                "play_pause", "toggle" -> { ctl.togglePlayPause(); null }
                "play" -> { if (!ctl.uiState.value.isPlaying) ctl.togglePlayPause(); null }
                "pause" -> { if (ctl.uiState.value.isPlaying) ctl.togglePlayPause(); null }
                "next" -> { ctl.skipNext(); null }
                "prev", "previous" -> { ctl.skipPrevious(); null }
                else -> "Unknown media_cmd action '$action'"
            }
            if (err != null) JSONObject().put("ok", false).put("error", err)
            else JSONObject().put("ok", true).put("action", action)
        }
        "trigger_sso" -> {
            NativeAuthClaimClient.launchExternalOidcLogin(context, host.configStore.current.mediaHubUrl)
            JSONObject().put("ok", true).put("action", "trigger_sso")
        }
        "logout" -> {
            host.configStore.update { it.copy(mediaHubToken = "") }
            JSONObject().put("ok", true).put("action", "logout")
        }
        "check_update", "get_update_status" -> {
            val updater = (context.applicationContext as? FlickApplication)?.runtime?.updates
            if (updater == null) {
                JSONObject().put("ok", false).put("error", "Updater unavailable")
            } else {
                if (cmd == "check_update") updater.check()
                val st = updater.state.value
                JSONObject()
                    .put("ok", true)
                    .put("cmd", cmd)
                    .put("version", st.currentVersion)
                    .put("phase", st.phase.name)
                    .put("available_version", st.release?.version ?: JSONObject.NULL)
                    .put("progress", st.progress)
                    .put("message", st.message ?: JSONObject.NULL)
            }
        }
        "install_update", "set_auto_update" -> {
            JSONObject()
                .put("ok", false)
                .put("cmd", cmd)
                .put("error", "Command '$cmd' is not supported via headless debug broadcast")
        }
        "test_notification" -> {
            val title = intent.getStringExtra("title") ?: "Media Hub Test"
            val artist = intent.getStringExtra("artist") ?: "Smart Home Launcher"
            FaserfLogger.i("ConfigReceiver", "Test notification requested: $title - $artist")
            JSONObject().put("ok", false).put("error", "Synthetic test notification dispatch is not supported")
        }
        "eye_care_status" -> host.eyeCare.statusJson()
        "eye_care_test_break" -> {
            host.eyeCare.triggerTestBreakReminder()
            JSONObject().put("ok", true).put("action", "test_break_shown")
        }
        "eye_care_cinema_pause" -> {
            val paused = host.eyeCare.toggleCinemaPause2h()
            JSONObject().put("ok", true).put("cinema_paused", paused)
        }
        "snooze_list" -> host.eyeCare.snoozeLedger.toJson().put("ok", true)
        "snooze_clear" -> {
            val topic = intent.getStringExtra("topic").orEmpty()
            if (topic.isBlank()) host.eyeCare.clearAllSnoozes() else host.eyeCare.clearSnooze(topic)
            JSONObject().put("ok", true).put("cleared", topic.ifBlank { "all" })
        }
        "insights_flush" -> {
            kotlinx.coroutines.runBlocking { host.eyeCare.flushInsightsAsync() }
        }
        else -> app.flick.tv.diagnostics.ExtraFeatureDebugCommands.handle(cmd, context, intent)
    }
    }
}
