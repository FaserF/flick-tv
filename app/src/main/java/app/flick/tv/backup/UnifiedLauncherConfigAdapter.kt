// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.content.Context
import android.content.pm.PackageManager
import app.flick.tv.BuildConfig
import app.flick.tv.FlickApplication
import app.flick.tv.phone.DiscoverAndSmartSpaceStore
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneWorkspaceCodec
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.settings.SettingsCodec
import app.flick.tv.style.MaterialYouPrefsStore
import de.faserf.common.EcosystemConfigKeys
import de.faserf.common.FaserfLocaleManager
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.configbackup.ConfigDiffSummary
import de.faserf.configbackup.ConfigPlatform
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.ImportMode
import de.faserf.configbackup.LauncherConfigBundle
import de.faserf.configbackup.LauncherConfigCodec
import de.faserf.configbackup.LauncherConfigDiff
import de.faserf.configbackup.LauncherConfigDocument
import de.faserf.configbackup.SecretCrypto
import de.faserf.wallpaperstyle.WallpaperStyleJsonCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Full-fidelity bridge between every Android TV & Smartphone store and the
 * canonical `de.faserf.configbackup` v2 schema (JSON & ZIP).
 */
class UnifiedLauncherConfigAdapter(private val context: Context) {
    private val appContext = context.applicationContext
    private val app: FlickApplication? get() = appContext as? FlickApplication

    fun detectPlatform(): ConfigPlatform {
        val override = app?.ecosystem?.configStore?.current?.formFactorOverride.orEmpty().lowercase()
        return when (override) {
            "tv" -> ConfigPlatform.ANDROID_TV
            "phone" -> ConfigPlatform.ANDROID_PHONE
            else -> if (appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
                ConfigPlatform.ANDROID_TV
            } else {
                ConfigPlatform.ANDROID_PHONE
            }
        }
    }

    fun exportDocument(
        includePlaintextSecrets: Boolean = false,
        secretsPassphrase: String? = null,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
    ): LauncherConfigDocument {
        val host = app?.ecosystem
        val runtime = app?.runtime
        val ecoCfg = host?.configStore?.current ?: FaserfRuntimeConfig()
        val platform = detectPlatform()

        val common = JSONObject()
        val ecoObj = JSONObject()
        for (spec in EcosystemConfigKeys.SPECS) {
            val v = EcosystemConfigKeys.getValue(ecoCfg, spec.key)
            if (v != null && (includePlaintextSecrets || !spec.secret || !secretsPassphrase.isNullOrBlank())) {
                ecoObj.put(spec.key, v)
            }
        }
        common.put("ecosystem", ecoObj)
        common.put("materialYou", WallpaperStyleJsonCodec.encodeConfig(MaterialYouPrefsStore.get(appContext).current))
        host?.tuning?.let { common.put("tuning", JSONObject(it.listSpecsWithValues().toString().let { "{\"items\":$it}" })) }
        common.put("locale", FaserfLocaleManager.readPersistedMode(appContext))
        common.put("wallpaper", UnifiedWallpaperStore.summaryJson(appContext))

        val tv = JSONObject()
        runtime?.store?.state?.value?.let { ls ->
            val encoded = SettingsCodec.write(ls)
            val profiles = encoded.optJSONArray("profiles")
            if (profiles != null) {
                for (i in 0 until profiles.length()) {
                    profiles.optJSONObject(i)?.apply { remove("pinSalt"); remove("pinHash"); remove("pin") }
                }
            }
            tv.put("launcherSettings", encoded)
        }
        tv.put(
            "homeChannels",
            JSONObject()
                .put("rowOrder", ecoCfg.homeRowOrder)
                .put("hiddenRows", ecoCfg.hiddenHomeRows)
                .put("topSpacerDp", ecoCfg.homeTopSpacerDp)
                .put("channels", runCatching { JSONArray(ecoCfg.tvHomeChannelsJson.ifBlank { "[]" }) }.getOrDefault(JSONArray()))
                .put("customTvInputNamesEnabled", ecoCfg.customTvInputNamesEnabled)
                .put("customTvInputNamesJson", ecoCfg.customTvInputNamesJson),
        )
        tv.put("smartWidgets", exportSmartWidgets())

        val phone = JSONObject()
        val wsJson = JSONObject(PhoneWorkspaceCodec.encode(PhoneWorkspaceStore.get(appContext).current))
        phone.put("workspace", wsJson)
        phone.put("phonePrefs", PhoneLauncherPrefsStore.get(appContext).exportFullJson())
        val dsJson = DiscoverAndSmartSpaceStore.get(appContext).exportSyncJson()
        phone.put("discover", dsJson.optJSONObject("discover") ?: dsJson)
        dsJson.optJSONObject("smartSpace")?.let { phone.put("smartSpace", it) }
        phone.put("smartWidgets", exportSmartWidgets())
        exportPrefsAsJson(PREFS_PRIVATE_DNS)?.let { phone.put("privateDns", it) }
        exportPrefsAsJson(PREFS_HANDOFF_RULES)?.let { phone.put("handoffRoomRules", it) }
        exportPrefsAsJson(PREFS_CLIPBOARD)?.let { phone.put("clipboardPrefs", it) }
        exportPrefsAsJson(PREFS_ALIASES)?.let { phone.put("aliases", it) }
        exportPrefsAsJson(PREFS_PC_REMOTE)?.let { phone.put("pcRemoteHosts", it) }

        val plugins = exportPluginsSummary()
        val rawSections = JSONObject()
            .put("common", common)
            .put("tv", tv)
            .put("phone", phone)
            .put("plugins", plugins)

        val rawSections = JSONObject()
            .put("common", common)
            .put("tv", tv)
            .put("phone", phone)
            .put("plugins", plugins)

        val filtered = LauncherConfigCodec.filterSections(
            LauncherConfigCodec.create(
                platform = platform,
                deviceId = ecoCfg.deviceId.ifBlank { "android-local" },
                deviceName = ecoCfg.deviceName.ifBlank { android.os.Build.MODEL ?: "Android" },
                appVersion = BuildConfig.VERSION_NAME,
                sections = rawSections,
                includePlaintextSecrets = true,
                includedSections = selectedSections,
            ),
            selectedSections,
        )
        return LauncherConfigCodec.create(
            platform = platform,
            deviceId = ecoCfg.deviceId.ifBlank { "android-local" },
            deviceName = ecoCfg.deviceName.ifBlank { android.os.Build.MODEL ?: "Android" },
            appVersion = BuildConfig.VERSION_NAME,
            sections = filtered,
            includePlaintextSecrets = includePlaintextSecrets,
            secretsPassphrase = secretsPassphrase,
            includedSections = selectedSections,
        )
    }

