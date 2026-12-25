// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import android.content.Context
import android.content.Intent
import app.flick.tv.BuildConfig
import app.flick.tv.ConfigStoreAdapter
import app.flick.tv.DebugHudState
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.NativeAuthClaimClient
import app.flick.tv.home.LauncherTab
import app.flick.tv.phone.PhoneLauncherPrefsStore
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.SeerrWallpaperEngine
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.WallpaperSourceMode
import de.faserf.control.ControlDispatcher
import de.faserf.hamqtt.HaMqttBridgeService
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Android runtime bridge connecting `FaserfConfigReceiver` (`cmd=control`) to
 * `app-control-core`'s [ControlDispatcher] and [AndroidControlTarget].
 */
internal object AndroidControlBridge {
    private val syncHttpClient by lazy { okhttp3.OkHttpClient() }

    fun dispatch(
        context: Context,
        app: FlickApplication,
        adapter: ConfigStoreAdapter,
        rawJsonOrBase64: String,
    ): JSONObject {
        val decoded = AndroidControlPayload.decodeRequestJson(rawJsonOrBase64).getOrElse { err ->
            return JSONObject().put("ok", false).put(
                "error",
                JSONObject().put("code", "INVALID_REQUEST").put("message", err.message ?: "Invalid payload"),
            )
        }
        val target = AndroidControlTarget(RuntimeHost(context, app, adapter))
        val dispatcher = ControlDispatcher(target)
        val rawResponse = dispatcher.dispatchRaw(decoded)
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val safeResponse = AndroidControlPayload.spillIfLarge(baseDir, rawResponse)
        return runCatching { JSONObject(safeResponse) }.getOrElse {
            JSONObject().put("ok", false).put(
                "error",
                JSONObject().put("code", "INTERNAL_ERROR").put("message", "Failed to serialize control response"),
            )
        }
    }

