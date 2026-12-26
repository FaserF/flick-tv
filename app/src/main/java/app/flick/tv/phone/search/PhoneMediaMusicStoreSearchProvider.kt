// SPDX-License-Identifier: MIT
package app.flick.tv.phone.search

import android.content.Context
import android.content.Intent
import android.net.Uri
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.media.GlobalMediaProvider
import app.flick.tv.media.GlobalMediaSearchOrchestrator
import app.flick.tv.phone.PhoneLiveSearchEngine
import app.flick.tv.phone.PhoneSystemActions
import de.faserf.appstore.PlayMarketUriBuilder
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.pixelai.GoogleAiSearchLauncher
import de.faserf.search.InlineControl
import de.faserf.search.ParsedSearchQuery
import de.faserf.search.SearchResultKind
import de.faserf.search.SearchScope
import de.faserf.search.SearchSecondaryAction
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UniversalSearchProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Music Hub provider: Spotify / YT Music / Music Hub tracks with direct play actions. */
class PhoneMusicSearchProvider(
    private val context: Context,
    private val ecosystem: FaserfEcosystemHost?,
    private val enabledProvider: () -> Boolean,
    private val onCloseDrawer: () -> Unit,
    private val onOpenMusicHub: () -> Unit,
) : UniversalSearchProvider {
    override val id: String = "music_hub"
    override val scope: SearchScope = SearchScope.MUSIC
    override val isAsync: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        if (!enabledProvider()) return emptyList()
        val q = query.cleanQuery.trim()
        if (q.length < 2) return emptyList()
        val out = mutableListOf<UniversalSearchItem>()

        if (ecosystem != null) {
            val res = GlobalMediaSearchOrchestrator.searchAll(q, ecosystem, providerFilter = GlobalMediaProvider.MUSIC)
            res.hits.take(if (query.isExplicitCommand) 8 else 4).forEachIndexed { idx, hit ->
                out += UniversalSearchItem(
                    id = "music:${hit.id}",
                    kind = SearchResultKind.MUSIC_TRACK,
                    scope = SearchScope.MUSIC,
                    title = hit.title,
                    subtitle = hit.subtitle.ifBlank { "Music Hub" },
                    badge = "PLAY",
                    iconKey = "music",
                    imageUrl = hit.imageUrl,
                    baseScore = (if (query.isExplicitCommand) 96.0 else 72.0) - idx * 2.0,
                    inlineControl = InlineControl.QuickActions(
                        listOf(
                            SearchSecondaryAction("play", "Play", "play") {
                                onCloseDrawer()
                                ecosystem.openMusicWithPayload(hit.title)
                            },
                        ),
                    ),
                    onPrimaryAction = {
                        onCloseDrawer()
                        ecosystem.openMusicWithPayload(hit.title)
                    },
                )
            }
        }

        val enc = URLEncoder.encode(q, Charsets.UTF_8.name())
        out += UniversalSearchItem(
            id = "music:spotify:$q",
            kind = SearchResultKind.MUSIC_TRACK,
            scope = SearchScope.MUSIC,
            title = "Spotify: \"$q\"",
            subtitle = "In Spotify abspielen / suchen",
            badge = "Spotify",
            iconKey = "spotify",
            baseScore = if (query.isExplicitCommand) 82.0 else 58.0,
            onPrimaryAction = {
                onCloseDrawer()
                PhoneLiveSearchEngine.openSpotifySearch(context, q)
            },
        )
        out += UniversalSearchItem(
            id = "music:ytm:$q",
            kind = SearchResultKind.MUSIC_TRACK,
            scope = SearchScope.MUSIC,
            title = "YouTube Music: \"$q\"",
            subtitle = "Direkt auf YT Music suchen",
            badge = "YT Music",
            iconKey = "ytm",
            baseScore = if (query.isExplicitCommand) 80.0 else 55.0,
            onPrimaryAction = {
                onCloseDrawer()
                val uri = Uri.parse("https://music.youtube.com/search?q=$enc")
                val ytm = Intent(Intent.ACTION_VIEW, uri).setPackage("com.google.android.apps.youtube.music").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val opened = runCatching { context.startActivity(ytm); true }.getOrDefault(false)
                if (!opened) GoogleAiSearchLauncher.openUrlInBrowser(context, uri.toString())
            },
        )
        return out
    }
}