    fun exportBytes(
        asZip: Boolean,
        includePlaintextSecrets: Boolean = false,
        secretsPassphrase: String? = null,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
    ): Pair<LauncherConfigDocument, ByteArray> {
        val doc = exportDocument(includePlaintextSecrets, secretsPassphrase, selectedSections)
        val out = ByteArrayOutputStream()
        if (asZip) {
            LauncherConfigBundle.writeZip(out, doc, emptyMap())
        } else {
            LauncherConfigBundle.writeJson(out, doc, pretty = true)
        }
        return doc to out.toByteArray()
    }

    fun previewDiff(doc: LauncherConfigDocument): ConfigDiffSummary =
        LauncherConfigDiff.summarize(doc, runCatching { exportDocument() }.getOrNull())

    suspend fun importDocument(
        doc: LauncherConfigDocument,
        sections: Set<ConfigSection> = ConfigSection.ALL,
        mode: ImportMode = ImportMode.REPLACE_SECTIONS,
        passphrase: String? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val host = app?.ecosystem
        val runtime = app?.runtime
        val warnings = JSONArray()
        val applied = JSONArray()
        val filtered = LauncherConfigCodec.filterSections(doc, sections)

        // Optional encrypted secrets decryption
        val decryptedSecrets: JSONObject? = if (doc.secretsEnc != null && !passphrase.isNullOrBlank()) {
            runCatching { SecretCrypto.decryptSecrets(doc.secretsEnc!!, passphrase) }
                .onFailure { warnings.put("Could not decrypt secretsEnc: ${it.message}") }
                .getOrNull()
        } else {
            if (doc.secretsEnc != null) warnings.put("Encrypted secrets skipped (no passphrase provided).")
            null
        }

        // Common: Ecosystem services, Material You, Locale, Wallpaper
        filtered.optJSONObject("common")?.let { common ->
            common.optJSONObject("ecosystem")?.let { eco ->
                val merged = JSONObject(eco.toString())
                decryptedSecrets?.let { applySecretPaths(merged, "common.ecosystem.", it) }
                doc.secrets?.let { applySecretPaths(merged, "common.ecosystem.", it) }
                if (host != null) {
                    host.configStore.applyJsonPatch(merged)
                    applied.put("common.ecosystem")
                }
            }
            common.optJSONObject("materialYou")?.let { mu ->
                runCatching { WallpaperStyleJsonCodec.decodeConfig(mu) }.getOrNull()?.let { cfg ->
                    MaterialYouPrefsStore.get(appContext).update { cfg }
                    applied.put("common.materialYou")
                }
            }
            common.optString("locale").takeIf { it.isNotBlank() }?.let { loc ->
                FaserfLocaleManager.persistMode(appContext, loc)
                host?.configStore?.applyJsonPatch(JSONObject().put("app_language", loc))
                applied.put("common.locale")
            }
            common.optJSONObject("wallpaper")?.let { wp ->
                val srcMode = wp.optString("source_mode", wp.optString("sourceMode"))
                val interval = wp.optInt("interval_seconds", wp.optInt("intervalSeconds", -1))
                if (srcMode.isNotBlank() || interval > 0) {
                    UnifiedWallpaperStore.updateSettings(
                        appContext,
                        sourceMode = srcMode.takeIf { it.isNotBlank() }?.let(de.faserf.common.WallpaperSourceMode::fromId),
                        intervalSeconds = interval.takeIf { it > 0 },
                    )
                    applied.put("common.wallpaper")
                }
            }
        }

        // TV settings & channels
        filtered.optJSONObject("tv")?.let { tv ->
            tv.optJSONObject("homeChannels")?.let { hc ->
                val patch = JSONObject()
                if (hc.has("rowOrder")) patch.put("home_row_order", hc.optString("rowOrder"))
                if (hc.has("hiddenRows")) patch.put("hidden_home_rows", hc.optString("hiddenRows"))
                if (hc.has("topSpacerDp")) patch.put("home_top_spacer_dp", hc.optInt("topSpacerDp", 84))
                hc.optJSONArray("channels")?.let { arr ->
                    patch.put("tv_home_channels_json", arr.toString())
                }
                if (hc.has("customTvInputNamesEnabled")) {
                    patch.put("custom_tv_input_names_enabled", hc.optBoolean("customTvInputNamesEnabled"))
                }
                if (hc.has("customTvInputNamesJson")) {
                    patch.put("custom_tv_input_names_json", hc.optString("customTvInputNamesJson"))
                }
                if (patch.length() > 0 && host != null) {
                    host.configStore.applyJsonPatch(patch)
                    applied.put("tv.homeChannels")
                }
            }
            tv.optJSONObject("smartWidgets")?.let {
                importSmartWidgets(it)
                applied.put("tv.smartWidgets")
            }
            tv.optJSONObject("launcherSettings")?.let { lsJson ->
                if (runtime != null) {
                    val cur = runtime.store.state.value
                    val incoming = runCatching { SettingsCodec.read(lsJson) }.getOrNull()
                    if (incoming != null) {
                        runtime.store.update { prev ->
                            prev.copy(
                                largeText = incoming.largeText,
                                compactTiles = incoming.compactTiles,
                                showHomeAssistant = incoming.showHomeAssistant,
                                showSettings = incoming.showSettings,
                                showWallpaper = incoming.showWallpaper,
                                showWeather = incoming.showWeather,
                                clock24 = incoming.clock24,
                                showContinue = incoming.showContinue,
                                navigationSound = incoming.navigationSound,
                                weatherLocation = incoming.weatherLocation ?: prev.weatherLocation,
                                favorites = incoming.favorites ?: prev.favorites,
                                appearance = incoming.appearance,
                            )
                        }
                        if (mode == ImportMode.REPLACE_SECTIONS && incoming.profiles.isNotEmpty() && cur.profiles.size == incoming.profiles.size) {
                            applied.put("tv.launcherSettings")
                        } else {
                            applied.put("tv.launcherSettings")
                        }
                    }
                }
            }
        }

        // Phone workspace, prefs, Discover+, SmartSpace, widgets, DNS, aliases, handoff
        filtered.optJSONObject("phone")?.let { phone ->
            phone.optJSONObject("workspace")?.let { wsObj ->
                val decoded = PhoneWorkspaceCodec.decode(wsObj.toString())
                if (decoded != null) {
                    PhoneWorkspaceStore.get(appContext).replaceState(decoded)
                    applied.put("phone.workspace")
                } else {
                    warnings.put("Invalid phone.workspace payload skipped.")
                }
            }
            phone.optJSONObject("phonePrefs")?.let { pp ->
                PhoneLauncherPrefsStore.get(appContext).applyFullJson(pp)
                applied.put("phone.phonePrefs")
            }
            val discoverObj = phone.optJSONObject("discover")
            val smartSpaceObj = phone.optJSONObject("smartSpace")
            if (discoverObj != null || smartSpaceObj != null) {
                val combined = JSONObject().apply {
                    discoverObj?.let { put("discover", it) }
                    smartSpaceObj?.let { put("smartSpace", it) }
                }
                DiscoverAndSmartSpaceStore.get(appContext).applySyncPatch(combined)
                applied.put("phone.discoverSmartSpace")
            }
            phone.optJSONObject("smartWidgets")?.let {
                importSmartWidgets(it)
                applied.put("phone.smartWidgets")
            }
            phone.optJSONObject("privateDns")?.let { importPrefsFromJson(PREFS_PRIVATE_DNS, it); applied.put("phone.privateDns") }
            phone.optJSONObject("handoffRoomRules")?.let { importPrefsFromJson(PREFS_HANDOFF_RULES, it); applied.put("phone.handoffRoomRules") }
            phone.optJSONObject("clipboardPrefs")?.let { importPrefsFromJson(PREFS_CLIPBOARD, it); applied.put("phone.clipboardPrefs") }
            phone.optJSONObject("aliases")?.let { importPrefsFromJson(PREFS_ALIASES, it); applied.put("phone.aliases") }
            phone.optJSONObject("pcRemoteHosts")?.let { importPrefsFromJson(PREFS_PC_REMOTE, it); applied.put("phone.pcRemoteHosts") }
        }

        // Sync 24h auto-backup scheduler state after import
        AutoBackupScheduler.syncWithConfig(appContext)

        JSONObject()
            .put("ok", true)
            .put("platform", detectPlatform().wire)
            .put("appliedSections", applied)
            .put("warnings", warnings)
    }