    private class RuntimeHost(
        private val context: Context,
        private val app: FlickApplication,
        override val configAdapter: ConfigStoreAdapter,
    ) : AndroidControlHost {
        private val host = app.ecosystem
        private val runtime = app.runtime

        override val versionName: String get() = BuildConfig.VERSION_NAME
        override val versionCode: Int get() = BuildConfig.VERSION_CODE
        override val isPhoneMode: Boolean
            get() = !BuildConfig.TV_ONLY && DeviceModeHelper.isPhoneMode(context, host.configStore.current.formFactorOverride)
        override val currentOverlayName: String
            get() = host.overlay.value::class.simpleName ?: "None"

        override fun openOverlay(overlay: EcosystemOverlay) = host.openOverlay(overlay)
        override fun closeOverlay() = host.closeOverlay()
        override fun requestTab(tab: LauncherTab) = host.requestTab(tab)
        override fun currentTabName(): String = host.requestedTab.value?.name ?: LauncherTab.ForYou.name

        override fun getWallpaperSetting(key: String): Any? =
            UnifiedWallpaperStore.summaryJson(context).opt(key)

        override fun setWallpaperSetting(key: String, rawValue: String): Result<Any?> = runCatching {
            when (key) {
                "wallpaper_source_mode" -> {
                    val mode = WallpaperSourceMode.fromId(rawValue)
                    UnifiedWallpaperStore.updateSettings(context, sourceMode = mode)
                    mode.id
                }
                "wallpaper_interval_seconds" -> {
                    val sec = rawValue.toIntOrNull()?.coerceIn(15, 900) ?: 45
                    UnifiedWallpaperStore.updateSettings(context, intervalSeconds = sec)
                    sec
                }
                else -> throw IllegalArgumentException("Unknown wallpaper setting '$key'")
            }
        }

        override fun wallpaperStatus(): JSONObject = runCatching {
            UnifiedWallpaperStore.summaryJson(context)
                .put("seerr_items_count", SeerrWallpaperEngine.peekCached().size)
                .put("seerr_connected", host.configStore.current.seerrConnected)
        }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: "unavailable") }

        override fun getPhonePref(key: String): Any? =
            PhoneLauncherPrefsStore.get(context).exportSyncJson().opt(key)

        override fun setPhonePref(key: String, rawValue: String): Result<Any?> = runCatching {
            val prefs = PhoneLauncherPrefsStore.get(context)
            val patch = JSONObject().apply {
                when (key) {
                    "phone_icon_shape" -> put(key, rawValue.uppercase())
                    "phone_themed_icons", "phone_auto_dpi_grid", "phone_compact_margins",
                    "phone_one_hand_reachability", "phone_home_labels", "phone_drawer_labels",
                    "phone_notif_dots", "phone_lock_layout",
                    -> put(key, rawValue.equals("true", true) || rawValue == "1")
                    else -> put(key, rawValue.toIntOrNull() ?: throw IllegalArgumentException("Expected int for $key"))
                }
            }
            prefs.applySyncPatch(patch)
            prefs.exportSyncJson().opt(key)
        }

        override fun mediaCommand(action: String): Result<JSONObject> = runCatching {
            val ctl = host.playbackController
            when (action) {
                "play_pause", "toggle" -> ctl.togglePlayPause()
                "play" -> if (!ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                "pause" -> if (ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                "next" -> ctl.skipNext()
                "prev", "previous" -> ctl.skipPrevious()
                else -> throw IllegalArgumentException("Unknown media action '$action'")
            }
            playbackState().put("action", action)
        }

        override fun playbackState(): JSONObject {
            val pb = host.playbackController.uiState.value
            return JSONObject()
                .put("isPlaying", pb.isPlaying)
                .put("title", pb.track?.title.orEmpty())
                .put("artist", pb.track?.artist.orEmpty())
                .put("positionMs", pb.positionMs)
                .put("durationMs", pb.durationMs)
        }

        override fun connectJellyfin(url: String, apiKey: String): JSONObject {
            host.configStore.update { cur ->
                cur.copy(
                    jellyfinUrl = url.ifBlank { cur.jellyfinUrl },
                    jellyfinApiKey = apiKey.ifBlank { cur.jellyfinApiKey },
                )
            }
            runtime.scope.launch { runCatching { host.syncCinemaVault() } }
            return JSONObject().put("ok", true).put("jellyfinConfigured", host.configStore.current.jellyfinUrl.isNotBlank())
        }

        override fun playJellyfinItem(itemId: String?, serverId: String?) {
            host.openOverlay(EcosystemOverlay.Cinema(initialItemId = itemId, serverId = serverId))
        }

        override fun startHaSso(): JSONObject {
            NativeAuthClaimClient.launchExternalOidcLogin(context, host.configStore.current.mediaHubUrl)
            return JSONObject().put("ok", true).put("action", "ha.sso.start")
        }

        override fun triggerAccountSync(): JSONObject {
            val baseUrl = host.configStore.current.mediaHubUrl.trimEnd('/')
            val token = host.configStore.current.mediaHubToken
            runtime.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { host.syncCinemaVault() }
                    .onFailure { FaserfLogger.w("ControlBridge", "Cinema vault sync failed: ${it.message}") }
                if (baseUrl.isNotBlank() && token.isNotBlank()) {
                    runCatching {
                        val req = okhttp3.Request.Builder()
                            .url("$baseUrl/api/v1/accounts/sync?since_rev=0&include_secrets=false")
                            .header("Authorization", "Bearer $token")
                            .build()
                        syncHttpClient.newCall(req).execute().use { resp ->
                            FaserfLogger.i("ControlBridge", "Central account sync HTTP ${resp.code}")
                        }
                    }.onFailure { FaserfLogger.w("ControlBridge", "Central account sync failed: ${it.message}") }
                }
            }
            return JSONObject()
                .put("ok", true)
                .put("action", "accounts.sync")
                .put("queued", true)
                .put("hubConfigured", baseUrl.isNotBlank() && token.isNotBlank())
        }

        override fun logout(): JSONObject {
            host.configStore.update { it.copy(mediaHubToken = "") }
            return JSONObject().put("ok", true).put("action", "auth.logout")
        }

        override fun mqttBridgeStatus(): JSONObject {
            val cfg = host.configStore.current
            return JSONObject()
                .put("ok", true)
                .put("mqttConfigured", cfg.mqttHost.isNotBlank())
                .put("haConfigured", cfg.haUrl.isNotBlank())
                .put("companion", HaMqttBridgeService.companionPairingJson() ?: JSONObject.NULL)
        }

        override fun syncMqttBridge(): JSONObject {
            runCatching { HaMqttBridgeService.start(context) }
                .onFailure { FaserfLogger.w("ControlBridge", "MQTT bridge start failed: ${it.message}") }
            return JSONObject().put("ok", true).put("action", "ha.mqtt.sync")
        }

        override fun listVirtualApps(): JSONArray = JSONArray().apply {
            host.virtualEntries(emptyList()).forEach { entry ->
                put(JSONObject().put("packageName", entry.packageName).put("name", entry.name))
            }
        }

        override fun launchVirtualApp(id: String): Boolean =
            host.interceptLaunch(id) || host.openSurfaceById(id)

        override fun checkUpdates(): JSONObject {
            runtime.updates.check()
            return updateStatus()
        }

        override fun updateStatus(): JSONObject {
            val st = runtime.updates.state.value
            return JSONObject()
                .put("ok", true)
                .put("version", BuildConfig.VERSION_NAME)
                .put("phase", st.phase.name)
        }

        override fun ambilightStatus(): JSONObject = host.ambilightStatus()
        override fun ambilightCalibrate(): JSONObject = host.triggerAmbilightCalibrate()
        override fun ambilightRestore(): JSONObject = host.triggerAmbilightRestore()
        override fun companionInfo(): JSONObject =
            HaMqttBridgeService.companionPairingJson() ?: JSONObject().put("ok", false).put("error", "Companion server not started")
        override fun companionRotatePin(): JSONObject =
            HaMqttBridgeService.rotateCompanionPin() ?: JSONObject().put("ok", false).put("error", "Companion server not started")

        override fun setDebugHud(enabled: Boolean): JSONObject {
            DebugHudState.setEnabled(enabled)
            return JSONObject().put("ok", true).put("debugHud", enabled)
        }

        override fun hermesQuery(query: String): JSONObject {
            val apps = context.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
                0,
            ).map { it.loadLabel(context.packageManager).toString() to it.activityInfo.packageName }.distinctBy { it.second }
            val res = de.faserf.hermesjarvis.HermesCommandRouter.routeLocalCommand(
                rawQuery = query,
                installedApps = apps,
                continueItems = emptyList(),
                ambilightEnabled = host.tuning.current.ambilightEnabled,
            )
            return if (res != null) {
                JSONObject().put("ok", true).put("badge", res.badge).put("title", res.title).put("autoExecuted", res.autoExecuted)
            } else {
                JSONObject().put("ok", true).put("badge", "LLM_FALLBACK").put("title", "No local match")
            }
        }

        override fun readLogs(tail: Int, level: String?): JSONArray {
            val minLevel = when (level?.trim()?.uppercase()) {
                "WARN", "WARNING" -> FaserfLogger.Level.WARNING
                "ERROR", "ERR" -> FaserfLogger.Level.ERROR
                "INFO" -> FaserfLogger.Level.INFO
                else -> FaserfLogger.Level.DEBUG
            }
            return JSONArray(FaserfLogger.snapshotJson(tail, minLevel))
        }

        override fun writeControlArtifact(id: String, extension: String, content: String): String {
            val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
            return AndroidControlPayload.writeArtifact(baseDir, id, extension, content).absolutePath
        }

        override fun snapshotToFile(id: String, path: String?): JSONObject {
            val stateJson = JSONObject()
                .put("version", versionName)
                .put("isPhone", isPhoneMode)
                .put("overlay", currentOverlayName)
                .put("tab", currentTabName())
                .put("playback", playbackState())
                .put("wallpaper", wallpaperStatus())
                .put("config", configAdapter.ecosystemSummary())
                .toString(2)
            val savedPath = writeControlArtifact(id, "json", stateJson)
            return JSONObject().put("ok", true).put("path", savedPath).put("requestedPath", path ?: JSONObject.NULL)
        }
    }
}