/** Media Hub provider: Jellyfin, Seerr, Video Hub, Streaming Hub & Live TV with Play/Request badges. */
class PhoneMediaSearchProvider(
    private val ecosystem: FaserfEcosystemHost?,
    private val enabledProvider: () -> Boolean,
    private val onCloseDrawer: () -> Unit,
    private val onOpenCinemaItem: (String) -> Unit,
) : UniversalSearchProvider {
    override val id: String = "media_hub"
    override val scope: SearchScope = SearchScope.MEDIA
    override val isAsync: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        if (!enabledProvider() || ecosystem == null) return emptyList()
        val q = query.cleanQuery.trim()
        if (q.length < 2) return emptyList()
        val res = GlobalMediaSearchOrchestrator.searchAll(q, ecosystem)
        val ql = q.lowercase(Locale.ROOT)
        return res.hits
            .filter { it.provider != GlobalMediaProvider.APP && it.provider != GlobalMediaProvider.MUSIC }
            .take(if (query.isExplicitCommand) 10 else 6)
            .mapIndexed { idx, hit ->
                val isSeerr = hit.provider == GlobalMediaProvider.SEERR
                val tl = hit.title.trim().lowercase(Locale.ROOT)
                val titleMatches = tl == ql || tl.startsWith(ql) || tl.contains(ql)
                val baseScore = when {
                    query.isExplicitCommand -> 96.0 - idx * 2.0
                    titleMatches -> (72.0 - idx * 2.0).coerceAtLeast(50.0)
                    else -> (40.0 - idx * 2.0).coerceAtLeast(20.0)
                }
                UniversalSearchItem(
                    id = "media:${hit.provider.name}:${hit.id}",
                    kind = SearchResultKind.MEDIA_ITEM,
                    scope = SearchScope.MEDIA,
                    title = hit.title,
                    subtitle = "${hit.provider.label} · ${hit.subtitle}".trimEnd(' ', '·'),
                    badge = if (isSeerr) "ANFRAGEN" else hit.provider.label,
                    iconKey = if (isSeerr) "seerr" else "media",
                    imageUrl = hit.imageUrl,
                    baseScore = baseScore,
                    onPrimaryAction = {
                        onCloseDrawer()
                        when (hit.provider) {
                            GlobalMediaProvider.VIDEO -> ecosystem.openVideoOrBridge(hit.id)
                            GlobalMediaProvider.STREAMING -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "streaming"))
                            else -> onOpenCinemaItem(hit.id)
                        }
                    },
                )
            }
    }
}

/** Play Store / Aurora / F-Droid provider reusing [PlayMarketUriBuilder] from `:app-store-core`. */
class PhoneStoreSearchProvider(
    private val context: Context,
    private val enabledProvider: () -> Boolean,
    private val onCloseDrawer: () -> Unit,
) : UniversalSearchProvider {
    override val id: String = "play_store"
    override val scope: SearchScope = SearchScope.STORE
    override val isAsync: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = withContext(Dispatchers.IO) {
        if (!enabledProvider()) return@withContext emptyList()
        val q = query.cleanQuery.trim()
        if (q.length < 2) return@withContext emptyList()
        val out = mutableListOf<UniversalSearchItem>()

        // Always provide a direct Google Play Store search jump
        out += UniversalSearchItem(
            id = "store:play:$q",
            kind = SearchResultKind.STORE_APP,
            scope = SearchScope.STORE,
            title = "Play Store: \"$q\"",
            subtitle = "Im Google Play Store suchen",
            badge = "Play",
            iconKey = "store",
            baseScore = if (query.isExplicitCommand) 92.0 else 56.0,
            onPrimaryAction = {
                onCloseDrawer()
                openPlayMarket(context, PlayMarketUriBuilder.searchUri(q), PlayMarketUriBuilder.searchWebUrl(q))
            },
        )

        // Inline matching apps from the centralized Fleet / GitHub BuiltInUpdateCatalog.
        val ql = q.lowercase(Locale.ROOT)
        de.faserf.updater.BuiltInUpdateCatalog.specs
            .filter { spec ->
                spec.title.lowercase(Locale.ROOT).contains(ql) ||
                    spec.subtitle.lowercase(Locale.ROOT).contains(ql) ||
                    spec.id.lowercase(Locale.ROOT).contains(ql)
            }
            .take(4)
            .forEachIndexed { idx, spec ->
                out += UniversalSearchItem(
                    id = "store:fleet:${spec.id}",
                    kind = SearchResultKind.STORE_APP,
                    scope = SearchScope.STORE,
                    title = spec.title,
                    subtitle = spec.subtitle,
                    badge = spec.sourceLabel,
                    iconKey = "store",
                    baseScore = (if (query.isExplicitCommand) 90.0 else 58.0) - idx * 2.0,
                    onPrimaryAction = {
                        onCloseDrawer()
                        val pkg = spec.packageCandidates.firstOrNull().orEmpty()
                        PhoneLiveSearchEngine.openInStoreOrAurora(context, pkg, spec.title)
                    },
                )
            }

        // Live F-Droid results (open-source apps installable via F-Droid / Aurora / Play)
        runCatching {
            val enc = URLEncoder.encode(q, Charsets.UTF_8.name())
            val req = Request.Builder().url("https://search.f-droid.org/api/search_apps?q=$enc").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val apps = JSONObject(resp.body?.string().orEmpty()).optJSONArray("apps") ?: return@use
                for (i in 0 until minOf(apps.length(), if (query.isExplicitCommand) 6 else 3)) {
                    val o = apps.optJSONObject(i) ?: continue
                    val name = o.optString("name").takeIf { it.isNotBlank() } ?: continue
                    val pkg = o.optString("url").substringAfterLast('/').takeIf { it.contains('.') }.orEmpty()
                    out += UniversalSearchItem(
                        id = "store:fdroid:${pkg.ifBlank { name }}",
                        kind = SearchResultKind.STORE_APP,
                        scope = SearchScope.STORE,
                        title = name,
                        subtitle = o.optString("summary", "Open-Source App"),
                        badge = "Store",
                        iconKey = "store",
                        imageUrl = o.optString("icon").takeIf { it.isNotBlank() },
                        baseScore = (if (query.isExplicitCommand) 88.0 else 52.0) - i * 2.0,
                        onPrimaryAction = {
                            onCloseDrawer()
                            PhoneLiveSearchEngine.openInStoreOrAurora(context, pkg, name)
                        },
                    )
                }
            }
        }
        out
    }

    private fun openPlayMarket(context: Context, marketUri: String, webUrl: String) {
        val play = Intent(Intent.ACTION_VIEW, Uri.parse(marketUri))
            .setPackage("com.android.vending")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(play); true }.getOrDefault(false)) return
        val generic = Intent(Intent.ACTION_VIEW, Uri.parse(marketUri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(generic); true }.getOrDefault(false)) return
        GoogleAiSearchLauncher.openUrlInBrowser(context, webUrl)
    }

    companion object {
        private val http = OkHttpClient.Builder()
            .connectTimeout(1_500, TimeUnit.MILLISECONDS)
            .readTimeout(1_800, TimeUnit.MILLISECONDS)
            .build()
    }
}

