package app.flick.tv.updates

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import app.flick.tv.BuildConfig
import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.ApkSafetyChecker
import de.faserf.updater.AppUpdateCheck
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.ChangelogParser
import de.faserf.updater.DownloadSpeedEstimator
import de.faserf.updater.UpdateCacheStore
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateNotifications
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateRepository
import de.faserf.updater.VersionPrecedence
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

enum class UpdatePhase { Idle, Checking, Current, Available, Downloading, Verifying, Ready, Installing }

data class UpdateState(
    val currentVersion: String = BuildConfig.VERSION_NAME,
    val phase: UpdatePhase = UpdatePhase.Idle,
    val release: UpdateRelease? = null,
    val progress: Int = 0,
    val message: String? = null,
    val changelog: String? = null,
    val source: String? = null,
    val stale: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val waitingForNetwork: Boolean = false,
    val includePrerelease: Boolean = false,
    val isDevBuild: Boolean = UpdatePreferencesStore.isPrereleaseVersion(BuildConfig.VERSION_NAME),
    val changelogEntries: List<ChangelogEntry> = emptyList(),
    val abiWarningMessage: String? = null,
    val ignoredVersion: String? = null,
)

/** User-initiated updates. The caller supplies the same foreground/adult guard used by Settings. */
class UpdateController(context: Context, private val scope: CoroutineScope, private val canInstall: () -> Boolean) {
    private val app = context.applicationContext
    private val installedVersionName: String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName?.takeIf { it.isNotBlank() }
    }.getOrNull() ?: BuildConfig.VERSION_NAME
    private val prefs by lazy { UpdatePreferencesStore(app) }
    private val otaSettings by lazy { LauncherOtaSettings(app) }
    private val download by lazy { UpdateDownload() }
    private val installer by lazy { UpdateInstaller(app) }
    private val speedEstimator = DownloadSpeedEstimator()
    private val repository by lazy { UpdateRepository(UpdateCacheStore(app), appName = app.packageName, appVersion = installedVersionName) }
    private val folder = File(app.cacheDir, "updates")
    private val generation = AtomicLong()
    private val mutableState = MutableStateFlow(
        UpdateState(
            currentVersion = installedVersionName,
            includePrerelease = prefs.includePrerelease || UpdatePreferencesStore.isPrereleaseVersion(installedVersionName),
            isDevBuild = UpdatePreferencesStore.isPrereleaseVersion(installedVersionName),
            ignoredVersion = prefs.ignoredVersion,
            abiWarningMessage = if (ApkSafetyChecker.isArm64OnlyOn32BitProcess(app)) {
                "64-bit APK detected on a 32-bit process. Install the armeabi-v7a build for full compatibility."
            } else null,
        ),
    )
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()
    private var operation: Job? = null
    private var cleanup: Job? = null
    private var readyFile: File? = null
    private var activeSession: PendingUpdate? = null

    fun needsMeteredConfirmation(): Boolean {
        if (!prefs.wifiOnlyMeteredGuard) return false
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.isActiveNetworkMetered
    }

    fun setIncludePrerelease(enabled: Boolean) {
        if (UpdatePreferencesStore.isPrereleaseVersion(BuildConfig.VERSION_NAME)) return
        setChannel(if (enabled) UpdateChannel.DEV else UpdateChannel.STABLE)
    }

    fun setChannel(channel: UpdateChannel, explicitIntervalHours: Int? = null): Int {
        val nextInterval = otaSettings.setChannel(channel, explicitIntervalHours)
        EcosystemConfigStore.get(app).update { it.copy(updateChannel = channel.wire) }
        LauncherOtaScheduler.reschedule(app)
        mutableState.update { it.copy(includePrerelease = channel != UpdateChannel.STABLE) }
        check()
        return nextInterval
    }

    fun snoozeAvailableVersion(hours: Int = 24) {
        otaSettings.snoozeForHours(hours)
        LauncherUpdateNotifier.dismiss(app)
        UpdateNotifications.dismiss(app)
    }

    fun ignoreAvailableVersion() {
        val ver = state.value.release?.version ?: return
        prefs.ignoredVersion = ver
        LauncherUpdateNotifier.dismiss(app)
        UpdateNotifications.dismiss(app)
        mutableState.update { it.copy(ignoredVersion = ver) }
    }

    fun resetIgnoredVersion() {
        prefs.ignoredVersion = null
        mutableState.update { it.copy(ignoredVersion = null) }
    }

    fun silentInstallEngine(): String? = UpdateSilentInstallHelper.detectEngine(app)

    suspend fun loadInstalledReleaseNotes(ownerRepo: String): Pair<String?, List<ChangelogEntry>> =
        UpdateSilentInstallHelper.loadInstalledReleaseNotes(app, repository, prefs, ownerRepo)

    /** One-tap download -> verify -> install flow used by the Update Available modal. */
    fun downloadAndInstall(onPermissionRequired: (Intent) -> Unit, ignoreMetered: Boolean = false) {
        if (!canInstall() || busy()) return
        if (state.value.phase == UpdatePhase.Ready) {
            install(onPermissionRequired)
            return
        }
        if (state.value.release == null) return
        download(ignoreMetered = ignoreMetered)
        val job = operation ?: return
        scope.launch {
            job.join()
            if (state.value.phase == UpdatePhase.Ready && canInstall()) {
                install(onPermissionRequired)
            }
        }
    }

    fun check() {
        if (busy()) {
            mutableState.update { it.copy(message = "An update operation is already running…") }
            return
        }
        val epoch = generation.incrementAndGet()
        start(epoch) {
            deleteReadyFile()
            val includePre = prefs.includePrerelease || UpdatePreferencesStore.isPrereleaseVersion(installedVersionName)
            mutableState.update {
                it.copy(
                    currentVersion = installedVersionName,
                    phase = UpdatePhase.Checking,
                    message = "Checking for updates…",
                    includePrerelease = includePre,
                    ignoredVersion = prefs.ignoredVersion,
                )
            }
            val deviceAbi = BuildConfig.TARGET_ABI.takeIf { it != "universal" }
                ?: ApkSafetyChecker.preferredDeviceAbi()
            val ecoCfg = EcosystemConfigStore.get(app).current
            val ownerRepo = ecoCfg.launcherRepo.trim().ifBlank { "FaserF/smarthome-launcher" }
            val channel = if (UpdatePreferencesStore.isPrereleaseVersion(installedVersionName)) {
                UpdateChannel.DEV
            } else {
                otaSettings.channel
            }
            val checked = withTimeout(30_000) {
                repository.check(
                    ownerRepo = ownerRepo,
                    installedVersion = installedVersionName,
                    channel = channel,
                    force = true,
                    bypassCooldown = true,
                    isTv = BuildConfig.TV_ONLY,
                    flavor = if (BuildConfig.FULL_FLEET) "fullfleet" else null,
                    abi = deviceAbi,
                    requireAsset = true,
                )
            }
            when (checked) {
                is AppUpdateCheck.Available -> {
                    val asset = checked.asset
                    val sha = checked.sha256
                    val parsedEntries = ChangelogParser.fromReleases(checked.between)
                    val betweenMd = checked.between.joinToString("\n\n---\n\n") { rel ->
                        "## ${rel.tagName}\n\n${rel.body.trim()}"
                    }
                    when {
                        !VersionPrecedence.isNewer(checked.target.tagName, installedVersionName) -> {
                            prefs.rememberLatestSeen(installedVersionName, includePre)
                            mutableState.update {
                                it.copy(
                                    currentVersion = installedVersionName,
                                    phase = UpdatePhase.Current,
                                    message = "Up to date (v$installedVersionName · ${channel.wire}).",
                                    source = checked.source.wire,
                                    stale = checked.stale,
                                )
                            }
                        }
                        asset == null -> {
                            throw UpdateException("Found ${checked.target.tagName}, but no matching APK asset for this device (${if (BuildConfig.TV_ONLY) "tv" else "phone"}/${deviceAbi ?: "unknown"}).")
                        }
                        sha == null -> {
                            throw UpdateException("Found ${checked.target.tagName} (${asset.name}), but its SHA-256 checksum is missing.")
                        }
                        else -> {
                            val rel = UpdateRelease(
                                version = checked.target.tagName.removePrefix("v"),
                                tag = checked.target.tagName,
                                assetUrl = asset.browserDownloadUrl,
                                sha256 = sha,
                                size = asset.size,
                                publishedAt = checked.target.publishedAt,
                                channel = channel.wire,
                            )
                            prefs.rememberLatestSeen(rel.version, checked.target.prerelease)
                            mutableState.update {
                                it.copy(
                                    currentVersion = installedVersionName,
                                    phase = UpdatePhase.Available,
                                    release = rel,
                                    message = "Update v${rel.version} is available.",
                                    changelog = betweenMd.ifBlank { null },
                                    changelogEntries = parsedEntries,
                                    source = checked.source.wire,
                                    stale = checked.stale,
                                )
                            }
                        }
                    }
                }
                is AppUpdateCheck.UpToDate -> {
                    prefs.rememberLatestSeen(installedVersionName, includePre)
                    mutableState.update {
                        it.copy(
                            currentVersion = installedVersionName,
                            phase = UpdatePhase.Current,
                            message = "Up to date (v$installedVersionName · ${channel.wire}).",
                            source = checked.source.wire,
                            stale = checked.stale,
                        )
                    }
                }
                is AppUpdateCheck.Failed -> {
                    val detail = if (checked.reason == "no_matching_asset") {
                        val tag = checked.lastKnown?.tagName ?: "new release"
                        "Found $tag, but no matching APK asset for this device (${if (BuildConfig.TV_ONLY) "tv" else "phone"}/${deviceAbi ?: "unknown"})."
                    } else {
                        "Update check failed (${checked.reason}). Check your connection and try again."
                    }
                    throw UpdateException(detail)
                }
            }
        }
    }

    fun download(ignoreMetered: Boolean = false) {
        if (!canInstall() || busy()) return
        if (!ignoreMetered && needsMeteredConfirmation()) return
        val release = state.value.release ?: return
        val epoch = generation.incrementAndGet()
        speedEstimator.reset()
        start(epoch) {
            deleteReadyFile()
            mutableState.update {
                it.copy(
                    phase = UpdatePhase.Downloading,
                    progress = 0,
                    downloadedBytes = 0L,
                    totalBytes = release.size,
                    speedBytesPerSec = 0L,
                    etaSeconds = null,
                    waitingForNetwork = false,
                    message = null,
                )
            }
            var created: File? = null
            var retained = false
            try {
                val file = withContext(Dispatchers.IO) {
                    if (!folder.isDirectory && !folder.mkdirs()) throw UpdateException("The update folder could not be created.")
                    File.createTempFile("flick-", ".apk", folder).also { created = it }
                }
                currentCoroutineContext().ensureActive()
                withTimeout(180_000) {
                    val digest = download.apkWithBytes(release, file) { percent, downloaded, total ->
                        if (generation.get() == epoch) {
                            val metrics = speedEstimator.update(downloaded, total, release.size, SystemClock.elapsedRealtime())
                            if (metrics.shouldEmitUi || percent == 100) {
                                mutableState.update {
                                    if (it.phase == UpdatePhase.Downloading) {
                                        it.copy(
                                            progress = percent,
                                            downloadedBytes = downloaded,
                                            totalBytes = total,
                                            speedBytesPerSec = metrics.bytesPerSecond,
                                            etaSeconds = metrics.etaSeconds,
                                            waitingForNetwork = false,
                                        )
                                    } else it
                                }
                                publishDownloadLiveUpdate(release.version, percent)
                            }
                        }
                    }
                    if (digest != release.sha256) throw UpdateException("The update download could not be verified. Try again.")
                    mutableState.update { it.copy(phase = UpdatePhase.Verifying) }
                    if (!ApkSafetyChecker.verifySignatureAgainstInstalled(app, file)) {
                        throw UpdateException("The update signature does not match the installed app.")
                    }
                    installer.verify(file, release)
                }
                currentCoroutineContext().ensureActive()
                if (!canInstall()) throw UpdateException("Choose an adult profile and open Updates to continue.")
                readyFile = file
                retained = true
                mutableState.update { it.copy(phase = UpdatePhase.Ready, progress = 100, speedBytesPerSec = 0L, etaSeconds = null) }
            } finally {
                endDownloadLiveUpdate()
                if (!retained) withContext(NonCancellable + Dispatchers.IO) { created?.delete() }
            }
        }
    }

    private fun publishDownloadLiveUpdate(version: String, percent: Int) =
        UpdateSilentInstallHelper.publishDownloadLiveUpdate(app, version, percent)

    private fun endDownloadLiveUpdate() =
        UpdateSilentInstallHelper.endDownloadLiveUpdate(app)

    /** Permission return never installs automatically; the viewer selects Install update again. */
    fun install(onPermissionRequired: (Intent) -> Unit) {
        if (!canInstall() || busy() || state.value.phase != UpdatePhase.Ready) return
        val release = state.value.release ?: return
        val file = readyFile ?: return
        val silentEngine = silentInstallEngine()
        if (silentEngine == null && !installer.allowed()) {
            UpdateForegroundCoordinator.runOrDeferInstall({ install(onPermissionRequired) })
            mutableState.update { it.copy(message = "Allow Smart Home Launcher to install updates, installation will resume automatically.") }
            runCatching { onPermissionRequired(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))) }
                .onFailure { mutableState.update { it.copy(message = "Open Android Settings and allow Smart Home Launcher under Install unknown apps, then return to Updates.") } }
            return
        }
        val epoch = generation.incrementAndGet()
        start(epoch) {
            mutableState.update { it.copy(phase = UpdatePhase.Verifying, message = null) }
            val versionCode = try { installer.verify(file, release) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { deleteReadyFile(); throw failure }
            if (!canInstall()) throw UpdateException("Choose an adult profile and open Updates to continue.")
            if (silentEngine != null) {
                mutableState.update { it.copy(phase = UpdatePhase.Installing, message = "Installing via $silentEngine…") }
                if (UpdateSilentInstallHelper.trySilentInstall(app, file)) {
                    deleteReadyFile()
                    mutableState.value = UpdateState(phase = UpdatePhase.Current, message = "Updated to v${release.version} via $silentEngine.")
                    return@start
                }
            }
            fallbackSessionInstall(file, versionCode, onPermissionRequired)
        }
    }

    private suspend fun fallbackSessionInstall(file: File, versionCode: Long, onPermissionRequired: (Intent) -> Unit) {
        if (!installer.allowed()) {
            mutableState.update { it.copy(phase = UpdatePhase.Ready, message = "Allow Flick to install updates, then tap Install.") }
            runCatching { onPermissionRequired(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))) }
            return
        }
        var pending: PendingUpdate? = null
        try {
            pending = installer.stage(file, versionCode)
            activeSession = pending
            currentCoroutineContext().ensureActive()
            if (!canInstall()) throw UpdateException("Choose an adult profile and open Updates to continue.")
            mutableState.update { it.copy(phase = UpdatePhase.Installing) }
            installer.commit(pending)
            deleteReadyFile()
        } catch (failure: Exception) {
            withContext(NonCancellable) { installer.abandon(pending ?: installer.pending()) }
            activeSession = null
            throw failure
        }
    }

    fun cancel() {
        UpdateForegroundCoordinator.clearPending()
        generation.incrementAndGet()
        activeSession = null
        val previous = state.value
        mutableState.value = previous.copy(
            phase = if (previous.release == null) UpdatePhase.Idle else UpdatePhase.Available,
            progress = 0, message = null,
        )
        if (cleanup?.isCompleted == false) return
        val previousOperation = operation
        previousOperation?.cancel()
        val oldFile = readyFile
        readyFile = null
        cleanup = scope.launch {
            try {
                previousOperation?.cancelAndJoin()
                withContext(Dispatchers.IO) { oldFile?.delete() }
                installer.abandon()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableState.update { it.copy(phase = UpdatePhase.Installing,
                    message = "Android could not cancel the previous update. Try Cancel installation again.") }
            }
        }
    }

    /** Reconcile Android's session after permission screens or process recreation, without installing. */
    fun refresh() {
        if (operation?.isCompleted == false || cleanup?.isCompleted == false) return
        val epoch = generation.get()
        start(epoch) {
            withContext(Dispatchers.IO) {
                folder.listFiles()?.filter { it != readyFile && it.name.startsWith("flick-") && it.name.endsWith(".apk") }
                    ?.forEach { it.delete() }
            }
            val pending = withContext(Dispatchers.IO) { installer.pending() }
            if (pending != null) {
                val finished = installer.finished()
                val committed = if (finished) false else installer.committed()
                if (generation.get() != epoch) return@start
                when {
                    finished -> {
                        if (!installer.clear(pending)) return@start
                        activeSession = null
                        deleteReadyFile()
                        mutableState.value = UpdateState(phase = UpdatePhase.Current)
                    }
                    committed -> {
                        activeSession = pending
                        mutableState.update { it.copy(phase = UpdatePhase.Installing) }
                    }
                    else -> {
                        if (!installer.abandon(pending) || generation.get() != epoch) return@start
                        activeSession = null
                        mutableState.update { it.copy(phase = if (it.release == null) UpdatePhase.Idle else UpdatePhase.Available,
                            message = "Installation was not completed. You can try again.") }
                    }
                }
            } else if (state.value.phase == UpdatePhase.Ready && installer.allowed()) {
                mutableState.update { it.copy(message = null) }
            }
        }
    }

    fun onInstallResult(intent: Intent): Job {
        val epoch = generation.get()
        return scope.launch {
            try {
                val pending = withContext(Dispatchers.IO) { installer.pending() } ?: return@launch
                if (generation.get() != epoch || cleanup?.isCompleted == false || !installer.matches(intent, pending)) return@launch
                UpdateSilentInstallHelper.handleInstallerCallbackStatus(
                    app = app,
                    installer = installer,
                    pending = pending,
                    intent = intent,
                    isCurrentAttempt = { activeSession == pending && state.value.phase == UpdatePhase.Installing && generation.get() == epoch },
                    canInstall = canInstall,
                    onClearActive = { if (generation.get() == epoch) activeSession = null },
                    onSuccess = { mutableState.value = UpdateState(phase = UpdatePhase.Current) },
                    onFailed = { msg -> if (generation.get() == epoch) installFailed(msg) },
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (generation.get() == epoch) installFailed("Android could not complete the update. Open Updates to try again.")
            }
        }
    }

    private fun installFailed(message: String) {
        mutableState.update { it.copy(phase = if (it.release == null) UpdatePhase.Idle else UpdatePhase.Available, message = message) }
    }

    private fun busy(): Boolean = operation?.isCompleted == false || cleanup?.isCompleted == false || state.value.phase == UpdatePhase.Installing

    private fun start(epoch: Long, action: suspend () -> Unit) {
        operation = scope.launch {
            try { action() }
            catch (_: TimeoutCancellationException) {
                if (generation.get() == epoch) installFailed("The update request timed out. Check the connection and try again.")
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (generation.get() == epoch) mutableState.update {
                    it.copy(phase = if (readyFile != null) UpdatePhase.Ready else if (it.release == null) UpdatePhase.Idle else UpdatePhase.Available,
                        message = (failure as? UpdateException)?.message ?: "The update could not be completed. Try again.")
                }
            }
        }
    }

    private suspend fun deleteReadyFile() {
        val file = readyFile
        readyFile = null
        withContext(NonCancellable + Dispatchers.IO) { file?.delete() }
    }
}
