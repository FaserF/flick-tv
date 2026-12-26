// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.apps.PreviewChannel
import app.flick.tv.apps.TvAndPhoneDiskArtworkCache
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import app.flick.tv.home.HomePolicy
import app.flick.tv.home.HomeState
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.homeassistant.HaControlSpec
import app.flick.tv.profiles.Profile
import app.flick.tv.profiles.withChildApp
import app.flick.tv.profiles.withoutProfile
import app.flick.tv.settings.LauncherSettings
import app.flick.tv.settings.SettingsCodec
import app.flick.tv.themes.ThemeCatalog
import app.flick.tv.themes.ThemeDefinition
import app.flick.tv.themes.ThemeDocuments
import app.flick.tv.wallpaper.WallpaperSettings
import app.flick.tv.weather.WeatherLocation
import app.flick.tv.weather.WeatherRepository
import app.flick.tv.weather.refreshWeather
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class LauncherViewModel(application: Application) : AndroidViewModel(application) {
    private val runtime = (application as FlickApplication).runtime
    private val ecosystem = (application as FlickApplication).ecosystem
    private val store = runtime.store
    private val profiles = runtime.profiles
    private val catalogue = runtime.catalogue
    private val weather = WeatherRepository()
    private val homeAssistant = runtime.homeAssistant
    private val wallpapers = runtime.wallpapers
    private val backups = runtime.backups
    private val mutable = MutableStateFlow(HomeState(settings = store.state.value, profileSession = runtime.profileSession.state.value))
    val state = mutable.asStateFlow()
    private val delegates = LauncherViewModelDelegates(viewModelScope, runtime, mutable, wallpapers, ThemeDocuments(application))

    private var allApps = emptyList<AppEntry>()
    private var allContinue = emptyList<ContinueItem>()
    private var allChannels = emptyList<PreviewChannel>()
    private var placeSearch: Job? = null
    private var placeSearchGeneration = 0L
    private var weatherLoop: Job? = null
    private var displayedWeatherLocation: WeatherLocation? = null
    private val catalogueActive = MutableStateFlow(false)
    private var loadedCatalogueRevision = -1L
    private var continueRead: Job? = null
    private var active = true

    init {
        viewModelScope.launch {
            val cachedMeta = catalogue.readCachedMetadata()
            if (cachedMeta.isNotEmpty() && allApps.isEmpty()) {
                allApps = VirtualAppCatalogueBuilder.sortCatalogueAlpha(cachedMeta + ecosystem.virtualEntries(cachedMeta))
                updateCatalogue()
                mutable.update { if (it.loading) it.copy(loading = false) else it }
            }
            combine(catalogue.revision, catalogueActive) { rev, visible -> rev to visible }.collectLatest { (rev, visible) ->
                if (!visible) return@collectLatest
                if (allApps.isNotEmpty() && rev == loadedCatalogueRevision) {
                    mutable.update { if (it.loading) it.copy(loading = false) else it }
                    return@collectLatest
                }
                if (allApps.isNotEmpty()) {
                    kotlinx.coroutines.withContext(app.flick.tv.platform.TvBackgroundDispatcher.dispatcher) {
                        kotlinx.coroutines.delay(3_000L)
                        app.flick.tv.platform.TvIdlePowerController.awaitActive()
                        app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(getApplication(), 3_000L)
                    }
                }
                try {
                    val rawApps = catalogue.apps()
                    allApps = VirtualAppCatalogueBuilder.sortCatalogueAlpha(rawApps + ecosystem.virtualEntries(rawApps))
                    loadedCatalogueRevision = rev
                    updateCatalogue()
                    mutable.update { it.copy(loading = false) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    mutable.update { it.copy(loading = false) }
                    message("Apps could not be loaded. Open Home to try again.")
                }
            }
        }
        viewModelScope.launch { backups.state.collect { v -> mutable.update { it.copy(backup = v) } } }
        viewModelScope.launch {
            runtime.profileSession.state.collect { session ->
                mutable.update { it.copy(profileSession = session, profileError = null, profileErrorTarget = null) }
                updateCatalogue(); refreshContinue()
                if (!runtime.canManage()) backups.discard()
            }
        }
        viewModelScope.launch {
            store.state.collect { settings ->
                runtime.reconcileProfileSession()
                val prev = mutable.value.settings
                mutable.update { if (it.settings == settings && it.profileSession == runtime.profileSession.state.value) it else it.copy(settings = settings, profileSession = runtime.profileSession.state.value) }
                val catalogueRelevant = prev.activeProfileId != settings.activeProfileId ||
                    prev.profiles != settings.profiles ||
                    prev.showContinue != settings.showContinue ||
                    prev.removedContinue != settings.removedContinue ||
                    prev.favorites != settings.favorites ||
                    prev.hiddenPackages != settings.hiddenPackages ||
                    prev.compactTiles != settings.compactTiles ||
                    HomePolicy.canManage(prev) != HomePolicy.canManage(settings)
                if (catalogueRelevant) updateCatalogue()
                if (prev.activeProfileId != settings.activeProfileId || prev.showContinue != settings.showContinue ||
                    HomePolicy.canManage(prev) != HomePolicy.canManage(settings)
                ) refreshContinue()
            }
        }
        viewModelScope.launch { store.requiresRecovery.collect { req -> mutable.update { it.copy(recoveryRequired = req) } } }
        viewModelScope.launch { runtime.updates.state.collect { u -> mutable.update { it.copy(update = u) } } }
        viewModelScope.launch { homeAssistant.configuration.collect { v -> mutable.update { it.copy(haConfiguration = v) } } }
        viewModelScope.launch { homeAssistant.connectionState.collect { v -> mutable.update { it.copy(haConnectionState = v) } } }
        viewModelScope.launch { homeAssistant.controls.collect { v -> mutable.update { it.copy(homeControls = v) } } }
        viewModelScope.launch { runtime.bridge.state.collect { v -> mutable.update { it.copy(bridge = v) } } }
        viewModelScope.launch { runtime.bridge.homeText.collect { v -> mutable.update { it.copy(homeText = v) } } }
        viewModelScope.launch { runtime.notifications.state.collect { v -> mutable.update { it.copy(notifications = v) } } }
        viewModelScope.launch { wallpapers.settings.collect { v -> mutable.update { it.copy(wallpaperSettings = v) } } }
        viewModelScope.launch { wallpapers.current.collect { v -> mutable.update { it.copy(wallpaperUri = v?.uri) } } }
    }

    fun setActive(active: Boolean) {
        this.active = active
        catalogueActive.value = active
        wallpapers.setActive(active)
        weatherLoop?.cancel()
        if (active) {
            refreshContinue()
            weatherLoop = viewModelScope.launch {
                store.state.map { it.weatherLocation.takeIf { _ -> it.showWeather } }.distinctUntilChanged().collectLatest { loc ->
                    if (displayedWeatherLocation != loc) { displayedWeatherLocation = loc; mutable.update { it.copy(weather = null) } }
                    if (loc != null) refreshWeather({ weather.conditions(loc) }) { r -> mutable.update { it.copy(weather = r) } }
                }
            }
        } else continueRead?.cancel()
    }

    private fun refreshContinue() {
        continueRead?.cancel()
        val settings = store.state.value
        if (!active || !state.value.continueAccess || !settings.showContinue || !delegates.adult()) {
            allContinue = emptyList(); updateCatalogue(); return
        }
        val profileId = settings.activeProfileId
        continueRead = delegates.task {
            val items = catalogue.continueItems()
            val channels = catalogue.previewChannels()
            if (store.state.value.activeProfileId == profileId && delegates.adult()) {
                if (allContinue != items || allChannels != channels) {
                    allContinue = items; allChannels = channels; updateCatalogue()
                }
            }
        }
    }

    private fun updateCatalogue() {
        val settings = store.state.value
        val pinned = HomePolicy.homeAppPackages(settings, allApps).toSet()
        TvAndPhoneDiskArtworkCache.setPinnedPackages(pinned)
        val nextApps = if (runtime.profileSession.profile(settings) == null) emptyList() else HomePolicy.visibleApps(settings, allApps)
        val nextContinue = if (!delegates.adult() || !settings.showContinue) emptyList()
        else allContinue.filter { row -> HomePolicy.continueKey(row) !in settings.removedContinue }
        val nextChannels = if (!delegates.adult() || !settings.showContinue) emptyList() else allChannels
        mutable.update { cur ->
            if (cur.apps == nextApps && cur.continueItems == nextContinue && cur.previewChannels == nextChannels) cur
            else cur.copy(apps = nextApps, continueItems = nextContinue, previewChannels = nextChannels)
        }
    }

    fun launchApp(app: AppEntry) {
        if (state.value.loading || !runtime.canLaunch(app.packageName) || ecosystem.interceptLaunch(app.packageName)) return
        runCatching { catalogue.launch(app.packageName) }.onFailure { message("This app could not be opened") }
    }

    fun openContinue(item: ContinueItem) {
        if (runtime.switchingProfile || !delegates.adult() || state.value.continueItems.none { it.id == item.id }) return
        runCatching { catalogue.open(item) }.onFailure { message("This item is unavailable. Open its app instead.") }
    }

    fun updateSettings(before: LauncherSettings, settings: LauncherSettings) {
        delegates.editSettings { current -> SettingsCodec.mergePresentation(current, before, settings) }
    }

    fun reorderApps(profileId: String, order: List<String>) {
        val generation = runtime.profileSession.state.value.generation
        if (runtime.switchingProfile || !runtime.profileSession.canEditAppOrder(store.state.value, profileId, generation)) return
        delegates.task {
            runtime.profileLock.withLock {
                store.update { current ->
                    check(!runtime.switchingProfile && runtime.profileSession.canEditAppOrder(current, profileId, generation)) { "Choose this profile again" }
                    HomePolicy.reorderApps(current, profileId, order, allApps)
                }
            }
        }
    }

    fun removeContinue(item: ContinueItem) {
        delegates.editSettings { c -> c.copy(removedContinue = (c.removedContinue + HomePolicy.continueKey(item)).toList().takeLast(250).toSet()) }
    }

    fun chooseProfile(profile: Profile, pin: String, onComplete: (Result<Unit>) -> Unit) {
        viewModelScope.launch(Dispatchers.Main.immediate) {
            if (runtime.switchingProfile) { onComplete(Result.failure(IllegalStateException("A profile change is already in progress"))); return@launch }
            runtime.switchingProfile = true; runtime.updates.cancel()
            val job = currentCoroutineContext().job; runtime.profileSelection = job
            val generation = runtime.profileSession.state.value.generation
            var cancellation: CancellationException? = null
            val result = try {
                val pending = runtime.privilegedJobs.toList(); pending.forEach { it.cancel() }; pending.joinAll()
                runtime.profileLock.withLock {
                    val settings = store.state.value
                    val target = settings.profiles.firstOrNull { it.id == profile.id } ?: error("This profile no longer exists")
                    if (runtime.profileSession.profile(settings)?.id == target.id) return@withLock
                    check(withContext(Dispatchers.Default) { profiles.verify(target, pin) }) { "PIN not accepted" }
                    currentCoroutineContext().ensureActive()
                    check(generation == runtime.profileSession.state.value.generation) { "Choose a profile again" }
                    store.save(settings.copy(activeProfileId = target.id))
                    check(runtime.profileSession.authorize(store.state.value, target, generation)) { "Choose a profile again" }
                }
                mutable.update { it.copy(profileError = null, profileErrorTarget = null) }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                cancellation = cancelled; Result.failure(IllegalStateException("Profile change was cancelled. Try again."))
            } catch (error: Exception) {
                if (generation == runtime.profileSession.state.value.generation) mutable.update {
                    it.copy(profileError = error.message?.take(160) ?: "This profile could not be opened", profileErrorTarget = profile.id)
                }
                Result.failure(error)
            } finally {
                if (runtime.profileSelection === job) runtime.profileSelection = null
                runtime.switchingProfile = false; runtime.reconcileProfileSession()
            }
            onComplete(result); cancellation?.let { throw it }
        }
    }

    fun cancelProfileSelection() { runtime.profileSession.cancelSelection(); runtime.profileSelection?.cancel() }

    fun searchPlaces(query: String) {
        if (!delegates.adult()) return
        val generation = ++placeSearchGeneration; placeSearch?.cancel(); placeSearch = null
        val q = query.trim()
        if (q.length < 2) { mutable.update { it.copy(searchingPlaces = false, places = emptyList()) }; return }
        placeSearch = delegates.task {
            mutable.update { it.copy(searchingPlaces = true, places = emptyList()) }
            try {
                val results = weather.search(q)
                if (generation == placeSearchGeneration) mutable.update { it.copy(places = results) }
            } finally {
                if (generation == placeSearchGeneration) mutable.update { it.copy(searchingPlaces = false) }
            }
        }
    }

    fun rotateWallpaper() { if (runtime.profileSession.profile(store.state.value) != null) wallpapers.next() }
    fun saveWallpaperSettings(before: WallpaperSettings, settings: WallpaperSettings, onComplete: (Result<Unit>) -> Unit) =
        delegates.saveWallpaperSettings(before, settings, onComplete)
    fun selectWallpaperFolder(uri: String) { delegates.privilegedTask { wallpapers.selectFolder(uri) } }
    fun addWallpaperPhotos(uris: List<String>) { delegates.privilegedTask { wallpapers.addSelectedPhotos(uris) } }
    fun configureHomeAssistant(url: String, token: String) = delegates.haTask { mutable.update { it.copy(haDiscoveryLoaded = false, haEntities = emptyList()) }; homeAssistant.configure(url, token) }
    suspend fun discoverDisplayPlayers() = runtime.withAdultSession { homeAssistant.discoverDisplayPlayers() }
    suspend fun saveDisplayPowerEntity(value: HaControlSpec?) = runtime.withAdultSession { homeAssistant.saveDisplayPowerEntity(value) }
    fun retryHomeAssistant() = delegates.haTask { homeAssistant.retry() }
    fun pairHomeAssistant() { delegates.privilegedTask { runtime.bridge.beginPairing(); runtime.notifications.enableBackground(true) } }
    fun forgetIntegration() { delegates.privilegedTask { runtime.bridge.forgetPairing(); runtime.notifications.enableBackground(false); runtime.notifications.dismissAll() } }
    fun setIntegrationEnabled(enabled: Boolean) { delegates.privilegedTask { runtime.bridge.setEnabled(enabled); runtime.notifications.enableBackground(enabled) } }
    fun setHomeTextEnabled(enabled: Boolean) { delegates.privilegedTask { runtime.bridge.setHomeTextEnabled(enabled) } }
    fun setNotificationsEnabled(enabled: Boolean) { delegates.privilegedTask { runtime.bridge.setNotificationsEnabled(enabled) } }
    fun setLauncherManagement(enabled: Boolean) { delegates.privilegedTask { runtime.bridge.setAllowManagement(enabled) } }
    fun clearProfileError() { mutable.update { it.copy(profileError = null, profileErrorTarget = null) } }
    fun discoverHomeEntities() = delegates.haTask { mutable.update { it.copy(haDiscoveryLoaded = false, haEntities = emptyList()) }; val e = homeAssistant.discover(); mutable.update { it.copy(haEntities = e, haDiscoveryLoaded = true) } }
    fun setHomeControl(control: HaControlSpec, enabled: Boolean, onComplete: (Result<Unit>) -> Unit) = delegates.setHomeControl(control, enabled, onComplete)
    fun setHomePower(control: HaControl, on: Boolean) { delegates.privilegedTask { homeAssistant.setPower(control.id, on) } }
    fun runHomeScene(control: HaControl) { delegates.privilegedTask { homeAssistant.runScene(control.id) } }
    fun canManage() = delegates.adult()
    fun checkUpdates() { if (delegates.adult()) runtime.updates.check() }
    fun downloadUpdate() { if (delegates.adult()) runtime.updates.download() }
    fun cancelUpdate() { runtime.updates.cancel() }
    fun requestHome() { mutable.update { it.copy(homeRequestVersion = it.homeRequestVersion + 1) } }
    fun setContinueAccess(granted: Boolean) { val changed = state.value.continueAccess != granted; mutable.update { it.copy(continueAccess = granted) }; if (changed) refreshContinue() }
    fun canUninstall(app: AppEntry) = delegates.adult() && catalogue.canUninstall(app)
    fun dismissMessage() { mutable.update { it.copy(message = null) } }
    fun message(value: String) = delegates.message(value)
    fun saveProfilePhoto(profile: Profile, uri: String?) { delegates.editSettings { s -> s.copy(profiles = s.profiles.map { if (it.id == profile.id) it.copy(avatar = uri) else it }) } }
    fun saveProfileWallpaper(profile: Profile, uri: String?) { delegates.editSettings { s -> s.copy(profiles = s.profiles.map { if (it.id == profile.id) it.copy(wallpaperUri = uri) else it }) } }

    fun setProfileApp(profile: Profile, app: String, allowed: Boolean, onComplete: (Result<Unit>) -> Unit) {
        val job = delegates.privilegedTask {
            val result = try {
                runtime.profileLock.withLock { store.update { c -> check(delegates.adult() && !runtime.switchingProfile) { "Choose an adult profile first" }; c.withChildApp(profile.id, app, allowed) } }
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                message("App access change was interrupted. Check the saved switches.")
                onComplete(Result.failure(IllegalStateException("The app change was cancelled. Check its saved state."))); throw cancelled
            } catch (error: Exception) { Result.failure(error) }
            result.onFailure { message("App access could not be saved. Check the saved switches.") }
            onComplete(result)
        }
        if (job == null) onComplete(Result.failure(IllegalStateException("Choose an adult profile first")))
    }

    fun saveProfile(profile: Profile, pin: String, onComplete: (Result<Unit>) -> Unit) =
        delegates.profileEdit(onComplete) { s -> delegates.buildSavedProfileSettings(s, profile, pin) }
    fun deleteProfile(profile: Profile, onComplete: (Result<Unit>) -> Unit) =
        delegates.profileEdit(onComplete) { it.withoutProfile(profile.id) }
    fun selectTheme(id: String) { delegates.editSettings { it.copy(appearance = ThemeCatalog.select(it.appearance, id)) } }
    fun removeTheme(id: String) { delegates.editSettings { it.copy(appearance = ThemeCatalog.remove(it.appearance, id)) } }
    fun importTheme(uri: Uri) = delegates.importTheme(uri)
    fun exportTheme(theme: ThemeDefinition, uri: Uri) = delegates.exportTheme(theme, uri)
    fun prepareBackup() { delegates.task { backups.prepareExport() } }
    fun saveBackup(uri: Uri?) { delegates.task { backups.write(uri) } }
    fun readBackup(uri: Uri) { delegates.task { backups.read(uri) } }
    fun discardBackup() { delegates.task { backups.discard() } }
    fun restoreBackup(pin: String?, complete: (Result<Unit>) -> Unit) {
        delegates.task {
            try { backups.restore(pin); complete(Result.success(Unit)) }
            catch (cancelled: CancellationException) { complete(Result.failure(IllegalStateException("Restore was interrupted. Check the current profiles."))); throw cancelled }
            catch (failure: Exception) { complete(Result.failure(failure)) }
        }
    }

    override fun onCleared() { weather.close(); super.onCleared() }
}
