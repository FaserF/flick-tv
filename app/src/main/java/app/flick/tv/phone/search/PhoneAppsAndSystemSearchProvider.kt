// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import app.flick.tv.apps.AppEntry
import app.flick.tv.phone.PhoneRecentAppsTracker
import app.flick.tv.phone.PhoneSearchEngine
import app.flick.tv.phone.PhoneSearchIndex
import app.flick.tv.phone.PhoneSystemActions
import app.flick.tv.phone.smartspace.SystemSignalsCollector
import de.faserf.search.InlineControl
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.SmartCalculatorAndConverter
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import java.util.Locale

/** On-device installed & virtual apps provider (keeps fast prefix/acronym/typo fuzzy ranking). */
class PhoneAppsSearchProvider(
    private val appsProvider: () -> List<AppEntry>,
    private val excludedProvider: () -> Set<String>,
    private val indexProvider: () -> PhoneSearchIndex,
    private val appSearchHitsProvider: () -> Set<String>,
    private val onLaunchApp: (AppEntry) -> Unit,
) : UniversalSearchProvider {
    override val id: String = "on_device_apps"
    override val scope: SearchScope = SearchScope.APPS
    override val isAsync: Boolean = false

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val apps = appsProvider()
        val excluded = excludedProvider()
        val q = query.cleanQuery.trim()
        if (q.isEmpty()) {
            if (!query.isExplicitCommand) return emptyList()
            val recent = PhoneRecentAppsTracker.recentList().mapNotNull { pkg -> apps.firstOrNull { it.packageName == pkg } }
            return recent.ifEmpty { apps.take(12) }.take(12).map { app -> toItem(app, 70.0) }
        }
        val res = PhoneSearchEngine.search(
            query = q,
            apps = apps,
            hiddenPackages = excluded,
            homeControls = emptyList(),
            precomputed = indexProvider(),
            recentPackages = PhoneRecentAppsTracker.recentList(),
        )
        val extraHits = appSearchHitsProvider()
        val merged = if (extraHits.isEmpty()) res.apps else {
            (res.apps + apps.filter { it.packageName in extraHits && it.packageName !in excluded })
                .distinctBy { "${it.userSerial}_${it.packageName}" }
        }
        return merged.take(if (query.isExplicitCommand) 20 else 12).mapIndexed { idx, app ->
            val exact = app.name.trim().equals(q, ignoreCase = true)
            val strong = idx == 0 && PhoneSearchEngine.isStrongAppMatch(q, app)
            val base = when {
                exact -> 132.0
                strong -> 118.0
                else -> (92.0 - idx * 4.0).coerceAtLeast(45.0)
            }
            toItem(app, base)
        }
    }

    private fun toItem(app: AppEntry, score: Double) = UniversalSearchItem(
        id = "app:${app.userSerial}:${app.packageName}",
        kind = SearchResultKind.APP,
        scope = SearchScope.APPS,
        title = app.name,
        subtitle = if (app.isWorkProfile) "Arbeit" else "",
        iconKey = "apps",
        baseScore = score,
        payload = app,
        onPrimaryAction = { onLaunchApp(app) },
    )
}

