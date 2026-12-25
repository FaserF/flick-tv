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
import java.util.concurrent.TimeUnit

/**
 * Hybrid Instagram Reels adapter:
 * 1. Tries configured HA/Oracle companion resolver (`/api/v1/shorts/resolve`) for native Media3 streams.
 * 2. Tries public web/embed metadata extraction (with optional encrypted session cookies).
 * 3. Falls back honestly to `EMBEDDED_WEBVIEW` or `AUTH_REQUIRED` — ZERO CAPTCHA bypasses.
 */
class InstagramReelsAdapter(
    private val sessionVault: EncryptedProviderSessionVault,
    private val remoteClient: ShortsRemoteVectorClient,
    private val mediaHubUrlProvider: () -> String,
    private val mediaHubTokenProvider: () -> String,
    private val httpClient: OkHttpClient = defaultHttpClient,
) : ShortProviderAdapter {
    override val provider: ShortProvider = ShortProvider.INSTAGRAM
    @Volatile private var lastChallengeMessage: String = ""

    override suspend fun fetchFeed(
        seedTopics: List<String>,
        cursor: String,
        anonymousMode: Boolean,
    ): Pair<List<ShortItem>, String> {
        val cookie = if (anonymousMode) "" else sessionVault.getCookieHeader(provider)
        if (cookie.isBlank() && mediaHubUrlProvider().isBlank()) {
            lastChallengeMessage = "Optional login or Media Hub companion enables live Reels feed"
            return emptyList<ShortItem>() to ""
        }
        return emptyList<ShortItem>() to ""
    }

    override suspend fun search(
        query: String,
        cursor: String,
        anonymousMode: Boolean,
    ): Pair<List<ShortItem>, String> {
        val parsed = ShortUrlParser.parse(query)
        if (parsed?.provider == ShortProvider.INSTAGRAM) {
            return listOfNotNull(resolveByUrlOrId(parsed.canonicalUrl, anonymousMode)) to ""
        }
        return emptyList<ShortItem>() to ""
    }

    override suspend fun resolveByUrlOrId(
        urlOrId: String,
        anonymousMode: Boolean,
    ): ShortItem? = withContext(Dispatchers.IO) {
        val parsed = ShortUrlParser.parse(urlOrId)?.takeIf { it.provider == ShortProvider.INSTAGRAM }
        val code = parsed?.externalId ?: urlOrId.trim().takeIf { CODE_REGEX.matches(it) } ?: return@withContext null
        val canonical = parsed?.canonicalUrl ?: "https://www.instagram.com/reel/$code/"
        val cookie = if (anonymousMode) "" else sessionVault.getCookieHeader(provider)

        // 1. Companion server resolver (yt-dlp on HA add-on / Oracle VM) if configured.
        val hubUrl = mediaHubUrlProvider().trim()
        if (hubUrl.isNotBlank()) {
            val comp = remoteClient.resolveViaCompanion(hubUrl, mediaHubTokenProvider(), canonical, cookie)
            if (comp != null && comp.playbackMode == ShortPlaybackMode.NATIVE_MEDIA3 && comp.streamUrl.isNotBlank()) {
                lastChallengeMessage = ""
                return@withContext ShortItem(
                    id = code,
                    provider = ShortProvider.INSTAGRAM,
                    externalId = code,
                    canonicalUrl = canonical,
                    title = comp.title.ifBlank { "Instagram Reel" },
                    creatorId = comp.creatorId,
                    creatorName = comp.creatorName,
                    thumbnailUrl = comp.thumbnailUrl,
                    audioTrackTitle = comp.audioTrackTitle,
                    hashtags = comp.hashtags,
                    durationSec = comp.durationSec,
                    playbackMode = ShortPlaybackMode.NATIVE_MEDIA3,
                    streamUrl = comp.streamUrl,
                    streamHeaders = comp.headers,
                    webFallbackUrl = "${canonical}embed/",
                )
            }
            if (comp?.playbackMode == ShortPlaybackMode.AUTH_REQUIRED) {
                lastChallengeMessage = comp.reason.ifBlank { "Instagram requested sign-in" }
                return@withContext ShortItem(
                    id = code,
                    provider = ShortProvider.INSTAGRAM,
                    externalId = code,
                    canonicalUrl = canonical,
                    title = "Instagram Reel",
                    playbackMode = ShortPlaybackMode.AUTH_REQUIRED,
                    webFallbackUrl = "${canonical}embed/",
                    statusReason = lastChallengeMessage,
                )
            }
        }

        // 2. Direct embed HTML inspection (publicly accessible metadata only, no challenge bypass).
        val embedUrl = "${canonical}embed/"
        val directMp4 = runCatching {
            val req = Request.Builder()
                .url(embedUrl)
                .header("User-Agent", MOBILE_UA)
                .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val html = resp.body?.string().orEmpty()
                VIDEO_URL_REGEX.find(html)?.groupValues?.getOrNull(1)
                    ?.replace("\\u0026", "&")
                    ?.replace("\\/", "/")
                    .orEmpty()
            }
        }.getOrDefault("")

        if (directMp4.startsWith("https://")) {
            lastChallengeMessage = ""
            ShortItem(
                id = code,
                provider = ShortProvider.INSTAGRAM,
                externalId = code,
                canonicalUrl = canonical,
                title = "Instagram Reel",
                playbackMode = ShortPlaybackMode.NATIVE_MEDIA3,
                streamUrl = directMp4,
                streamHeaders = mapOf("User-Agent" to MOBILE_UA, "Referer" to "https://www.instagram.com/"),
                webFallbackUrl = embedUrl,
            )
        } else {
            lastChallengeMessage = if (cookie.isBlank()) "Login optional — playing via controlled WebView" else "Controlled WebView fallback"
            ShortItem(
                id = code,
                provider = ShortProvider.INSTAGRAM,
                externalId = code,
                canonicalUrl = canonical,
                title = "Instagram Reel",
                playbackMode = ShortPlaybackMode.EMBEDDED_WEBVIEW,
                webFallbackUrl = embedUrl,
                statusReason = lastChallengeMessage,
            )
        }
    }

    override fun status(anonymousMode: Boolean): ShortProviderStatus {
        val authed = !anonymousMode && sessionVault.isAuthenticated(provider)
        val hasCompanion = mediaHubUrlProvider().isNotBlank()
        return ShortProviderStatus(
            provider = provider,
            authenticated = authed,
            anonymousAvailable = true,
            requiresLoginChallenge = lastChallengeMessage.contains("sign-in", ignoreCase = true),
            companionAvailable = hasCompanion,
            statusMessage = when {
                lastChallengeMessage.isNotBlank() -> lastChallengeMessage
                authed -> "Signed in (encrypted cookie vault)"
                hasCompanion -> "Anonymous via companion resolver"
                else -> "Anonymous (paste URL or sign in)"
            },
        )
    }

    companion object {
        private val CODE_REGEX = Regex("^[A-Za-z0-9_-]{5,32}$")
        private val VIDEO_URL_REGEX = Regex("\"video_url\"\\s*:\\s*\"(https:[^\"\\\\]+(?:\\\\.[^\"\\\\]*)*)\"")
        private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        }
    }
}
