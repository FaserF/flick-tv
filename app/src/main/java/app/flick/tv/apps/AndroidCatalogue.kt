package app.flick.tv.apps

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.content.pm.ApplicationInfo
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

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
            addAction(Intent.ACTION_CONFIGURATION_CHANGED)
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_AVAILABLE)
            addAction(Intent.ACTION_EXTERNAL_APPLICATIONS_UNAVAILABLE)
        })
    }

    suspend fun apps(): List<AppEntry> = cache.apps()

    private fun homePackages() =
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .mapTo(mutableSetOf()) { it.activityInfo.packageName }

    private suspend fun readApps(): List<AppEntry> = withContext(Dispatchers.IO) {
        val manager = context.packageManager
        val homes = homePackages()
        val tvItems = manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
        val phoneItems = manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val combined = if (tvItems.isNotEmpty() && de.faserf.common.DeviceModeHelper.isTvHardware(context)) tvItems else (tvItems + phoneItems)
        combined
            .distinctBy { it.activityInfo.packageName }.filter { it.activityInfo.packageName != context.packageName }
            .map { item ->
                currentCoroutineContext().ensureActive()
                val info = item.activityInfo.applicationInfo
                val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val banner = runCatching { item.activityInfo.loadBanner(manager) }.getOrNull()
                    ?: runCatching { manager.getApplicationBanner(info) }.getOrNull()
                AppEntry(info.packageName, runCatching { item.loadLabel(manager).toString() }.getOrDefault(info.packageName),
                    banner ?: runCatching { item.loadIcon(manager) }.getOrNull(),
                    system, artworkIsBanner = banner != null,
                    canUninstall = !system && info.packageName !in homes)
            }.sortedBy { it.name.lowercase() }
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
                        ),
                    )
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { }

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
                            ),
                        )
                    }
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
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
        catch (_: Exception) { }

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
        catch (_: Exception) { }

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
        fun humanizePackageLabel(pkg: String): String = when (pkg.lowercase()) {
            "tv.emby.embyatv" -> "Emby"
            "org.jellyfin.androidtv" -> "Jellyfin"
            "com.edde746.plezy" -> "Plezy"
            "org.smarttube.stable", "com.teamsmarttube.videomanager.tv" -> "SmartTube"
            "com.netflix.ninja", "com.netflix.ninja.clone" -> "Netflix"
            "com.disney.disneyplus" -> "Disney+"
            "com.amazon.amazonvideo.livingroom", "com.amazon.amazonvideo.livingroom.mod" -> "Prime Video"
            "com.spotify.tv.android" -> "Spotify"
            "com.zdf.android.mediathek" -> "ZDF"
            "de.swr.avp.ard.tv" -> "ARD"
            "tv.twitch.android.app" -> "Twitch"
            "com.soundcloud.android" -> "SoundCloud"
            "com.google.android.youtube.tv" -> "YouTube"
            "com.google.android.youtube.tvmusic" -> "YouTube Music"
            else -> pkg.substringAfterLast('.')
                .replace(Regex("(?i)(androidtv|atv|livingroom|tv)$"), "")
                .replace('_', ' ')
                .trim()
                .replaceFirstChar { it.uppercase() }
                .ifBlank { pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() } }
        }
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
