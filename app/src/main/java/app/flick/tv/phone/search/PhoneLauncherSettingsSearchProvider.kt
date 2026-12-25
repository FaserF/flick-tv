// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.phone.PhoneLauncherPrefsStore
import de.faserf.common.EcosystemConfigStore
import de.faserf.search.InlineControl
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import de.faserf.settingsui.SettingsSchema
import java.util.Locale

data class SearchableLauncherSetting(
    val id: String,
    val title: String,
    val subtitle: String,
    val keywords: List<String>,
    val sectionId: String = SettingsSchema.SECTION_LAUNCHER,
    val entryId: String? = null,
    val overlayOverride: EcosystemOverlay? = null,
    val toggleState: (() -> Boolean)? = null,
    val onToggle: (() -> Unit)? = null,
)

/**
 * Indexes ALL Launcher & Phone settings with inline boolean toggles and exact deep-jump
 * into [EcosystemOverlay.LauncherSettings]. Supports German & English keywords.
 */
class PhoneLauncherSettingsSearchProvider(
    private val context: Context,
    private val prefsStore: PhoneLauncherPrefsStore,
    private val configStore: EcosystemConfigStore,
    private val ecosystem: FaserfEcosystemHost?,
    private val onCloseDrawer: () -> Unit,
) : UniversalSearchProvider {
    override val id: String = "launcher_settings"
    override val scope: SearchScope = SearchScope.SETTINGS
    override val isAsync: Boolean = false

    private val entries: List<SearchableLauncherSetting> = buildCatalog()

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty() && !query.isExplicitCommand) return emptyList()
        val scored = entries.mapNotNull { entry ->
            val score = scoreSetting(entry, q, query.isExplicitCommand) ?: return@mapNotNull null
            entry to score
        }.sortedByDescending { it.second }.take(if (query.isExplicitCommand) 20 else 6)

        return scored.map { (entry, score) ->
            val toggle = entry.toggleState
            val flip = entry.onToggle
            val inline = if (toggle != null && flip != null) {
                InlineControl.Toggle(checked = toggle(), onToggle = flip)
            } else {
                InlineControl.None
            }
            UniversalSearchItem(
                id = "setting:${entry.id}",
                kind = SearchResultKind.LAUNCHER_SETTING,
                scope = SearchScope.SETTINGS,
                title = entry.title,
                subtitle = entry.subtitle,
                badge = if (toggle != null) if (toggle()) "AN" else "AUS" else null,
                iconKey = "settings",
                baseScore = score.toDouble(),
                inlineControl = inline,
                onPrimaryAction = {
                    if (flip != null && q.contains("toggle")) {
                        flip()
                    } else {
                        onCloseDrawer()
                        val target = entry.overlayOverride
                            ?: EcosystemOverlay.LauncherSettings(entry.sectionId, entry.entryId)
                        ecosystem?.openOverlay(target)
                    }
                },
            )
        }
    }

    private fun scoreSetting(entry: SearchableLauncherSetting, ql: String, explicit: Boolean): Int? {
        if (ql.isEmpty()) return if (explicit) 70 else null
        val t = entry.title.lowercase(Locale.ROOT)
        val s = entry.subtitle.lowercase(Locale.ROOT)
        return when {
            t == ql -> 118
            t.startsWith(ql) -> 104
            entry.keywords.any { it == ql } -> 102
            entry.keywords.any { it.startsWith(ql) } -> 92
            t.contains(ql) -> 84
            entry.keywords.any { it.contains(ql) } -> 78
            s.contains(ql) -> 56
            else -> null
        }
    }

    private fun buildCatalog(): List<SearchableLauncherSetting> = listOf(
        // Home & Grid
        SearchableLauncherSetting(
            "auto_dpi_grid", "Auto-DPI Raster", "Launcher › Startbildschirm",
            listOf("grid", "raster", "dpi", "spalten", "reihen", "columns", "rows", "layout"),
            entryId = "phone_auto_dpi_grid",
            toggleState = { prefsStore.state.value.autoDpiGrid },
            onToggle = { prefsStore.update { it.copy(autoDpiGrid = !it.autoDpiGrid) } },
        ),
        SearchableLauncherSetting(
            "home_labels", "App-Namen auf Home", "Launcher › Startbildschirm",
            listOf("labels", "namen", "beschriftung", "text", "home"),
            entryId = "phone_home_labels",
            toggleState = { prefsStore.state.value.showHomeLabels },
            onToggle = { prefsStore.update { it.copy(showHomeLabels = !it.showHomeLabels) } },
        ),
        SearchableLauncherSetting(
            "lock_layout", "Startbildschirm sperren", "Launcher › Startbildschirm",
            listOf("lock", "sperren", "layout", "freeze", "festsetzen"),
            entryId = "phone_lock_layout",
            toggleState = { prefsStore.state.value.lockLayout },
            onToggle = { prefsStore.update { it.copy(lockLayout = !it.lockLayout) } },
        ),
        SearchableLauncherSetting(
            "compact_margins", "Kompakte Ränder", "Launcher › Startbildschirm",
            listOf("margins", "ränder", "abstand", "compact", "spacing"),
            entryId = "phone_compact_margins",
            toggleState = { prefsStore.state.value.compactMargins },
            onToggle = { prefsStore.update { it.copy(compactMargins = !it.compactMargins) } },
        ),
        SearchableLauncherSetting(
            "one_hand", "Einhand-Modus", "Launcher › Gesten",
            listOf("one hand", "einhand", "reachability", "runterziehen"),
            entryId = "phone_one_hand",
            toggleState = { prefsStore.state.value.oneHandReachability },
            onToggle = { prefsStore.update { it.copy(oneHandReachability = !it.oneHandReachability) } },
        ),
        // Icons & Style
        SearchableLauncherSetting(
            "themed_icons", "Themed Icons (Monet)", "Launcher › Icons",
            listOf("themed", "icons", "monet", "farbe", "color", "symbol", "design"),
            entryId = "phone_themed_icons",
            toggleState = { prefsStore.state.value.themedIcons },
            onToggle = { prefsStore.update { it.copy(themedIcons = !it.themedIcons) } },
        ),
        SearchableLauncherSetting(
            "notif_dots", "Benachrichtigungspunkte", "Launcher › Icons",
            listOf("badges", "dots", "punkte", "benachrichtigungen", "notifications"),
            entryId = "phone_notif_dots",
            toggleState = { prefsStore.state.value.showNotificationDots },
            onToggle = { prefsStore.update { it.copy(showNotificationDots = !it.showNotificationDots) } },
        ),
        SearchableLauncherSetting(
            "live_clock", "Live-Uhr-Symbol", "Launcher › Icons",
            listOf("clock", "uhr", "live", "icon", "zeit"),
            entryId = "phone_live_clock",
            toggleState = { prefsStore.state.value.liveClockIconEnabled },
            onToggle = { prefsStore.update { it.copy(liveClockIconEnabled = !it.liveClockIconEnabled) } },
        ),
        SearchableLauncherSetting(
            "wallpaper_style", "Hintergrund & Stil", "Design › Wallpaper & Farben",
            listOf("wallpaper", "hintergrund", "bild", "stil", "style", "farben", "theme"),
            overlayOverride = EcosystemOverlay.WallpaperAndStyle,
        ),
        SearchableLauncherSetting(
            "dynamic_color", "Dynamische Farben (Material You)", "Design › Farben",
            listOf("dynamic", "color", "monet", "material", "farben", "accent", "akzent"),
            sectionId = SettingsSchema.SECTION_LAUNCHER,
            toggleState = { configStore.state.value.dynamicColorEnabled },
            onToggle = { configStore.update { it.copy(dynamicColorEnabled = !it.dynamicColorEnabled) } },
        ),
        // Drawer & Search
        SearchableLauncherSetting(
            "drawer_auto_kb", "Tastatur automatisch öffnen", "Launcher › App-Drawer & Suche",
            listOf("keyboard", "tastatur", "ime", "suche", "search", "drawer", "auto"),
            entryId = "phone_drawer_auto_kb",
            toggleState = { prefsStore.state.value.drawerAutoKeyboard },
            onToggle = { prefsStore.update { it.copy(drawerAutoKeyboard = !it.drawerAutoKeyboard) } },
        ),
        SearchableLauncherSetting(
            "drawer_labels", "App-Namen im Drawer", "Launcher › App-Drawer & Suche",
            listOf("drawer", "labels", "namen", "apps"),
            entryId = "phone_drawer_labels",
            toggleState = { prefsStore.state.value.showDrawerLabels },
            onToggle = { prefsStore.update { it.copy(showDrawerLabels = !it.showDrawerLabels) } },
        ),
        SearchableLauncherSetting(
            "drawer_ai_cat", "KI-Kategorien im Drawer", "Launcher › App-Drawer & Suche",
            listOf("kategorie", "category", "ai", "ki", "sortieren", "drawer"),
            entryId = "phone_drawer_ai_cat",
            toggleState = { prefsStore.state.value.drawerAiCategorization },
            onToggle = { prefsStore.update { it.copy(drawerAiCategorization = !it.drawerAiCategorization) } },
        ),
        SearchableLauncherSetting(
            "live_search_google", "Live-Suche: Google", "Suche › Live-Provider",
            listOf("google", "suggest", "autocomplete", "suche", "search", "live"),
            toggleState = { prefsStore.state.value.liveSearchGoogle },
            onToggle = { prefsStore.update { it.copy(liveSearchGoogle = !it.liveSearchGoogle) } },
        ),
        SearchableLauncherSetting(
            "live_search_media", "Live-Suche: Jellyfin, Seerr & Musik", "Suche › Live-Provider",
            listOf("jellyfin", "seerr", "musik", "music", "media", "spotify", "suche"),
            toggleState = { prefsStore.state.value.liveSearchMedia },
            onToggle = { prefsStore.update { it.copy(liveSearchMedia = !it.liveSearchMedia) } },
        ),
        SearchableLauncherSetting(
            "live_search_store", "Live-Suche: Play Store & Aurora", "Suche › Live-Provider",
            listOf("store", "play", "aurora", "fdroid", "suche", "apps"),
            toggleState = { prefsStore.state.value.liveSearchStore },
            onToggle = { prefsStore.update { it.copy(liveSearchStore = !it.liveSearchStore) } },
        ),
        SearchableLauncherSetting(
            "live_search_finance", "Live-Suche: Finance Hub", "Suche › Live-Provider",
            listOf("finance", "finanzen", "rechnung", "rechnungen", "konto", "suche"),
            toggleState = { prefsStore.state.value.liveSearchFinance },
            onToggle = { prefsStore.update { it.copy(liveSearchFinance = !it.liveSearchFinance) } },
        ),
        SearchableLauncherSetting(
            "live_search_paperless", "Live-Suche: Paperless-ngx", "Suche › Live-Provider",
            listOf("paperless", "dokumente", "pdf", "docs", "suche"),
            toggleState = { prefsStore.state.value.liveSearchPaperless },
            onToggle = { prefsStore.update { it.copy(liveSearchPaperless = !it.liveSearchPaperless) } },
        ),
        SearchableLauncherSetting(
            "live_search_ai", "Inline-KI-Antwort (/ai & ?)", "Suche › Live-Provider",
            listOf("ai", "ki", "gemini", "hermes", "antwort", "frage", "suche"),
            toggleState = { prefsStore.state.value.liveSearchInlineAi },
            onToggle = { prefsStore.update { it.copy(liveSearchInlineAi = !it.liveSearchInlineAi) } },
        ),
        SearchableLauncherSetting(
            "hidden_auth", "Versteckte Apps schützen", "Launcher › Datenschutz",
            listOf("hidden", "versteckt", "vault", "biometrie", "fingerabdruck", "lock", "sperre"),
            toggleState = { prefsStore.state.value.hiddenAppsAuthRequired },
            onToggle = { prefsStore.update { it.copy(hiddenAppsAuthRequired = !it.hiddenAppsAuthRequired) } },
        ),
        // Ecosystem, Sound, Servers, Updates
        SearchableLauncherSetting(
            "soundscapes", "Launcher-Soundscapes", "Audio & Feedback",
            listOf("sound", "ton", "audio", "musik", "feedback", "klick"),
            toggleState = { configStore.state.value.launcherSoundscapesEnabled },
            onToggle = { configStore.update { it.copy(launcherSoundscapesEnabled = !it.launcherSoundscapesEnabled) } },
        ),
        SearchableLauncherSetting(
            "private_dns", "Private DNS (ShieldDNS)", "Netzwerk & Sicherheit",
            listOf("dns", "adblock", "shield", "network", "sicherheit", "vpn"),
            overlayOverride = EcosystemOverlay.PrivateDns,
        ),
        SearchableLauncherSetting(
            "notif_blocker", "Benachrichtigungs-Blocker", "Benachrichtigungen",
            listOf("notification", "blocker", "mute", "ruhe", "stumm", "benachrichtigung"),
            overlayOverride = EcosystemOverlay.NotificationBlocker,
        ),
        SearchableLauncherSetting(
            "pwa_manager", "Web Apps (PWA) verwalten", "Apps & Integrationen",
            listOf("pwa", "web", "webapp", "browser", "link"),
            overlayOverride = EcosystemOverlay.PwaManager,
        ),
        SearchableLauncherSetting(
            "ha_servers", "Home Assistant & Server", "Integrationen & Sync",
            listOf("home assistant", "ha", "server", "url", "token", "jellyfin", "seerr", "paperless", "login"),
            overlayOverride = EcosystemOverlay.QrSsoLogin,
        ),
        SearchableLauncherSetting(
            "updates", "Launcher-Updates", "System & Updates",
            listOf("update", "updates", "version", "aktualisieren", "download"),
            overlayOverride = EcosystemOverlay.Updates,
        ),
        SearchableLauncherSetting(
            "all_settings", "Alle Launcher-Einstellungen", "Einstellungen öffnen",
            listOf("settings", "einstellungen", "config", "konfiguration", "optionen", "setup", "menu"),
            sectionId = SettingsSchema.SECTION_LAUNCHER,
        ),
        SearchableLauncherSetting(
            "android_settings", "Android-Systemeinstellungen", "System › Android",
            listOf("android", "system", "os", "einstellungen", "settings"),
            sectionId = SettingsSchema.SECTION_ANDROID_OS,
        ),
    )
}
