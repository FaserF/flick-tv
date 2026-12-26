package app.flick.tv

import app.flick.tv.backup.AutoBackupScheduler
import app.flick.tv.backup.AutoBackupWorker
import app.flick.tv.backup.UnifiedLauncherConfigAdapter
import app.flick.tv.control.AndroidControlBridge
import app.flick.tv.home.SetupStep
import app.flick.tv.home.parseSetupStep

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.settings.LauncherSettings
import de.faserf.common.FaserfLogger
import de.faserf.common.ParsedSettingValue
import de.faserf.common.SettingSpec
import de.faserf.hamqtt.HaMqttBridgeService
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Runtime ADB configuration receiver for zero-hardcoding provisioning, live tuning,
 * ambilight calibration/status, and redacted log dumps.
 * Protected by android.permission.DUMP so only ADB shell or system callers can invoke it.
 */
class FaserfConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CONFIG_CMD) return
        val app = context.applicationContext as? FlickApplication ?: return
        val host = app.ecosystem
        val runtime = app.runtime
        val adapter = object : ConfigStoreAdapter {
            override fun tuningGet(key: String) = host.tuning.getRedacted(key)
            override fun tuningSet(key: String, rawValue: String) = host.tuning.setByKey(key, rawValue)
            override fun tuningReset(key: String) = host.tuning.resetByKey(key)
            override fun tuningList(): JSONArray = host.tuning.listSpecsWithValues()
            override fun launcherCurrent(): LauncherSettings = runtime.store.state.value
            override fun launcherGet(key: String) = LauncherSettingKeys.getValue(runtime.store.state.value, key)
            override fun launcherSet(spec: SettingSpec, parsed: ParsedSettingValue): Any? {
                val preview = LauncherSettingKeys.applyParsed(runtime.store.state.value, spec.key, parsed)
                runtime.scope.launch {
                    runCatching {
                        runtime.store.update { cur -> LauncherSettingKeys.applyParsed(cur, spec.key, parsed) }
                    }.onFailure { err ->
                        FaserfLogger.w("ConfigReceiver", "LAUNCHER_SETTING_ERROR=${spec.key}: ${err.message}")
                    }
                }
                return LauncherSettingKeys.getValue(preview, spec.key)
            }

            override fun ecosystemCurrent() = host.configStore.current
            override fun ecosystemApplyPatch(patch: JSONObject) {
                host.configStore.applyJsonPatch(patch)
                runCatching { HaMqttBridgeService.start(context, patch.toString()) }
            }

            override fun ecosystemList() = de.faserf.common.EcosystemConfigKeys.listSpecsWithValues(host.configStore.current)
            override fun ecosystemSummary() = host.configStore.redactedSummaryJson()
        }

        val cmd = intent.getStringExtra("cmd").orEmpty()
        if (cmd in ASYNC_CONFIG_CMDS) {
            val pending = goAsync()
            runtime.scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val res = handleAsyncConfigCmd(context, app, cmd, intent)
                    val payload = res.toString()
                    val ok = res.optBoolean("ok", false)
                    pending.resultCode = if (ok) 1 else 0
                    pending.resultData = payload
                    if (ok) {
                        FaserfLogger.i("ConfigReceiver", "SETTING_OK cmd=$cmd payload=${FaserfLogger.redact(payload)}")
                    } else {
                        FaserfLogger.w("ConfigReceiver", "SETTING_ERROR cmd=$cmd payload=${FaserfLogger.redact(payload)}")
                    }
                } catch (err: Exception) {
                    val payload = JSONObject().put("ok", false).put("error", err.message ?: "Async command failed").toString()
                    pending.resultCode = 0
                    pending.resultData = payload
                } finally {
                    pending.finish()
                }
            }
            return
        }
        val response = runCatching {
            when (cmd) {
                "control" -> {
                    val raw = intent.getStringExtra("json").orEmpty()
                    AndroidControlBridge.dispatch(context, app, adapter, raw)
                }
                "apply_json" -> {
                    val raw = intent.getStringExtra("json").orEmpty()
                    ConfigCommandRouter.applyJson(adapter, JSONObject(raw))
                }
                "set" -> {
                    val key = intent.getStringExtra("key").orEmpty()
                    val value = intent.getStringExtra("value").orEmpty()
                    when (key) {
                        "wallpaper_source_mode" -> {
                            val mode = de.faserf.common.WallpaperSourceMode.fromId(value)
                            de.faserf.common.UnifiedWallpaperStore.updateSettings(context, sourceMode = mode)
                            JSONObject().put("ok", true).put("store", "wallpaper").put("key", key).put("value", mode.id)
                        }
                        "wallpaper_interval_seconds" -> {
                            val sec = value.toIntOrNull()?.coerceIn(15, 900) ?: 45
                            de.faserf.common.UnifiedWallpaperStore.updateSettings(context, intervalSeconds = sec)
                            JSONObject().put("ok", true).put("store", "wallpaper").put("key", key).put("value", sec)
                        }
                        "phone_icon_shape", "phone_themed_icons", "phone_grid_cols", "phone_grid_rows",
                        "phone_auto_dpi", "phone_auto_dpi_grid", "phone_dock_slots", -> {
                            val normKey = if (key == "phone_auto_dpi") "phone_auto_dpi_grid" else key
                            val prefs = PhoneLauncherPrefsStore.get(context)
                            val patch = JSONObject().apply {
                                when (normKey) {
                                    "phone_icon_shape" -> put(normKey, value.uppercase())
                                    "phone_themed_icons", "phone_auto_dpi_grid" -> put(normKey, value.equals("true", true) || value == "1")
                                    else -> put(normKey, value.toIntOrNull() ?: return@apply)
                                }
                            }
                            prefs.applySyncPatch(patch)
                            JSONObject().put("ok", true).put("store", "phone_prefs").put("key", key)
                                .put("value", prefs.exportSyncJson().opt(normKey))
                        }
                        else -> ConfigCommandRouter.set(adapter, key, value)
                    }
                }
                "wallpaper_status" -> {
                    val st = de.faserf.common.UnifiedWallpaperStore.summaryJson(context)
                    st.put("seerr_items_count", de.faserf.common.SeerrWallpaperEngine.peekCached().size)
                    st.put("seerr_connected", host.configStore.current.seerrConnected)
                    JSONObject().put("ok", true).put("wallpaper", st)
                }
                "get" -> {
                    val key = intent.getStringExtra("key").orEmpty()
                    val normKey = if (key == "phone_auto_dpi") "phone_auto_dpi_grid" else key
                    if (normKey in setOf("phone_icon_shape", "phone_themed_icons", "phone_grid_cols", "phone_grid_rows", "phone_auto_dpi_grid", "phone_dock_slots")) {
                        val v = PhoneLauncherPrefsStore.get(context).exportSyncJson().opt(normKey)
                        JSONObject().put("ok", true).put("store", "phone_prefs").put("key", key).put("value", v)
                    } else ConfigCommandRouter.get(adapter, key)
                }
                "reset" -> ConfigCommandRouter.reset(adapter, intent.getStringExtra("key").orEmpty())
                "list_settings" -> ConfigCommandRouter.listSettings(adapter)
                "dump_config" -> JSONObject().put("ok", true).put("config", host.configStore.redactedSummaryJson())
                "dump_logs" -> JSONObject().put("ok", true).put("logs", JSONArray(FaserfLogger.snapshotJson(40)))
                "dump_log_counts" -> JSONObject().put("ok", true).put("counts", FaserfLogger.countsJson())
                "dump_errors" -> JSONObject().put("ok", true).put("errors", JSONArray(FaserfLogger.snapshotJson(40, FaserfLogger.Level.WARNING)))
                "ambilight_status" -> host.ambilightStatus()
                "ambilight_calibrate" -> host.triggerAmbilightCalibrate()
                "ambilight_restore" -> host.triggerAmbilightRestore()
                "companion_info" -> HaMqttBridgeService.companionPairingJson()
                    ?: JSONObject().put("ok", false).put("error", "Companion server not started")
                "companion_rotate_pin" -> HaMqttBridgeService.rotateCompanionPin()
                    ?: JSONObject().put("ok", false).put("error", "Companion server not started")
                "hermes_query" -> {
                    val q = intent.getStringExtra("query").orEmpty()
                    val t0 = System.currentTimeMillis()
                    val apps = runtime.catalogue.let { emptyList<Pair<String, String>>() }
                    val cont = runtime.store.state.value.let { emptyList<Pair<String, String>>() }
                    val appPairs = context.packageManager.queryIntentActivities(
                        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
                        0,
                    ).map { it.loadLabel(context.packageManager).toString() to it.activityInfo.packageName }.distinctBy { it.second }
                    val res = de.faserf.hermesjarvis.HermesCommandRouter.routeLocalCommand(
                        rawQuery = q,
                        installedApps = appPairs.ifEmpty { apps },
                        continueItems = cont,
                        ambilightEnabled = host.tuning.current.ambilightEnabled,
                    )
                    val latencyMs = System.currentTimeMillis() - t0
                    if (res != null) {
                        JSONObject()
                            .put("ok", true)
                            .put("badge", res.badge)
                            .put("title", res.title)
                            .put("auto_executed", res.autoExecuted)
                            .put("actions", res.actions.size)
                            .put("latency_ms", latencyMs)
                    } else {
                        JSONObject().put("ok", true).put("badge", "LLM_FALLBACK").put("title", "No local match").put("latency_ms", latencyMs)
                    }
                }
                "open_overlay" -> {
                    val target = intent.getStringExtra("target").orEmpty()
                    when (target) {
                        "launcher" -> host.openOverlay(EcosystemOverlay.LauncherThreeWay)
                        "hermes" -> host.openOverlay(EcosystemOverlay.HermesAgent)
                        "media_hub" -> host.openOverlay(EcosystemOverlay.MediaHub)
                        "settings" -> host.openOverlay(EcosystemOverlay.LauncherSettings())
                        "qr_login" -> host.openOverlay(EcosystemOverlay.QrSsoLogin)
                        "wizard" -> host.openSetupWizard(SetupStep.WELCOME)
                        "tv_remote" -> host.openOverlay(EcosystemOverlay.TvRemote)
                        "private_dns", "dns" -> host.openOverlay(EcosystemOverlay.PrivateDns)
                        "integrations" -> host.openOverlay(EcosystemOverlay.IntegrationsHub)
                        "tailscale" -> host.openOverlay(EcosystemOverlay.Tailscale)
                        "dbf" -> host.openOverlay(EcosystemOverlay.DbfDepartures)
                        else -> host.closeOverlay()
                    }
                    JSONObject().put("ok", true).put("overlay", target.ifBlank { "none" })
                }
                "setup_status" -> {
                    val updatePrefs = de.faserf.updater.UpdatePreferencesStore(context)
                    JSONObject()
                        .put("ok", true)
                        .put("setup_completed", host.configStore.current.setupCompleted)
                        .put("session_skipped", host.setupSessionSkipped.value)
                        .put("step", host.setupWizardStep.value.name)
                        .put("overlay_open", host.overlay.value == EcosystemOverlay.SetupWizard)
                        .put("last_seen_version", updatePrefs.lastSeenVersionName ?: JSONObject.NULL)
                }
                "setup_show" -> {
                    val step = parseSetupStep(intent.getStringExtra("step"))
                        ?: SetupStep.WELCOME
                    host.openSetupWizard(step)
                    JSONObject().put("ok", true).put("step", step.name).put("overlay_open", true)
                }
                "setup_step" -> {
                    val raw = intent.getStringExtra("step")
                    val step = parseSetupStep(raw)
                        ?: return@runCatching JSONObject().put("ok", false).put("error", "Invalid step '$raw'")
                    host.setSetupWizardStep(step)
                    JSONObject().put("ok", true).put("step", step.name)
                }
                "setup_skip" -> {
                    val permanent = intent.getBooleanExtra("permanent", false)
                    if (permanent) {
                        host.configStore.update { it.copy(setupCompleted = true) }
                        de.faserf.updater.UpdatePreferencesStore(context).recordInstalledVersion(
                            BuildConfig.VERSION_NAME,
                            BuildConfig.VERSION_CODE.toLong(),
                            BuildConfig.BUILD_DATE,
                        )
                    } else {
                        host.skipSetupForSession()
                    }
                    if (host.overlay.value == EcosystemOverlay.SetupWizard) host.closeOverlay()
                    JSONObject()
                        .put("ok", true)
                        .put("permanent", permanent)
                        .put("setup_completed", host.configStore.current.setupCompleted)
                        .put("session_skipped", host.setupSessionSkipped.value)
                }
                "setup_complete" -> {
                    host.configStore.update { it.copy(setupCompleted = true) }
                    host.clearSetupSessionSkip()
                    de.faserf.updater.UpdatePreferencesStore(context).recordInstalledVersion(
                        BuildConfig.VERSION_NAME,
                        BuildConfig.VERSION_CODE.toLong(),
                        BuildConfig.BUILD_DATE,
                    )
                    if (host.overlay.value == EcosystemOverlay.SetupWizard) host.closeOverlay()
                    JSONObject().put("ok", true).put("setup_completed", true)
                }
                "setup_reset" -> {
                    host.configStore.update { it.copy(setupCompleted = false) }
                    host.openSetupWizard(SetupStep.WELCOME)
                    JSONObject().put("ok", true).put("setup_completed", false).put("step", SetupStep.WELCOME.name)
                }
                else -> ExtraDebugCommands.handle(cmd, context, intent, host)
                    ?: JSONObject().put("ok", false).put("error", "Unknown cmd '$cmd'")
            }
        }.getOrElse { err ->
            JSONObject().put("ok", false).put("error", err.message ?: "Command failed")
        }

        val ok = response.optBoolean("ok", false)
        val payload = response.toString()
        if (ok) {
            FaserfLogger.i("ConfigReceiver", "SETTING_OK cmd=$cmd payload=${FaserfLogger.redact(payload)}")
            resultCode = 1
        } else {
            FaserfLogger.w("ConfigReceiver", "SETTING_ERROR cmd=$cmd payload=${FaserfLogger.redact(payload)}")
            resultCode = 0
        }
        resultData = payload
    }

    private suspend fun handleAsyncConfigCmd(
        context: Context,
        app: FlickApplication,
        cmd: String,
        intent: Intent,
    ): JSONObject {
        val adapter = app.flickConfigAdapter()
        return when (cmd) {
            "export_full_config" -> {
                val format = intent.getStringExtra("format").orEmpty().lowercase()
                val asZip = format == "zip"
                val ext = if (asZip) "zip" else "json"
                val defaultFile = java.io.File(context.getExternalFilesDir(null) ?: context.filesDir, "launcher-export.$ext")
                val outPath = intent.getStringExtra("path")?.takeIf { it.isNotBlank() }?.let { java.io.File(it) } ?: defaultFile
                val includeSecrets = intent.getStringExtra("include_secrets").equals("true", ignoreCase = true)
                val passphrase = intent.getStringExtra("passphrase")
                val sections = de.faserf.configbackup.ConfigSection.parseCsv(intent.getStringExtra("sections"))
                val (doc, bytes) = adapter.exportBytes(asZip, includeSecrets, passphrase, sections)
                outPath.parentFile?.mkdirs()
                outPath.writeBytes(bytes)
                JSONObject()
                    .put("ok", true)
                    .put("path", outPath.absolutePath)
                    .put("sha256", doc.meta.contentSha256)
                    .put("bytes", bytes.size)
                    .put("format", ext)
                    .put("platform", doc.meta.platform.wire)
            }
            "import_full_config" -> {
                val sections = de.faserf.configbackup.ConfigSection.parseCsv(intent.getStringExtra("sections"))
                val mode = de.faserf.configbackup.ImportMode.fromWire(intent.getStringExtra("mode"))
                val passphrase = intent.getStringExtra("passphrase")
                val fromServer = intent.getStringExtra("from_server").orEmpty()
                val rawBytes: ByteArray = when {
                    fromServer.equals("latest", ignoreCase = true) -> {
                        val eco = app.ecosystem.configStore.current
                        de.faserf.configbackup.RemoteBackupClient().downloadLatest(
                            eco.mediaHubUrl,
                            eco.mediaHubToken,
                            eco.deviceId.ifBlank { "default" },
                        ).getOrThrow()
                    }
                    !intent.getStringExtra("path").isNullOrBlank() -> {
                        java.io.File(intent.getStringExtra("path")!!).readBytes()
                    }
                    !intent.getStringExtra("json").isNullOrBlank() -> {
                        intent.getStringExtra("json")!!.toByteArray(Charsets.UTF_8)
                    }
                    else -> return JSONObject().put("ok", false).put("error", "Provide path, json, or from_server=latest")
                }
                val bundle = de.faserf.configbackup.LauncherConfigBundle.read(rawBytes)
                adapter.importDocument(bundle.document, sections, mode, passphrase)
            }
            "backup_now" -> AutoBackupWorker.runBackupNow(context, auto = false, force = true)
            "backup_status" -> {
                val eco = app.ecosystem.configStore.current
                JSONObject()
                    .put("ok", true)
                    .put("auto_backup_enabled", eco.autoBackupEnabled)
                    .put("last_uploaded_at", AutoBackupScheduler.lastUploadedAt(context))
                    .put("last_uploaded_sha256", AutoBackupScheduler.lastUploadedSha256(context))
                    .put("platform", adapter.detectPlatform().wire)
                    .put("device_id", eco.deviceId)
            }
            else -> JSONObject().put("ok", false).put("error", "Unknown async cmd '$cmd'")
        }
    }

    private fun FlickApplication.flickConfigAdapter() = UnifiedLauncherConfigAdapter(this)

    companion object {
        const val ACTION_CONFIG_CMD = "de.fabiseitz.launcher.CONFIG_CMD"
        private val ASYNC_CONFIG_CMDS = setOf("export_full_config", "import_full_config", "backup_now", "backup_status")
    }
}
