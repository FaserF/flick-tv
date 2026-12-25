// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.BatteryManager
import app.flick.tv.apps.AppEntry
import de.faserf.hamqtt.PhoneNotificationBadge
import org.json.JSONObject
import java.util.Calendar

data class PredictionContextSignals(
    val hourOfDay: Int = 12,
    val isWeekend: Boolean = false,
    val audioOutputConnected: Boolean = false,
    val isCharging: Boolean = false,
    val atHomeConnected: Boolean = false,
)

data class PredictorHistory(
    val hourlyCounts: Map<String, Map<Int, Int>> = emptyMap(),
    val weekdayCounts: Map<String, Int> = emptyMap(),
    val weekendCounts: Map<String, Int> = emptyMap(),
    val transitions: Map<String, Map<String, Int>> = emptyMap(),
    val lastLaunchedPkg: String = "",
)

data class PixelAiCapabilityStatus(
    val aiCoreInstalled: Boolean,
    val appPredictionSupported: Boolean,
    val summary: String,
)

/**
 * Pure on-device multi-signal contextual app prediction engine.
 * Fuses Pixel System Intelligence (`AppPredictionManager`), 24h time-of-day histograms,
 * weekday/weekend patterns, live audio/charging/home context, Markov transitions,
 * and unread notification urgency — completely offline with zero cloud calls.
 */
object ContextualAppPredictor {
    private const val PREFS = "contextual_app_predictor_v1"
    private const val K_HISTORY = "history_json"

    private val AUDIO_HINTS = listOf("music", "spotify", "youtube", "audio", "podcast", "radio", "media", "cinema", "jellyfin", "netflix", "twitch")
    private val HOME_HINTS = listOf("homeassistant", "smart", "googlehome", "remote", "tv", "hue", "lights", "camera")
    private val CHARGE_HINTS = listOf("cinema", "video", "youtube", "netflix", "music", "alarm", "clock", "deskclock")

    fun detectPixelAiCapabilities(context: Context): PixelAiCapabilityStatus {
        val aiCore = runCatching {
            context.packageManager.getPackageInfo("com.google.android.aicore", 0)
            true
        }.getOrDefault(false)
        val appPred = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R && runCatching {
            context.getSystemService(Class.forName("android.app.prediction.AppPredictionManager")) != null
        }.getOrDefault(false)
        val summary = when {
            aiCore && appPred -> "Pixel AICore (Gemini Nano) & System Intelligence active"
            appPred -> "AppPredictionManager active · Local contextual fallback"
            aiCore -> "Pixel AICore active · Local contextual engine"
            else -> "On-device contextual engine (6 signals)"
        }
        return PixelAiCapabilityStatus(aiCoreInstalled = aiCore, appPredictionSupported = appPred, summary = summary)
    }

    fun readSignals(context: Context, haConfigured: Boolean = false): PredictionContextSignals {
        val cal = Calendar.getInstance()
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        val isWeekend = dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
        val audioConnected = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.any {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
        }.getOrDefault(false)
        val charging = runCatching {
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        }.getOrDefault(false)
        return PredictionContextSignals(
            hourOfDay = hour,
            isWeekend = isWeekend,
            audioOutputConnected = audioConnected,
            isCharging = charging,
            atHomeConnected = haConfigured,
        )
    }

    fun recordLaunch(context: Context, packageName: String, haConfigured: Boolean = false) {
        if (packageName.isBlank() || packageName == context.packageName) return
        val signals = readSignals(context, haConfigured)
        val current = loadHistory(context)
        val updated = recordIntoHistory(current, packageName, signals.hourOfDay, signals.isWeekend)
        saveHistory(context, updated)
    }

    fun recordIntoHistory(
        history: PredictorHistory,
        packageName: String,
        hourOfDay: Int,
        isWeekend: Boolean,
    ): PredictorHistory {
        val normHour = hourOfDay.coerceIn(0, 23)
        val nextHourly = history.hourlyCounts.toMutableMap()
        val pkgHours = (nextHourly[packageName] ?: emptyMap()).toMutableMap()
        pkgHours[normHour] = (pkgHours[normHour] ?: 0) + 1
        nextHourly[packageName] = pkgHours

        val nextWeekday = history.weekdayCounts.toMutableMap()
        val nextWeekend = history.weekendCounts.toMutableMap()
        if (isWeekend) nextWeekend[packageName] = (nextWeekend[packageName] ?: 0) + 1
        else nextWeekday[packageName] = (nextWeekday[packageName] ?: 0) + 1

        val nextTransitions = history.transitions.toMutableMap()
        val prev = history.lastLaunchedPkg
        if (prev.isNotBlank() && prev != packageName) {
            val targets = (nextTransitions[prev] ?: emptyMap()).toMutableMap()
            targets[packageName] = (targets[packageName] ?: 0) + 1
            nextTransitions[prev] = targets
        }

        return PredictorHistory(
            hourlyCounts = nextHourly,
            weekdayCounts = nextWeekday,
            weekendCounts = nextWeekend,
            transitions = nextTransitions,
            lastLaunchedPkg = packageName,
        )
    }

