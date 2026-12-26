package app.flick.tv.apps

import android.content.ComponentName
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Build
import android.os.Process
import app.flick.tv.phone.PhoneProfileSupport
import app.flick.tv.phone.UserProfileKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class AndroidCatalogue(context: Context) {
    private val context = context.applicationContext
    private val cache = AppCatalogueCache(::readApps)
    val revision = cache.revision

    init {
        // The catalogue and receiver share the process lifetime; Activities do not own either.
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { cache.invalidate() }
        }
        fun observe(filter: IntentFilter) {
            if (Build.VERSION.SDK_INT >= 33) this.context.registerReceiver(changes, filter, Context.RECEIVER_NOT_EXPORTED)
            else {
                @Suppress("DEPRECATION")
                this.context.registerReceiver(changes, filter)
            }
        }
        observe(IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })
        observe(IntentFilter().apply {
            addAction(Intent.ACTION_LOCALE_CHANGED)
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_AVAILABLE)
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                addAction(Intent.ACTION_PROFILE_AVAILABLE)
                addAction(Intent.ACTION_PROFILE_UNAVAILABLE)
                addAction(Intent.ACTION_PROFILE_ACCESSIBLE)
                addAction(Intent.ACTION_PROFILE_INACCESSIBLE)
            }
        })
    }

    suspend fun apps(): List<AppEntry> = cache.apps()

    private fun homePackages() =
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapTo(mutableSetOf()) { it.activityInfo.packageName }

    suspend fun readCachedMetadata(): List<AppEntry> = withContext(Dispatchers.IO) {
        val file = File(context.filesDir, "app_catalogue_meta_v1.json")
        if (!file.exists()) return@withContext emptyList()
        val homes = homePackages()
        val ownPkg = context.packageName
        runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val list = mutableListOf<AppEntry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val pkg = o.optString("p")
                if (pkg.isBlank() || shouldExcludeLauncherPackage(pkg, ownPkg, homes)) continue
                val isBanner = o.optBoolean("b", false)
                val vc = o.optLong("vc", -1L)
                val lut = o.optLong("lut", 0L)
                val cachedArtwork = if (vc >= 0L) {
                    TvAndPhoneDiskArtworkCache.getCachedDrawable(context, pkg, vc, lut, isBanner)
                } else {
                    null
                }
                val cachedIcon = if (isBanner && vc >= 0L) {
                    TvAndPhoneDiskArtworkCache.getCachedDrawable(context, pkg, vc, lut, isBanner = false) ?: cachedArtwork
                } else {
                    cachedArtwork
                }
                list.add(
                    AppEntry(
                        packageName = pkg,
                        name = o.optString("n", pkg),
                        artwork = cachedArtwork,
                        system = o.optBoolean("s", false),
                        artworkIsBanner = isBanner,
                        canUninstall = o.optBoolean("u", false),
                        icon = cachedIcon,
                        category = o.optInt("c", -1),
                        userSerial = o.optLong("us", 0L),
                        componentName = o.optString("cn", ""),
                        isWorkProfile = o.optBoolean("wk", false),
                        isPrivateSpace = o.optBoolean("pr", false),
                        isArchived = o.optBoolean("ar", false),
                    ),
                )
            }
            list
        }.getOrDefault(emptyList())
    }

    private suspend fun readApps(): List<AppEntry> = withContext(Dispatchers.IO) {
        val manager = context.packageManager
        val homes = homePackages()
        val isTvDevice = de.faserf.common.DeviceModeHelper.isTvHardware(context)
        val ecoPrefs = de.faserf.common.EcosystemConfigStore.get(context).current
        val sem = Semaphore(4)

        val entries = if (isTvDevice) {
            val tvItems = manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
            val phoneItems = if (tvItems.isEmpty()) manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0) else emptyList()
            val uniqueItems = (tvItems + phoneItems)
                .distinctBy { it.activityInfo.packageName }
                .filter {
                    val pkg = it.activityInfo.packageName
                    !shouldExcludeLauncherPackage(pkg, context.packageName, homes) &&
                        !(ecoPrefs.hideManagedMediaIcons && de.faserf.launcherux.DefaultAppLayoutPolicy.shouldHideManagedIcon(
                            packageName = pkg,
                            nativeVideoActive = false,
                            nativeMusicActive = ecoPrefs.mediaHubNativeEnabled && ecoPrefs.mediaHubIconEnabled,
                        ))
                }
            coroutineScope {
                uniqueItems.map { item ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            currentCoroutineContext().ensureActive()
                            val info = item.activityInfo.applicationInfo
                            val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                            val ver = TvAndPhoneDiskArtworkCache.readPackageVersionMeta(context, info.packageName)
                            val cachedBanner = if (ver.first >= 0L) TvAndPhoneDiskArtworkCache.getCachedDrawable(context, info.packageName, ver.first, ver.second, isBanner = true) else null
                            val cachedIcon = if (ver.first >= 0L) TvAndPhoneDiskArtworkCache.getCachedDrawable(context, info.packageName, ver.first, ver.second, isBanner = false) else null
                            val banner = cachedBanner ?: runCatching { item.activityInfo.loadBanner(manager) }.getOrNull()
                                ?: runCatching { manager.getApplicationBanner(info) }.getOrNull()
                            val appIcon = cachedIcon ?: runCatching { item.loadIcon(manager) }.getOrNull()
                            val appCategory = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) info.category else -1
                            AppEntry(
                                packageName = info.packageName,
                                name = runCatching { item.loadLabel(manager).toString() }.getOrDefault(info.packageName),
                                artwork = banner ?: appIcon,
                                system = system,
                                artworkIsBanner = banner != null,
                                canUninstall = !system && info.packageName !in homes,
                                icon = appIcon ?: banner,
                                category = appCategory,
                                componentName = ComponentName(item.activityInfo.packageName, item.activityInfo.name).flattenToShortString(),
                                isArchived = PhoneProfileSupport.isArchivedInfo(info),
                            )
                        }
                    }
                }.awaitAll()
            }
        } else {
            val profiles = PhoneProfileSupport.listProfiles(context)
            val profileActivities = profiles.flatMap { profile ->
                PhoneProfileSupport.queryLauncherActivities(context, profile.userHandle)
                    .distinctBy { it.componentName.packageName }
                    .map { act -> profile to act }
            }.filter { (_, act) ->
                val pkg = act.componentName.packageName
                !shouldExcludeLauncherPackage(pkg, context.packageName, homes) &&
                    !(ecoPrefs.hideManagedMediaIcons && de.faserf.launcherux.DefaultAppLayoutPolicy.shouldHideManagedIcon(
                        packageName = pkg,
                        nativeVideoActive = false,
                        nativeMusicActive = ecoPrefs.mediaHubNativeEnabled && ecoPrefs.mediaHubIconEnabled,
                    ))
            }
            val densityDpi = context.resources.displayMetrics.densityDpi
            coroutineScope {
                profileActivities.map { (profile, act) ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            currentCoroutineContext().ensureActive()
                            val info = act.applicationInfo
                            val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                            // Prefer unbadged getIcon() so Work Profile apps preserve AdaptiveIconDrawable.
                            val appIcon = runCatching { act.getIcon(densityDpi) }.getOrNull()
                                ?: runCatching { act.getBadgedIcon(densityDpi) }.getOrNull()
                            val appCategory = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) info.category else -1
                            AppEntry(
                                packageName = info.packageName,
                                name = runCatching { act.label.toString() }.getOrDefault(info.packageName),
                                artwork = appIcon,
                                system = system,
                                artworkIsBanner = false,
                                canUninstall = !system && info.packageName !in homes && profile.kind == UserProfileKind.PERSONAL,
                                icon = appIcon,
                                category = appCategory,
                                userSerial = profile.serialNumber,
                                componentName = act.componentName.flattenToShortString(),
                                isWorkProfile = profile.kind == UserProfileKind.WORK,
                                isPrivateSpace = profile.kind == UserProfileKind.PRIVATE_SPACE,
                                isArchived = PhoneProfileSupport.isArchivedActivity(act),
                            )
                        }
                    }
                }.awaitAll()
            }
        }.sortedBy { it.name.lowercase() }

        // Persist lightweight metadata snapshot + pre-scaled WebP artwork asynchronously.
        val versionMeta = HashMap<String, Pair<Long, Long>>(entries.size)
        for (entry in entries) {
            val meta = TvAndPhoneDiskArtworkCache.readPackageVersionMeta(context, entry.packageName)
            versionMeta[entry.packageName] = meta
            TvAndPhoneDiskArtworkCache.putAsync(
                context = context,
                packageName = entry.packageName,
                versionCode = meta.first,
                lastUpdateTime = meta.second,
                drawable = entry.artwork,
                isBanner = entry.artworkIsBanner,
            )
            if (entry.artworkIsBanner && entry.icon != null && entry.icon !== entry.artwork) {
                TvAndPhoneDiskArtworkCache.putAsync(
                    context = context,
                    packageName = entry.packageName,
                    versionCode = meta.first,
                    lastUpdateTime = meta.second,
                    drawable = entry.icon,
                    isBanner = false,
                )
            }
        }
        persistCatalogueMetadata(context, entries, versionMeta)
        runCatching { app.flick.tv.phone.PhoneAppCategorizer.refreshCapabilities(context) }
        entries
    }

    suspend fun continueItems(): List<ContinueItem> = withContext(Dispatchers.IO) {
        val readContext = currentCoroutineContext()
        readContext.ensureActive()
        val results = mutableListOf<ContinueItem>()
        val watchCols = arrayOf("_id", "package_name", "title", "poster_art_uri", "thumbnail_uri", "intent_uri",
            "last_playback_position_millis", "duration_millis", "short_description")
        try {
            context.contentResolver.query(Uri.parse("content://android.media.tv/watch_next_program"), watchCols, null, null,
                "last_engagement_time_utc_millis DESC")?.use { cursor ->
                var inspected = 0
                while (results.size < 25 && inspected < 250) {
                    readContext.ensureActive()
                    if (!cursor.moveToNext()) break
                    inspected++
                    val pos = cursor.getLong(6)
                    val duration = cursor.getLong(7)
                    val thumb = cursor.getString(4)?.takeIf(String::isNotBlank)
                    val poster = cursor.getString(3)?.takeIf(String::isNotBlank)
                    val artwork = thumb ?: poster
                    val fallbackArt = if (thumb != null && poster != null && thumb != poster) poster else null
                    val uri = cursor.getString(5) ?: continue
                    val pkg = cursor.getString(1) ?: continue
                    val parsedUri = runCatching { Uri.parse(uri) }.getOrNull()
                    val faserfHost = if (parsedUri?.scheme.equals("faserf-app", ignoreCase = true)) parsedUri?.host?.lowercase().orEmpty() else ""
                    val libName = if (faserfHost == "cinema") parsedUri?.getQueryParameter("lib").orEmpty() else ""
                    val remain = if (duration > pos && duration > 0L) ((duration - pos) / 60_000L).toInt().coerceAtLeast(1) else 0
                    val prog = if (duration > 0L) (pos.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
                    results.add(
                        ContinueItem(
                            id = cursor.getLong(0),
                            packageName = pkg,
                            title = cursor.getString(2).orEmpty(),
                            artwork = artwork,
                            intentUri = uri,
                            progress = prog,
                            subtitle = cursor.getString(8).orEmpty().take(80),
                            remainingMinutes = remain,
                            fallbackArtwork = fallbackArt,
                            libraryName = libName,
                            sourceKind = faserfHost.takeIf { it in setOf("cinema", "video", "music") }.orEmpty(),
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (err: Exception) { de.faserf.common.FaserfLogger.d("AndroidCatalogue", "Watch Next query skipped: ${err.message}") }

        // Fallback/enrich from TV Preview Channels (used by Jellyfin, SmartTube, streaming apps)
        if (results.size < 16) {
            val prevCols = arrayOf("_id", "package_name", "title", "poster_art_uri", "thumbnail_uri", "intent_uri",
                "last_playback_position_millis", "duration_millis", "short_description")
            try {
                context.contentResolver.query(Uri.parse("content://android.media.tv/preview_program"), prevCols, null, null, null)?.use { cursor ->
                    var inspected = 0
                    val seen = results.mapTo(mutableSetOf()) { "${it.packageName}:${it.title}" }
                    while (results.size < 25 && inspected < 200) {
                        readContext.ensureActive()
                        if (!cursor.moveToNext()) break
                        inspected++
                        val title = cursor.getString(2).orEmpty()
                        val pkg = cursor.getString(1) ?: continue
                        val key = "$pkg:$title"
                        if (title.isBlank() || key in seen) continue
                        val uri = cursor.getString(5) ?: continue
                        val parsedUri = runCatching { Uri.parse(uri) }.getOrNull()
                        val faserfHost = if (parsedUri?.scheme.equals("faserf-app", ignoreCase = true)) parsedUri?.host?.lowercase().orEmpty() else ""
                        val libName = if (faserfHost == "cinema") parsedUri?.getQueryParameter("lib").orEmpty() else ""
                        val pos = cursor.getLong(6)
                        val duration = cursor.getLong(7)
                        val thumb = cursor.getString(4)?.takeIf(String::isNotBlank)
                        val poster = cursor.getString(3)?.takeIf(String::isNotBlank)
                        val artwork = thumb ?: poster
                        val fallbackArt = if (thumb != null && poster != null && thumb != poster) poster else null
                        val remain = if (duration > pos && duration > 0L) ((duration - pos) / 60_000L).toInt().coerceAtLeast(1) else 0
                        val prog = if (duration > 0L) (pos.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
                        seen.add(key)
                        results.add(
                            ContinueItem(
                                id = 1_000_000L + cursor.getLong(0),
                                packageName = pkg,
                                title = title,
                                artwork = artwork,
                                intentUri = uri,
                                progress = prog,
                                subtitle = cursor.getString(8).orEmpty().take(80),
                                remainingMinutes = remain,
                                fallbackArtwork = fallbackArt,
                                libraryName = libName,
                                sourceKind = faserfHost.takeIf { it in setOf("cinema", "video", "music") }.orEmpty(),
                            ),
                        )
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (err: Exception) { de.faserf.common.FaserfLogger.d("AndroidCatalogue", "Preview program fallback skipped: ${err.message}") }
        }
        if (results.isNotEmpty()) {
            val sample = results.take(3).joinToString(" | ") { "${it.title}=${it.artwork ?: "null"}" }
            de.faserf.common.FaserfLogger.d("AndroidCatalogue", "Continue items=${results.size} sample=[$sample]")
        }
        results
    }

    suspend fun previewChannels(): List<PreviewChannel> = withContext(Dispatchers.IO) {
        val readContext = currentCoroutineContext()
        readContext.ensureActive()
        val channels = LinkedHashMap<Long, Pair<String, String>>()
        try {
            context.contentResolver.query(
                Uri.parse("content://android.media.tv/channel"),
                arrayOf("_id", "package_name", "display_name"),
                null,
                null,
                null,
            )?.use { cursor ->
                while (cursor.moveToNext() && channels.size < 20) {
                    val id = cursor.getLong(0)
                    val pkg = cursor.getString(1).orEmpty()
                    if (pkg == context.packageName) continue
                    val appLabel = runCatching {
                        val ai = context.packageManager.getApplicationInfo(pkg, 0)
                        context.packageManager.getApplicationLabel(ai).toString()
                    }.getOrDefault("")
                    val cleanFallback = humanizePackageLabel(pkg)
                    val rawName = cursor.getString(2).orEmpty().trim()
                    val name = when {
                        rawName.isNotBlank() && !rawName.equals(pkg.substringAfterLast('.'), ignoreCase = true) && !rawName.endsWith("atv", ignoreCase = true) -> rawName
                        appLabel.isNotBlank() -> appLabel
                        else -> cleanFallback
                    }
                    if (pkg.isNotBlank()) channels[id] = pkg to name
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (err: Exception) { de.faserf.common.FaserfLogger.d("AndroidCatalogue", "TV channel metadata query skipped: ${err.message}") }

        val grouped = LinkedHashMap<Long, MutableList<ContinueItem>>()
        try {
            context.contentResolver.query(
                Uri.parse("content://android.media.tv/preview_program"),
                arrayOf("_id", "channel_id", "package_name", "title", "poster_art_uri", "thumbnail_uri", "intent_uri", "last_playback_position_millis", "duration_millis", "short_description"),
                null,
                null,
                null,
            )?.use { cursor ->
                var inspected = 0
                while (inspected < 300) {
                    readContext.ensureActive()
                    if (!cursor.moveToNext()) break
                    inspected++
                    val chId = cursor.getLong(1)
                    val title = cursor.getString(3).orEmpty()
                    val uri = cursor.getString(6) ?: continue
                    val pkg = cursor.getString(2) ?: continue
                    if (title.isBlank()) continue
                    val list = grouped.getOrPut(chId) { mutableListOf() }
                    if (list.size >= 14) continue
                    val thumb = cursor.getString(5)?.takeIf(String::isNotBlank)
                    val poster = cursor.getString(4)?.takeIf(String::isNotBlank)
                    val pos = cursor.getLong(7)
                    val dur = cursor.getLong(8)
                    val prog = if (dur > 0L) (pos.toDouble() / dur).toFloat().coerceIn(0f, 1f) else 0f
                    val remain = if (dur > pos && dur > 0L) ((dur - pos) / 60_000L).toInt().coerceAtLeast(1) else 0
                    list.add(
                        ContinueItem(
                            id = 2_000_000L + cursor.getLong(0),
                            packageName = pkg,
                            title = title,
                            artwork = thumb ?: poster,
                            fallbackArtwork = if (thumb != null && poster != null && thumb != poster) poster else null,
                            intentUri = uri,
                            progress = prog,
                            subtitle = cursor.getString(9).orEmpty().take(80),
                            remainingMinutes = remain,
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (err: Exception) { de.faserf.common.FaserfLogger.d("AndroidCatalogue", "Grouped preview program query skipped: ${err.message}") }

        grouped.entries.mapNotNull { (chId, items) ->
            if (items.isEmpty()) return@mapNotNull null
            val meta = channels[chId]
            val pkg = meta?.first ?: items.first().packageName
            if (pkg == context.packageName) return@mapNotNull null
            val name = meta?.second ?: humanizePackageLabel(pkg)
            PreviewChannel(chId, pkg, name, items)
        }.take(8)
    }

    companion object {
        private val KNOWN_HOME_LAUNCHERS = AndroidCatalogueLabels.KNOWN_HOME_LAUNCHERS

        fun shouldExcludeLauncherPackage(pkg: String, ownPackage: String, homePackages: Set<String>): Boolean =
            pkg == ownPackage || pkg in homePackages || pkg in KNOWN_HOME_LAUNCHERS

        fun humanizePackageLabel(pkg: String): String = AndroidCatalogueLabels.humanizePackageLabel(pkg)
    }

    fun launch(entry: AppEntry, tvOnly: Boolean = false) {
        if ((entry.isWorkProfile || entry.isPrivateSpace) && entry.componentName.isNotBlank()) {
            val cn = ComponentName.unflattenFromString(entry.componentName)
            val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
            val handle = PhoneProfileSupport.findUserHandle(context, entry.userSerial)
            if (cn != null && la != null) {
                val ok = runCatching { la.startMainActivity(cn, handle, null, null); true }.getOrDefault(false)
                if (ok) return
            }
        }
        launch(entry.packageName, tvOnly)
    }

    fun launch(packageName: String, tvOnly: Boolean = false) {
        require(packageName != context.packageName) { "Choose another app" }
        val manager = context.packageManager
        val intent = manager.getLeanbackLaunchIntentForPackage(packageName)
            ?: if (tvOnly) null else manager.getLaunchIntentForPackage(packageName)
        requireNotNull(intent) { "This app cannot be launched" }
        startWithFade(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun open(item: ContinueItem) {
        val intent = Intent.parseUri(item.intentUri, Intent.URI_INTENT_SCHEME)
        intent.selector = null
        intent.component?.takeIf { it.packageName != item.packageName }?.let { intent.component = null }
        intent.setPackage(item.packageName)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startWithFade(intent)
    }

    private fun startWithFade(intent: Intent) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { context.startActivity(intent) }
            return
        }
        runCatching {
            val opts = android.app.ActivityOptions.makeCustomAnimation(
                context,
                android.R.anim.fade_in,
                android.R.anim.fade_out,
            ).toBundle()
            context.startActivity(intent, opts)
        }.onFailure {
            context.startActivity(intent)
        }
    }

    fun canUninstall(app: AppEntry): Boolean =
        !app.system && app.packageName != context.packageName && app.packageName !in homePackages()
}