/** On-device calculator/unit converter & system quick actions (flashlight, timer, Wi-Fi, BT, volume, DND, lock). */
class PhoneSystemAndCalcSearchProvider(
    private val context: Context,
    private val onCloseDrawer: () -> Unit,
    private val onCopyText: (String) -> Unit,
) : UniversalSearchProvider {
    override val id: String = "system_and_calc"
    override val scope: SearchScope = SearchScope.SYSTEM
    override val isAsync: Boolean = false

    private var torchOn = false
    private val timerRegex = Regex("""(?:timer|wecker|alarm)\s+(\d+)\s*(s|sek|sec|m|min|h|std)?""", RegexOption.IGNORE_CASE)
    private val alarmRegex = Regex("""(?:wecker|alarm)\s+(\d{1,2}):(\d{2})""", RegexOption.IGNORE_CASE)

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim()
        val ql = q.lowercase(Locale.ROOT)
        val out = mutableListOf<UniversalSearchItem>()

        if (q.isNotEmpty()) {
            SmartCalculatorAndConverter.evaluate(q)?.let { calc ->
                out += UniversalSearchItem(
                    id = "calc:${calc.expression}",
                    kind = SearchResultKind.CALCULATOR_CONVERTER,
                    scope = SearchScope.SYSTEM,
                    title = "= ${calc.formattedValue}",
                    subtitle = calc.subtitle,
                    badge = "RECHNER",
                    iconKey = "calc",
                    baseScore = 135.0,
                    onPrimaryAction = { onCopyText(calc.copyValue) },
                )
            }
            alarmRegex.find(ql)?.let { m ->
                val hour = m.groupValues[1].toIntOrNull()?.takeIf { it in 0..23 }
                val min = m.groupValues[2].toIntOrNull()?.takeIf { it in 0..59 }
                if (hour != null && min != null) {
                    out += UniversalSearchItem(
                        id = "sys:alarm:$hour:$min",
                        kind = SearchResultKind.SYSTEM_ACTION,
                        scope = SearchScope.SYSTEM,
                        title = "Wecker auf %02d:%02d stellen".format(hour, min),
                        subtitle = "Android Uhr",
                        badge = "WECKER",
                        iconKey = "alarm",
                        baseScore = 122.0,
                        onPrimaryAction = {
                            onCloseDrawer()
                            launchIntent(
                                Intent(AlarmClock.ACTION_SET_ALARM)
                                    .putExtra(AlarmClock.EXTRA_HOUR, hour)
                                    .putExtra(AlarmClock.EXTRA_MINUTES, min)
                                    .putExtra(AlarmClock.EXTRA_SKIP_UI, false),
                            )
                        },
                    )
                }
            }
            timerRegex.find(ql)?.takeIf { alarmRegex.find(ql) == null }?.let { m ->
                val amount = m.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return@let
                val unit = m.groupValues[2].lowercase(Locale.ROOT)
                val seconds = when {
                    unit.startsWith("h") || unit.startsWith("std") -> amount * 3600
                    unit.startsWith("s") -> amount
                    else -> amount * 60
                }
                out += UniversalSearchItem(
                    id = "sys:timer:$seconds",
                    kind = SearchResultKind.SYSTEM_ACTION,
                    scope = SearchScope.SYSTEM,
                    title = "Timer für $amount ${if (unit.startsWith("s")) "Sek." else if (unit.startsWith("h") || unit.startsWith("std")) "Std." else "Min."} starten",
                    subtitle = "Android Uhr",
                    badge = "TIMER",
                    iconKey = "timer",
                    baseScore = 122.0,
                    onPrimaryAction = {
                        onCloseDrawer()
                        launchIntent(
                            Intent(AlarmClock.ACTION_SET_TIMER)
                                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                                .putExtra(AlarmClock.EXTRA_SKIP_UI, true),
                        )
                    },
                )
            }
        }

        val actions = listOf(
            Triple("flashlight", listOf("taschenlampe", "flashlight", "torch", "lampe", "licht"), "Taschenlampe"),
            Triple("wifi", listOf("wlan", "wifi", "internet", "netzwerk"), "WLAN & Internet"),
            Triple("bluetooth", listOf("bluetooth", "bt", "kopfhörer", "kopfh"), "Bluetooth"),
            Triple("volume", listOf("lautstärke", "volume", "ton", "audio", "stumm"), "Lautstärke-Panel"),
            Triple("dnd", listOf("nicht stören", "dnd", "ruhe", "silent", "fokus"), "Nicht stören"),
            Triple("lock", listOf("sperren", "lock", "bildschirm aus", "screen off"), "Bildschirm sperren"),
        )
        for ((key, keywords, label) in actions) {
            val matches = (ql.isEmpty() && query.isExplicitCommand) || keywords.any { it.contains(ql) || (ql.length >= 2 && ql.startsWith(it.take(3))) }
            if (!matches) continue
            val inline = if (key == "flashlight") {
                InlineControl.Toggle(
                    checked = torchOn,
                    onToggle = {
                        torchOn = !torchOn
                        SystemSignalsCollector.toggleFlashlight(context, !torchOn)
                    },
                )
            } else InlineControl.None
            out += UniversalSearchItem(
                id = "sys:$key",
                kind = SearchResultKind.SYSTEM_ACTION,
                scope = SearchScope.SYSTEM,
                title = label,
                subtitle = "Schnellaktion",
                iconKey = key,
                baseScore = if (keywords.any { it == ql }) 110.0 else 78.0,
                inlineControl = inline,
                onPrimaryAction = {
                    when (key) {
                        "flashlight" -> {
                            torchOn = !torchOn
                            SystemSignalsCollector.toggleFlashlight(context, !torchOn)
                        }
                        "wifi" -> {
                            onCloseDrawer()
                            val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIFI_SETTINGS
                            launchIntent(Intent(action))
                        }
                        "bluetooth" -> { onCloseDrawer(); launchIntent(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                        "volume" -> {
                            onCloseDrawer()
                            val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME else Settings.ACTION_SOUND_SETTINGS
                            launchIntent(Intent(action))
                        }
                        "dnd" -> { onCloseDrawer(); launchIntent(Intent("android.settings.ZEN_MODE_SETTINGS")) }
                        "lock" -> { onCloseDrawer(); PhoneSystemActions.tryLockScreen() }
                    }
                },
            )
        }
        return out
    }

    private fun launchIntent(intent: Intent) {
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}