    /** Pure JVM ranking function combining all 6 signals. */
    fun rankApps(
        allApps: List<AppEntry>,
        systemPredictionPackages: List<String>,
        badges: Map<String, PhoneNotificationBadge>,
        signals: PredictionContextSignals,
        history: PredictorHistory,
        excludedPackages: Set<String> = emptySet(),
        limit: Int = 8,
    ): List<AppEntry> {
        if (limit <= 0 || allApps.isEmpty()) return emptyList()
        val sysRank = systemPredictionPackages.withIndex().associate { it.value to (1f - (it.index * 0.1f)).coerceAtLeast(0.1f) }
        val prevTransitions = history.transitions[history.lastLaunchedPkg].orEmpty()

        return allApps
            .asSequence()
            .filter { it.packageName !in excludedPackages && !it.isPrivateSpace }
            .map { app ->
                val pkg = app.packageName
                val lowered = "${pkg.lowercase()} ${app.name.lowercase()}"
                var score = 0f

                // 1. Pixel System Intelligence AppPredictionManager
                score += (sysRank[pkg] ?: 0f) * 40f

                // 2. 24-hour time-of-day histogram (current hour ± 1h)
                val hours = history.hourlyCounts[pkg].orEmpty()
                val curH = signals.hourOfDay.coerceIn(0, 23)
                val hourScore = (hours[curH] ?: 0) * 3.0f +
                    (hours[(curH + 23) % 24] ?: 0) * 1.2f +
                    (hours[(curH + 1) % 24] ?: 0) * 1.2f
                score += hourScore.coerceAtMost(28f)

                // 3. Weekday vs weekend pattern
                val dayHits = if (signals.isWeekend) history.weekendCounts[pkg] ?: 0 else history.weekdayCounts[pkg] ?: 0
                score += (dayHits * 1.5f).coerceAtMost(14f)

                // 4. Hardware & environment context
                if (signals.audioOutputConnected && AUDIO_HINTS.any { it in lowered }) score += 22f
                if (signals.atHomeConnected && HOME_HINTS.any { it in lowered }) score += 16f
                if (signals.isCharging && CHARGE_HINTS.any { it in lowered }) score += 10f

                // 5. Markov app transition chain
                val transHits = prevTransitions[pkg] ?: 0
                score += (transHits * 6f).coerceAtMost(24f)

                // 6. Unread notification urgency
                val unread = badges[pkg]?.count ?: 0
                if (unread > 0) score += (10f + unread * 2.5f).coerceAtMost(20f)

                app to score
            }
            .filter { it.second > 0f }
            .sortedWith(compareByDescending<Pair<AppEntry, Float>> { it.second }.thenBy { it.first.name.lowercase() })
            .map { it.first }
            .distinctBy { it.packageName }
            .take(limit)
            .toList()
    }

    fun loadHistory(context: Context): PredictorHistory = runCatching {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_HISTORY, null)
            ?: return PredictorHistory()
        val root = JSONObject(raw)
        val hourly = mutableMapOf<String, Map<Int, Int>>()
        root.optJSONObject("h")?.let { hObj ->
            hObj.keys().forEach { pkg ->
                val inner = hObj.optJSONObject(pkg) ?: return@forEach
                val m = mutableMapOf<Int, Int>()
                inner.keys().forEach { hk -> hk.toIntOrNull()?.let { m[it] = inner.optInt(hk, 0) } }
                hourly[pkg] = m
            }
        }
        val weekday = mutableMapOf<String, Int>()
        root.optJSONObject("wd")?.let { obj -> obj.keys().forEach { weekday[it] = obj.optInt(it, 0) } }
        val weekend = mutableMapOf<String, Int>()
        root.optJSONObject("we")?.let { obj -> obj.keys().forEach { weekend[it] = obj.optInt(it, 0) } }
        val trans = mutableMapOf<String, Map<String, Int>>()
        root.optJSONObject("tr")?.let { tObj ->
            tObj.keys().forEach { from ->
                val inner = tObj.optJSONObject(from) ?: return@forEach
                val m = mutableMapOf<String, Int>()
                inner.keys().forEach { to -> m[to] = inner.optInt(to, 0) }
                trans[from] = m
            }
        }
        PredictorHistory(hourly, weekday, weekend, trans, root.optString("last", ""))
    }.getOrDefault(PredictorHistory())

    private fun saveHistory(context: Context, h: PredictorHistory) {
        runCatching {
            val hObj = JSONObject()
            h.hourlyCounts.entries.take(80).forEach { (pkg, hrs) ->
                val inner = JSONObject()
                hrs.forEach { (hr, cnt) -> inner.put(hr.toString(), cnt) }
                hObj.put(pkg, inner)
            }
            val wdObj = JSONObject().apply { h.weekdayCounts.entries.take(80).forEach { put(it.key, it.value) } }
            val weObj = JSONObject().apply { h.weekendCounts.entries.take(80).forEach { put(it.key, it.value) } }
            val trObj = JSONObject()
            h.transitions.entries.take(50).forEach { (from, targets) ->
                val inner = JSONObject()
                targets.entries.sortedByDescending { it.value }.take(8).forEach { (to, cnt) -> inner.put(to, cnt) }
                trObj.put(from, inner)
            }
            val root = JSONObject()
                .put("h", hObj)
                .put("wd", wdObj)
                .put("we", weObj)
                .put("tr", trObj)
                .put("last", h.lastLaunchedPkg)
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(K_HISTORY, root.toString()).apply()
        }
    }
}
