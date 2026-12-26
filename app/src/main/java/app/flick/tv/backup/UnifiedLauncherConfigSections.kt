// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.content.Context
import app.flick.tv.FlickApplication
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.common.TuningConfigStore
import de.faserf.configbackup.SecretCrypto
import de.faserf.hamqtt.AndroidNotificationHiderPrefs
import de.faserf.hamqtt.NotificationHideRule
import de.faserf.hamqtt.NotificationHiderStore
import de.faserf.hamqtt.phonelink.PhoneLinkConfigStore
import de.faserf.plugin.PluginPlatform
import org.json.JSONArray
import org.json.JSONObject

/**
 * Helper codec for extended launcher configuration sections so
 * [UnifiedLauncherConfigAdapter] stays compact and modular (`<= 500` lines).
 */
internal object UnifiedLauncherConfigSections {
    private const val PREFS_PER_DEVICE_AUDIO = "faserf_audio_device_profiles_v1"
    private const val PREFS_PHONE_LINK = "faserf_phone_link_prefs"
    private const val PREFS_BUTTON_MAPPER = "faserf_button_mapper_prefs"

    fun exportTuning(tuning: TuningConfigStore?): JSONObject? {
        tuning ?: return null
        val values = JSONObject()
        val items = tuning.listSpecsWithValues()
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val key = item.optString("key")
            if (key.isNotBlank() && item.has("value") && !item.isNull("value")) {
                values.put(key, item.opt("value"))
            }
        }
        return JSONObject().put("values", values).put("items", items)
    }

    fun importTuning(tuning: TuningConfigStore?, obj: JSONObject, warnings: JSONArray): Boolean {
        tuning ?: return false
        var changed = false
        val valuesObj = obj.optJSONObject("values")
        if (valuesObj != null) {
            val keys = valuesObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val raw = valuesObj.opt(k)?.toString() ?: continue
                tuning.setByKey(k, raw)
                    .onSuccess { changed = true }
                    .onFailure { warnings.put("tuning.$k skipped: ${it.message}") }
            }
            return changed
        }
        val items = obj.optJSONArray("items")
        if (items != null) {
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val k = item.optString("key")
                if (k.isBlank() || !item.has("value") || item.isNull("value")) continue
                val raw = item.opt("value")?.toString() ?: continue
                tuning.setByKey(k, raw)
                    .onSuccess { changed = true }
                    .onFailure { warnings.put("tuning.$k skipped: ${it.message}") }
            }
            return changed
        }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val raw = obj.opt(k)?.toString() ?: continue
            tuning.setByKey(k, raw)
                .onSuccess { changed = true }
                .onFailure { warnings.put("tuning.$k skipped: ${it.message}") }
        }
        return changed
    }

    fun exportCinema(context: Context): JSONObject? = runCatching {
        JSONObject(CinemaSettingsStore(context).exportAllJson(0))
    }.getOrNull()

    fun importCinema(context: Context, obj: JSONObject, warnings: JSONArray): Boolean {
        val result = CinemaSettingsStore(context).importAllJson(obj.toString())
        result.onFailure { warnings.put("common.cinema skipped: ${it.message}") }
        return result.isSuccess
    }

    fun exportNotificationHider(context: Context): JSONObject? = runCatching {
        val store = NotificationHiderStore.get(context)
        JSONObject().put("rules", JSONArray(store.rulesJson()))
    }.getOrNull()

    fun importNotificationHider(context: Context, obj: JSONObject, warnings: JSONArray): Boolean = runCatching {
        val rulesArr = obj.optJSONArray("rules") ?: return false
        val parsed = buildList {
            for (i in 0 until rulesArr.length()) {
                val item = rulesArr.optJSONObject(i) ?: continue
                NotificationHideRule.fromJson(item)?.let(::add)
            }
        }
        NotificationHiderStore.get(context).saveRules(parsed)
        true
    }.onFailure { warnings.put("common.notificationHider skipped: ${it.message}") }.getOrDefault(false)

    fun exportPhoneLink(context: Context): JSONObject? = runCatching {
        val store = PhoneLinkConfigStore(context)
        JSONObject()
            .put("enabled", store.enabled)
            .put("auto_clipboard", store.autoClipboard)
            .put("hub_url", store.hubUrl)
            .put("device_id", store.deviceId)
            .put("muted_packages", JSONArray(store.mutedPackages.sorted()))
    }.getOrNull()

    fun importPhoneLink(context: Context, obj: JSONObject): Boolean = runCatching {
        val store = PhoneLinkConfigStore(context)
        if (obj.has("enabled")) store.enabled = obj.optBoolean("enabled", store.enabled)
        if (obj.has("auto_clipboard")) store.autoClipboard = obj.optBoolean("auto_clipboard", store.autoClipboard)
        if (obj.has("hub_url")) store.hubUrl = obj.optString("hub_url", store.hubUrl)
        if (obj.has("device_id") && obj.optString("device_id").isNotBlank()) {
            store.deviceId = obj.optString("device_id")
        }
        obj.optJSONArray("muted_packages")?.let { arr ->
            store.mutedPackages = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }.toSet()
        }
        true
    }.getOrDefault(false)

    fun exportPrefsSafe(context: Context, prefsName: String): JSONObject? {
        val all = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).all
        if (all.isEmpty()) return null
        val out = JSONObject()
        for ((k, v) in all) {
            if (SecretCrypto.isSecretKey(k)) continue
            when (v) {
                is Boolean, is Int, is Long, is Float, is Double, is String -> out.put(k, v)
                is Set<*> -> out.put(k, JSONArray(v.filterIsInstance<String>().sorted()))
            }
        }
        return if (out.length() > 0) out else null
    }

    fun importPrefsSafe(context: Context, prefsName: String, obj: JSONObject) {
        val editor = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).edit()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (SecretCrypto.isSecretKey(k)) continue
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

    fun exportPerDeviceAudio(context: Context): JSONObject? = exportPrefsSafe(context, PREFS_PER_DEVICE_AUDIO)

    fun importPerDeviceAudio(context: Context, obj: JSONObject) {
        val editor = context.getSharedPreferences(PREFS_PER_DEVICE_AUDIO, Context.MODE_PRIVATE).edit()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.opt(k)
            if (v is JSONObject || v is String) editor.putString(k, v.toString())
        }
        editor.apply()
    }

    fun exportButtonMapper(context: Context): JSONObject? = exportPrefsSafe(context, PREFS_BUTTON_MAPPER)

    fun importButtonMapper(context: Context, obj: JSONObject) = importPrefsSafe(context, PREFS_BUTTON_MAPPER, obj)

    fun exportPlugins(app: FlickApplication?): JSONObject {
        val ctrl = app?.ecosystem?.pluginStoreController
            ?: return JSONObject().put("enabledIds", JSONArray()).put("configs", JSONObject())
        val enabledIds = JSONArray()
        val disabledIds = JSONArray()
        val configs = JSONObject()
        val platformOverrides = JSONObject()
        for (plugin in ctrl.registry.list().sortedBy { it.manifest.slug }) {
            val slug = plugin.manifest.slug
            val stored = ctrl.configStore.load(plugin.manifest)
            if (stored.enabled && stored.installed) enabledIds.put(slug) else disabledIds.put(slug)
            if (stored.platformOverrides.isNotEmpty()) {
                val pObj = JSONObject()
                stored.platformOverrides.forEach { (k, v) -> pObj.put(k, v) }
                platformOverrides.put(slug, pObj)
            }
            val safeOpts = JSONObject()
            stored.options.forEach { (k, v) ->
                if (!SecretCrypto.isSecretKey(k) && v != null) safeOpts.put(k, v)
            }
            if (safeOpts.length() > 0) configs.put(slug, safeOpts)
        }
        return JSONObject()
            .put("enabledIds", enabledIds)
            .put("disabledIds", disabledIds)
            .put("platformOverrides", platformOverrides)
            .put("configs", configs)
    }

    fun importPlugins(app: FlickApplication?, pluginsObj: JSONObject, warnings: JSONArray): Boolean {
        val ctrl = app?.ecosystem?.pluginStoreController ?: return false
        var touched = false
        pluginsObj.optJSONArray("enabledIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val slug = arr.optString(i).trim()
                if (slug.isBlank()) continue
                if (ctrl.registry.get(slug) != null) {
                    ctrl.setEnabled(slug, true)
                    touched = true
                }
            }
        }
        pluginsObj.optJSONArray("disabledIds")?.let { arr ->
            for (i in 0 until arr.length()) {
                val slug = arr.optString(i).trim()
                if (slug.isBlank()) continue
                if (ctrl.registry.get(slug) != null) {
                    ctrl.setEnabled(slug, false)
                    touched = true
                }
            }
        }
        pluginsObj.optJSONObject("platformOverrides")?.let { overrides ->
            val slugs = overrides.keys()
            while (slugs.hasNext()) {
                val slug = slugs.next()
                if (ctrl.registry.get(slug) == null) continue
                val mapObj = overrides.optJSONObject(slug) ?: continue
                val pKeys = mapObj.keys()
                while (pKeys.hasNext()) {
                    val pKey = pKeys.next()
                    val plat = PluginPlatform.entries.firstOrNull {
                        it.name.equals(pKey, ignoreCase = true) || it.wireName.equals(pKey, ignoreCase = true)
                    } ?: continue
                    ctrl.setPlatformEnabled(slug, plat, mapObj.optBoolean(pKey))
                    touched = true
                }
            }
        }
        pluginsObj.optJSONObject("configs")?.let { cfgObj ->
            val slugs = cfgObj.keys()
            while (slugs.hasNext()) {
                val slug = slugs.next()
                val plugin = ctrl.registry.get(slug) ?: continue
                val rawOpts = cfgObj.optJSONObject(slug) ?: continue
                val existing = ctrl.configStore.load(plugin.manifest).options.toMutableMap()
                val oKeys = rawOpts.keys()
                while (oKeys.hasNext()) {
                    val k = oKeys.next()
                    if (SecretCrypto.isSecretKey(k)) continue
                    existing[k] = rawOpts.opt(k).takeUnless { it === JSONObject.NULL }
                }
                if (!ctrl.savePluginConfig(slug, existing)) {
                    warnings.put("plugins.configs.$slug validation skipped")
                } else {
                    touched = true
                }
            }
        }
        return touched
    }

    /** Ensure SmartSpace payload keys match [app.flick.tv.phone.DiscoverAndSmartSpaceStore.applySyncPatch]. */
    fun buildDiscoverSmartSpacePatch(phone: JSONObject): JSONObject? {
        val discoverObj = phone.optJSONObject("discover")
        val smartSpaceObj = phone.optJSONObject("smartSpace") ?: phone.optJSONObject("smart_space")
        if (discoverObj == null && smartSpaceObj == null) return null
        return JSONObject().apply {
            discoverObj?.let { put("discover", it) }
            smartSpaceObj?.let { put("smart_space", it) }
        }
    }

    @Suppress("unused")
    private fun touchPrefsRef() = AndroidNotificationHiderPrefs.PREFS_NAME + PREFS_PHONE_LINK
}