    private fun exportSmartWidgets(): JSONObject {
        val prefs = appContext.getSharedPreferences("smart_widget_prefs", Context.MODE_PRIVATE)
        return JSONObject()
            .put("pinned_ids", prefs.getString("pinned_ids", "").orEmpty())
            .put("hidden_ids", prefs.getString("hidden_ids", "").orEmpty())
            .put("manual_order", prefs.getString("manual_order", "").orEmpty())
    }

    private fun importSmartWidgets(obj: JSONObject) {
        appContext.getSharedPreferences("smart_widget_prefs", Context.MODE_PRIVATE).edit()
            .apply {
                if (obj.has("pinned_ids")) putString("pinned_ids", obj.optString("pinned_ids"))
                if (obj.has("hidden_ids")) putString("hidden_ids", obj.optString("hidden_ids"))
                if (obj.has("manual_order")) putString("manual_order", obj.optString("manual_order"))
            }.apply()
    }

    private fun exportPrefsAsJson(name: String): JSONObject? {
        val prefs = appContext.getSharedPreferences(name, Context.MODE_PRIVATE)
        val all = prefs.all
        if (all.isEmpty()) return null
        val out = JSONObject()
        for ((k, v) in all) {
            if (de.faserf.configbackup.SecretCrypto.isSecretKey(k)) continue
            when (v) {
                is Boolean, is Int, is Long, is Float, is Double, is String -> out.put(k, v)
                is Set<*> -> out.put(k, JSONArray(v.filterIsInstance<String>().sorted()))
            }
        }
        return if (out.length() > 0) out else null
    }

