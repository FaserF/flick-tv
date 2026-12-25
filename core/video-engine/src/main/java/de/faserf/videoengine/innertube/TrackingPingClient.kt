// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Clean-room YouTube watch-time and playback-resume pingback client (`videostatsPlaybackUrl`
 * / `videostatsWatchtimeUrl`). Always honors incognito mode and only attaches Bearer auth
 * when signed in.
 */
class TrackingPingClient(
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val accessTokenProvider: () -> String = { "" },
    private val userAgentProvider: () -> String = { DEFAULT_USER_AGENT },
) {
    fun buildWatchTimePingUrl(
        videoId: String,
        trackingBaseUrl: String,
        positionSec: Long,
        startSec: Long = positionSec,
        totalDurationSec: Long = 0L,
        state: String = "playing",
        cpn: String = newCpn(),
    ): String {
        val base = trackingBaseUrl.trim()
        if (base.isEmpty() || videoId.isBlank()) return ""
        val sep = if ('?' in base) '&' else '?'
        val safePos = positionSec.coerceAtLeast(0L)
        val safeStart = startSec.coerceIn(0L, safePos)
        return buildString {
            append(base).append(sep)
            append("docid=").append(enc(videoId))
            append("&cpn=").append(enc(cpn))
            append("&cmt=").append(safePos)
            append("&st=").append(safeStart)
            append("&et=").append(safePos)
            append("&state=").append(enc(state.ifBlank { "playing" }))
            append("&el=detailpage&ver=2")
            if (totalDurationSec > 0L) append("&len=").append(totalDurationSec)
        }
    }

    suspend fun reportWatchTime(
        videoId: String,
        playbackTrackingUrl: String,
        positionSec: Long,
        startSec: Long = positionSec,
        totalDurationSec: Long = 0L,
        state: String = "playing",
        cpn: String = newCpn(),
        incognito: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        if (incognito) return@withContext false
        val pingUrl = buildWatchTimePingUrl(
            videoId = videoId,
            trackingBaseUrl = playbackTrackingUrl,
            positionSec = positionSec,
            startSec = startSec,
            totalDurationSec = totalDurationSec,
            state = state,
            cpn = cpn,
        )
        if (pingUrl.isEmpty()) return@withContext false
        val reqBuilder = Request.Builder()
            .url(pingUrl)
            .header("User-Agent", userAgentProvider().ifBlank { DEFAULT_USER_AGENT })
            .get()
        val token = accessTokenProvider().trim()
        if (token.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer $token")
        }
        runCatching {
            httpClient.newCall(reqBuilder.build()).execute().use { it.isSuccessful }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "Watch-time pingback failed for $videoId: ${err.message}")
        }.getOrDefault(false)
    }

    suspend fun reportPlaybackStart(
        videoId: String,
        playbackTrackingUrl: String,
        totalDurationSec: Long = 0L,
        cpn: String = newCpn(),
        incognito: Boolean = false,
    ): Boolean = reportWatchTime(
        videoId = videoId,
        playbackTrackingUrl = playbackTrackingUrl,
        positionSec = 0L,
        startSec = 0L,
        totalDurationSec = totalDurationSec,
        state = "playing",
        cpn = cpn,
        incognito = incognito,
    )

    private fun enc(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    companion object {
        private const val TAG = "TrackingPingClient"
        private const val DEFAULT_USER_AGENT = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        }

        fun newCpn(): String = UUID.randomUUID().toString().replace("-", "").take(16)
    }
}
