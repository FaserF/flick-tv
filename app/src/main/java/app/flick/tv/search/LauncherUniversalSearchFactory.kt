// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.apps.AppEntry
import app.flick.tv.phone.PhoneContactMatch
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneSearchIndex
import app.flick.tv.phone.PhoneShortcutMatch
import app.flick.tv.phone.search.PhoneAppsSearchProvider
import app.flick.tv.phone.search.PhoneFinanceSearchProvider
import app.flick.tv.phone.search.PhoneGoogleSearchProvider
import app.flick.tv.phone.search.PhoneInlineAiSearchProvider
import app.flick.tv.phone.search.PhoneLauncherSettingsSearchProvider
import app.flick.tv.phone.search.PhoneMediaSearchProvider
import app.flick.tv.phone.search.PhoneMusicSearchProvider
import app.flick.tv.phone.search.PhonePaperlessSearchProvider
import app.flick.tv.phone.search.PhonePeopleAndShortcutsProvider
import app.flick.tv.phone.search.PhoneSmartHomeSearchProvider
import app.flick.tv.phone.search.PhoneStoreSearchProvider
import app.flick.tv.phone.search.PhoneSystemAndCalcSearchProvider
import app.flick.tv.phone.search.PhoneVirtualAndroidSearchProvider
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.plugin.PluginSearchHit
import de.faserf.search.UniversalSearchEngine
import de.faserf.search.UniversalSearchPersonalizer
import kotlinx.coroutines.CoroutineScope
import java.util.Locale

/**
 * Shared modular Universal Search engine factory for both Android Phone and Android TV.
 * Single Source of Truth powering instant Apps, Smart Home, Launcher Settings,
 * System/Calculator, Finance, Paperless Docs, Music, Media (Jellyfin/Seerr/Video),
 * Play Store + Fleet catalog, Google shortcuts, and explicit Inline AI.
 */
object LauncherUniversalSearchFactory {
    fun build(
        context: Context,
        scope: CoroutineScope,
        ecosystem: FaserfEcosystemHost?,
        prefsStore: PhoneLauncherPrefsStore,
        ecoCfgProvider: () -> FaserfRuntimeConfig,
        personalizer: UniversalSearchPersonalizer,
        appsProvider: () -> List<AppEntry>,
        excludedProvider: () -> Set<String> = { emptySet() },
        indexProvider: () -> PhoneSearchIndex = { PhoneSearchIndex(emptyList()) },
        appSearchHitsProvider: () -> Set<String> = { emptySet() },
        contactsProvider: () -> List<PhoneContactMatch> = { emptyList() },
        shortcutsProvider: () -> List<PhoneShortcutMatch> = { emptyList() },
        pluginHitsProvider: () -> List<PluginSearchHit> = { emptyList() },
        haEntitiesProvider: () -> List<HaLiveEntity>,
        onLaunchApp: (AppEntry) -> Unit,
        onOpenCinemaItem: (String) -> Unit,
        onOpenMusicHub: () -> Unit,
        onOpenPluginHit: ((PluginSearchHit) -> Unit)? = null,
        onClose: () -> Unit,
    ): UniversalSearchEngine {
        val german = (context.resources.configuration.locales.get(0) ?: Locale.ENGLISH).language.startsWith("de")
        val haRepo = ecosystem?.haLiveRepo ?: HaLiveStateRepository()
        val providers = listOfNotNull(
            PhoneAppsSearchProvider(
                appsProvider = appsProvider,
                excludedProvider = excludedProvider,
                indexProvider = indexProvider,
                appSearchHitsProvider = appSearchHitsProvider,
                onLaunchApp = onLaunchApp,
            ),
            PhoneSmartHomeSearchProvider(
                haLiveRepo = haRepo,
                coroutineScope = scope,
                entitiesSnapshot = haEntitiesProvider,
                excludedPatternsProvider = {
                    val t = ecosystem?.tuning?.current
                    if (t == null) emptySet()
                    else app.flick.tv.home.HaEntityFilter.parseCsv(t.haHiddenEntities) +
                        app.flick.tv.home.HaEntityFilter.parseCsv(t.haExcludedPatterns)
                },
                showHiddenProvider = { ecosystem?.tuning?.current?.haShowHidden == true },
            ),
            ecosystem?.let { eco ->
                PhoneLauncherSettingsSearchProvider(
                    context = context,
                    prefsStore = prefsStore,
                    configStore = eco.configStore,
                    ecosystem = eco,
                    onCloseDrawer = onClose,
                )
            },
            PhoneSystemAndCalcSearchProvider(
                context = context,
                onCloseDrawer = onClose,
                onCopyText = { value ->
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("SearchResult", value))
                    Toast.makeText(context, "Copied: $value", Toast.LENGTH_SHORT).show()
                },
            ),
            PhonePeopleAndShortcutsProvider(
                context = context,
                contactsProvider = contactsProvider,
                shortcutsProvider = shortcutsProvider,
                pluginHitsProvider = pluginHitsProvider,
                onCloseDrawer = onClose,
                onOpenPluginHit = onOpenPluginHit,
            ),
            PhoneFinanceSearchProvider(
                cfgProvider = ecoCfgProvider,
                enabledProvider = { prefsStore.state.value.liveSearchFinance },
                ecosystem = ecosystem,
                onCloseDrawer = onClose,
            ),
            PhoneVirtualAndroidSearchProvider(
                cfgProvider = ecoCfgProvider,
                ecosystem = ecosystem,
                onCloseDrawer = onClose,
            ),
            PhonePaperlessSearchProvider(
                context = context,
                cfgProvider = ecoCfgProvider,
                enabledProvider = { prefsStore.state.value.liveSearchPaperless },
                onCloseDrawer = onClose,
            ),
            PhoneMusicSearchProvider(
                context = context,
                ecosystem = ecosystem,
                enabledProvider = { prefsStore.state.value.liveSearchMedia },
                onCloseDrawer = onClose,
                onOpenMusicHub = onOpenMusicHub,
            ),
            PhoneMediaSearchProvider(
                ecosystem = ecosystem,
                enabledProvider = { prefsStore.state.value.liveSearchMedia },
                onCloseDrawer = onClose,
                onOpenCinemaItem = onOpenCinemaItem,
            ),
            PhoneStoreSearchProvider(
                context = context,
                enabledProvider = { prefsStore.state.value.liveSearchStore },
                onCloseDrawer = onClose,
            ),
            PhoneGoogleSearchProvider(
                context = context,
                enabledProvider = { prefsStore.state.value.liveSearchGoogle },
                onCloseDrawer = onClose,
            ),
            PhoneInlineAiSearchProvider(
                context = context,
                cfgProvider = ecoCfgProvider,
                enabledProvider = { prefsStore.state.value.liveSearchInlineAi },
            ),
        )
        return UniversalSearchEngine(
            providers = providers,
            personalizer = personalizer,
            germanLabels = german,
        )
    }

    fun loadPersonalizer(context: Context): UniversalSearchPersonalizer {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val p = UniversalSearchPersonalizer(
            onPersist = { json -> prefs.edit().putString(KEY_JSON, json).apply() },
        )
        prefs.getString(KEY_JSON, null)?.let { p.importJson(it) }
        return p
    }

    private const val PREFS = "universal_search_personalizer_v1"
    private const val KEY_JSON = "state_json"
}
