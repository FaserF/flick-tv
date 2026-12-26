// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.apps.AppEntry
import app.flick.tv.phone.IndexedSearchHit
import app.flick.tv.phone.PhoneContactMatch
import app.flick.tv.phone.PhoneLauncherPrefsStore
import app.flick.tv.phone.PhoneSearchIndex
import app.flick.tv.phone.PhoneShortcutMatch
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveSnapshot
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.plugin.PluginSearchHit
import de.faserf.search.SearchScope
import de.faserf.search.UniversalSearchEngine
import de.faserf.search.UniversalSearchPersonalizer
import de.faserf.search.UniversalSearchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

internal data class UniversalSearchSession(
    val engine: UniversalSearchEngine,
    val personalizer: UniversalSearchPersonalizer,
    val state: UniversalSearchState,
    val recentQueries: List<String>,
    val german: Boolean,
    val onRecentsUpdated: (List<String>) -> Unit,
)

@Composable
internal fun rememberUniversalSearchSession(
    context: Context,
    scope: CoroutineScope,
    ecosystem: FaserfEcosystemHost?,
    prefsStore: PhoneLauncherPrefsStore,
    ecoCfg: FaserfRuntimeConfig,
    searchQuery: String,
    activeChipScope: SearchScope,
    excludedPkgs: Set<String>,
    searchPool: List<AppEntry>,
    searchIndex: PhoneSearchIndex,
    contactMatches: List<PhoneContactMatch>,
    shortcutMatches: List<PhoneShortcutMatch>,
    pluginHits: List<PluginSearchHit>,
    appSearchHits: List<IndexedSearchHit>,
    onLaunchApp: (AppEntry) -> Unit,
    onOpenCinemaItem: (String) -> Unit,
    onOpenMusicHub: () -> Unit,
    onOpenPluginHit: ((PluginSearchHit) -> Unit)?,
    onCloseDrawer: () -> Unit,
): UniversalSearchSession {
    val personalizer = remember(context) { PhoneUniversalSearchPersonalizerStore.load(context) }
    val currentLocale = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: Locale.ENGLISH
    val german = remember(currentLocale) { currentLocale.language.startsWith("de") }
    var state by remember { mutableStateOf(UniversalSearchState()) }
    var recentQueries by remember { mutableStateOf(personalizer.recentQueries()) }
    val haEmptySnap = remember { MutableStateFlow(HaLiveSnapshot()) }
    val haLiveSnap by (ecosystem?.haLiveRepo?.state ?: haEmptySnap).collectAsState()
    val liveEcoCfg by rememberUpdatedState(ecoCfg)
    val liveExcluded by rememberUpdatedState(excludedPkgs)
    val liveSearchPool by rememberUpdatedState(searchPool)
    val liveSearchIndex by rememberUpdatedState(searchIndex)
    val liveContacts by rememberUpdatedState(contactMatches)
    val liveShortcuts by rememberUpdatedState(shortcutMatches)
    val livePlugins by rememberUpdatedState(pluginHits)
    val liveAppHits by rememberUpdatedState(appSearchHits.mapTo(HashSet()) { it.packageName })
    val liveHaEntities by rememberUpdatedState(haLiveSnap.entities)

    val engine = remember(context, ecosystem, prefsStore, personalizer) {
        buildPhoneUniversalSearchEngine(
            context = context, scope = scope, ecosystem = ecosystem, prefsStore = prefsStore,
            ecoCfgProvider = { liveEcoCfg }, personalizer = personalizer,
            appsProvider = { liveSearchPool }, excludedProvider = { liveExcluded },
            indexProvider = { liveSearchIndex }, appSearchHitsProvider = { liveAppHits },
            contactsProvider = { liveContacts }, shortcutsProvider = { liveShortcuts },
            pluginHitsProvider = { livePlugins }, haEntitiesProvider = { liveHaEntities },
            onLaunchApp = onLaunchApp, onOpenCinemaItem = onOpenCinemaItem,
            onOpenMusicHub = onOpenMusicHub, onOpenPluginHit = onOpenPluginHit,
            onCloseDrawer = onCloseDrawer,
        )
    }
    val active = searchQuery.isNotBlank() || activeChipScope != SearchScope.ALL
    // Exclude haLiveSnap.lastUpdatedMs so live HA WebSocket ticks never cancel/restart an active search.
    LaunchedEffect(searchQuery, activeChipScope, contactMatches, shortcutMatches, pluginHits, appSearchHits) {
        if (!active) {
            state = UniversalSearchState()
            return@LaunchedEffect
        }
        engine.searchStream(searchQuery, activeChipScope).collect { next -> state = next }
    }
    return UniversalSearchSession(engine, personalizer, state, recentQueries, german) { recentQueries = it }
}

internal object PhoneUniversalSearchPersonalizerStore {
    private const val PREFS = "universal_search_personalizer_v1"
    private const val KEY_JSON = "state_json"

    fun load(context: Context): UniversalSearchPersonalizer {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val p = UniversalSearchPersonalizer(
            onPersist = { json -> prefs.edit().putString(KEY_JSON, json).apply() },
        )
        prefs.getString(KEY_JSON, null)?.let { p.importJson(it) }
        return p
    }
}

internal fun buildPhoneUniversalSearchEngine(
    context: Context,
    scope: CoroutineScope,
    ecosystem: FaserfEcosystemHost?,
    prefsStore: PhoneLauncherPrefsStore,
    ecoCfgProvider: () -> FaserfRuntimeConfig,
    personalizer: UniversalSearchPersonalizer,
    appsProvider: () -> List<AppEntry>,
    excludedProvider: () -> Set<String>,
    indexProvider: () -> PhoneSearchIndex,
    appSearchHitsProvider: () -> Set<String>,
    contactsProvider: () -> List<PhoneContactMatch>,
    shortcutsProvider: () -> List<PhoneShortcutMatch>,
    pluginHitsProvider: () -> List<PluginSearchHit>,
    haEntitiesProvider: () -> List<HaLiveEntity>,
    onLaunchApp: (AppEntry) -> Unit,
    onOpenCinemaItem: (String) -> Unit,
    onOpenMusicHub: () -> Unit,
    onOpenPluginHit: ((PluginSearchHit) -> Unit)?,
    onCloseDrawer: () -> Unit,
): UniversalSearchEngine {
    return app.flick.tv.search.LauncherUniversalSearchFactory.build(
        context = context,
        scope = scope,
        ecosystem = ecosystem,
        prefsStore = prefsStore,
        ecoCfgProvider = ecoCfgProvider,
        personalizer = personalizer,
        appsProvider = appsProvider,
        excludedProvider = excludedProvider,
        indexProvider = indexProvider,
        appSearchHitsProvider = appSearchHitsProvider,
        contactsProvider = contactsProvider,
        shortcutsProvider = shortcutsProvider,
        pluginHitsProvider = pluginHitsProvider,
        haEntitiesProvider = haEntitiesProvider,
        onLaunchApp = onLaunchApp,
        onOpenCinemaItem = onOpenCinemaItem,
        onOpenMusicHub = onOpenMusicHub,
        onOpenPluginHit = onOpenPluginHit,
        onClose = onCloseDrawer,
    )
}