    private fun importPrefsFromJson(name: String, obj: JSONObject) {
        val editor = appContext.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            when (val v = obj.opt(k)) {
                is Boolean -> editor.putBoolean(k, v)
                is Int -> editor.putInt(k, v)
                is Long -> editor.putLong(k, v)
                is Double -> editor.putFloat(k, v.toFloat())
                is String -> editor.putString(k, v)
                is JSONArray -> editor.putStringSet(k, (0 until v.length()).mapNotNull { v.optString(it) }.toSet())
            }
        }
        editor.apply()
    }

    private fun exportPluginsSummary(): JSONObject =
        JSONObject().put("enabledIds", JSONArray()).put("configs", JSONObject())

    private fun applySecretPaths(target: JSONObject, prefix: String, flatSecrets: JSONObject) {
        val keys = flatSecrets.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k.startsWith(prefix)) {
                target.put(k.removePrefix(prefix), flatSecrets.opt(k))
            }
        }
    }

    companion object {
        private const val PREFS_PRIVATE_DNS = "private_dns_tile_prefs"
        private const val PREFS_HANDOFF_RULES = "universal_handoff_room_rules"
        private const val PREFS_CLIPBOARD = "universal_clipboard_prefs"
        private const val PREFS_ALIASES = "alias_icon_manager"
        private const val PREFS_PC_REMOTE = "windows_pc_remote_prefs"
    }
}