/** Google ecosystem provider: live autocomplete + smart Maps / Translate / Lens shortcuts. */
class PhoneGoogleSearchProvider(
    private val context: Context,
    private val enabledProvider: () -> Boolean,
    private val onCloseDrawer: () -> Unit,
) : UniversalSearchProvider {
    override val id: String = "google_ecosystem"
    override val scope: SearchScope = SearchScope.GOOGLE
    override val isAsync: Boolean = true

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> = withContext(Dispatchers.IO) {
        if (!enabledProvider()) return@withContext emptyList()
        val q = query.cleanQuery.trim()
        if (q.length < 2) return@withContext emptyList()
        val ql = q.lowercase(Locale.ROOT)
        val out = mutableListOf<UniversalSearchItem>()

        if (ql.startsWith("maps ") || ql.startsWith("route ") || ql.startsWith("navigation ")) {
            val dest = q.substringAfter(' ').trim()
            if (dest.isNotEmpty()) {
                out += UniversalSearchItem(
                    id = "google:maps:$dest",
                    kind = SearchResultKind.GOOGLE_SUGGESTION,
                    scope = SearchScope.GOOGLE,
                    title = "Google Maps: $dest",
                    subtitle = "Route oder Ort öffnen",
                    badge = "Maps",
                    iconKey = "map",
                    baseScore = 108.0,
                    onPrimaryAction = {
                        onCloseDrawer()
                        val uri = Uri.parse("geo:0,0?q=${URLEncoder.encode(dest, Charsets.UTF_8.name())}")
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    },
                )
            }
        }

        if (ql.startsWith("übersetze ") || ql.startsWith("translate ")) {
            val text = q.substringAfter(' ').trim()
            if (text.isNotEmpty()) {
                out += UniversalSearchItem(
                    id = "google:translate:$text",
                    kind = SearchResultKind.GOOGLE_SUGGESTION,
                    scope = SearchScope.GOOGLE,
                    title = "Übersetzen: \"$text\"",
                    subtitle = "Google Translate öffnen",
                    badge = "Translate",
                    iconKey = "translate",
                    baseScore = 108.0,
                    onPrimaryAction = {
                        onCloseDrawer()
                        val url = "https://translate.google.com/?sl=auto&tl=de&text=${URLEncoder.encode(text, Charsets.UTF_8.name())}"
                        GoogleAiSearchLauncher.openUrlInBrowser(context, url)
                    },
                )
            }
        }

        runCatching {
            val enc = URLEncoder.encode(q, Charsets.UTF_8.name())
            val req = Request.Builder().url("https://suggestqueries.google.com/complete/search?client=firefox&q=$enc").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val arr = JSONArray(resp.body?.string().orEmpty()).optJSONArray(1) ?: return@use
                for (i in 0 until minOf(arr.length(), if (query.isExplicitCommand) 6 else 3)) {
                    val s = arr.optString(i).takeIf { it.isNotBlank() } ?: continue
                    out += UniversalSearchItem(
                        id = "google:sug:$s",
                        kind = SearchResultKind.GOOGLE_SUGGESTION,
                        scope = SearchScope.GOOGLE,
                        title = s,
                        subtitle = "Google-Suche",
                        iconKey = "google",
                        baseScore = (if (query.isExplicitCommand) 84.0 else 44.0) - i * 2.0,
                        onPrimaryAction = {
                            onCloseDrawer()
                            PhoneSystemActions.openWebSearch(context, s)
                        },
                    )
                }
            }
        }
        out
    }

    companion object {
        private val http = OkHttpClient.Builder()
            .connectTimeout(1_400, TimeUnit.MILLISECONDS)
            .readTimeout(1_600, TimeUnit.MILLISECONDS)
            .build()
    }
}
