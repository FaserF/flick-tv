// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortPlaybackMode
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortProviderStatus
import de.faserf.shorts.ShortUrlParser
import de.faserf.shorts.ShortsRemoteVectorClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Hybrid TikTok adapter:
 * 1. Tries configured HA/Oracle companion resolver (`/api/v1/shorts/resolve`) for direct Media3 playback.
 * 2. Tries public TikTok oEmbed / hydration metadata without bypassing CAPTCHAs or challenges.
 * 3. Falls back cleanly to controlled `EMBEDDED_WEBVIEW` or `AUTH_REQUIRED`.
 */
class TikTokShortsAdapter(
    private val sessionVault: EncryptedProviderSessionVault,
    private val remoteClient: ShortsRemoteVectorClient,
    private val mediaHubUrlProvider: () -> String,
    private val mediaHubTokenProvider: () -> String,
    private val httpClient: OkHttpClient = defaultHttpClient,
) : ShortProviderAdapter {
    override val provider: ShortProvider = ShortProvider.TIKTOK
    @Volatile private var lastStatus: String = ""

    override suspend fun fetchFeed(
        seedTopics: List<String>,
        cursor: String,
        anonymousMode: Boolean,
    ): Pair<List<ShortItem>, String> {
        val cookie = if (anonymousMode) "" else sessionVault.getCookieHeader(provider)
        if (cookie.isBlank() && mediaHubUrlProvider().isBlank()) {
            lastStatus = "Optional login or Media Hub companion enables live TikTok feed"
        }
        return emptyList<ShortItem>() to ""
    }

    override suspend fun search(
        query: String,
        cursor: String,
        anonymousMode: Boolean,
    ): Pair<List<ShortItem>, String> {
        val parsed = ShortUrlParser.parse(query)
        if (parsed?.provider == ShortProvider.TIKTOK) {
            return listOfNotNull(resolveByUrlOrId(parsed.canonicalUrl, anonymousMode)) to ""
        }
        return emptyList<ShortItem>() to ""
    }

    override suspend fun resolveByUrlOrId(
        urlOrId: String,
        anonymousMode: Boolean,
    ): ShortItem? = withContext(Dispatchers.IO) {
        val parsed = ShortUrlParser.parse(urlOrId)?.takeIf { it.provider == ShortProvider.TIKTOK } ?: return@withContext null
        val cookie = if (anonymousMode) "" else sessionVault.getCookieHeader(provider)
        val hubUrl = mediaHubUrlProvider().trim()

        // 1. Companion resolver (yt-dlp on HA add-on / Oracle VM).
        if (hubUrl.isNotBlank()) {
            val comp = remoteClient.resolveViaCompanion(hubUrl, mediaHubTokenProvider(), parsed.canonicalUrl, cookie)
            if (comp != null && comp.playbackMode == ShortPlaybackMode.NATIVE_MEDIA3 && comp.streamUrl.isNotBlank()) {
                lastStatus = ""
                return@withContext ShortItem(
                    id = parsed.externalId,
                    provider = ShortProvider.TIKTOK,
                    externalId = parsed.externalId,
                    canonicalUrl = parsed.canonicalUrl,
                    title = comp.title.ifBlank { "TikTok" },
                    creatorId = comp.creatorId,
                    creatorName = comp.creatorName,
                    thumbnailUrl = comp.thumbnailUrl,
                    audioTrackTitle = comp.audioTrackTitle,
                    hashtags = comp.hashtags,
                    durationSec = comp.durationSec,
                    playbackMode = ShortPlaybackMode.NATIVE_MEDIA3,
                    streamUrl = comp.streamUrl,
                    streamHeaders = comp.headers,
                    webFallbackUrl = parsed.canonicalUrl,
                )
            }
            if (comp?.playbackMode == ShortPlaybackMode.AUTH_REQUIRED) {
                lastStatus = comp.reason.ifBlank { "TikTok requested verification or sign-in" }
                return@withContext ShortItem(
                    id = parsed.externalId,
                    provider = ShortProvider.TIKTOK,
                    externalId = parsed.externalId,
                    canonicalUrl = parsed.canonicalUrl,
                    title = "TikTok",
                    playbackMode = ShortPlaybackMode.AUTH_REQUIRED,
                    webFallbackUrl = parsed.canonicalUrl,
                    statusReason = lastStatus,
                )
            }
        }

        // 2. Public oEmbed enrichment + controlled WebView fallback.
        val oembed = runCatching {
            val enc = URLEncoder.encode(parsed.canonicalUrl, "UTF-8")
            val req = Request.Builder()
                .url("https://www.tiktok.com/oembed?url=$enc")
                .header("User-Agent", MOBILE_UA)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                JSONObject(resp.body?.string().orEmpty())
            }
        }.getOrNull()

        val title = oembed?.optString("title").orEmpty().ifBlank { "TikTok" }
        val creator = oembed?.optString("author_name").orEmpty()
        val thumb = oembed?.optString("thumbnail_url").orEmpty()
        val tags = HASHTAG_REGEX.findAll(title).map { it.groupValues[1].lowercase() }.distinct().take(12).toList()

        ShortItem(
            id = parsed.externalId,
            provider = ShortProvider.TIKTOK,
            externalId = parsed.externalId,
            canonicalUrl = parsed.canonicalUrl,
            title = title,
            creatorId = creator.lowercase(),
            creatorName = creator,
            thumbnailUrl = thumb,
            hashtags = tags,
            playbackMode = ShortPlaybackMode.EMBEDDED_WEBVIEW,
            webFallbackUrl = parsed.canonicalUrl,
            statusReason = "Controlled WebView fallback",
        )
    }

    override fun status(anonymousMode: Boolean): ShortProviderStatus {
        val authed = !anonymousMode && sessionVault.isAuthenticated(provider)
        val hasCompanion = mediaHubUrlProvider().isNotBlank()
        return ShortProviderStatus(
            provider = provider,
            authenticated = authed,
            anonymousAvailable = true,
            requiresLoginChallenge = lastStatus.contains("verification", ignoreCase = true) ||
                lastStatus.contains("sign-in", ignoreCase = true),
            companionAvailable = hasCompanion,
            statusMessage = when {
                lastStatus.isNotBlank() -> lastStatus
                authed -> "Signed in (encrypted cookie vault)"
                hasCompanion -> "Anonymous via companion resolver"
                else -> "Anonymous (paste URL or sign in)"
            },
        )
    }

    companion object {
        private val HASHTAG_REGEX = Regex("#([\\p{L}\\p{N}_]{2,36})")
        private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        }
    }
}
