// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import de.faserf.videobridge.innertube.InnerTubeSessionState
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Compatibility facade over [PoTokenMinter] managing `visitorData` and
 * `serviceIntegrityDimensions.poToken` caching and `bgutil` sidecar fallback.
 */
class WebPoTokenProvider(
    sessionState: InnerTubeSessionState = InnerTubeSessionState(),
    httpClient: OkHttpClient = defaultHttpClient,
    poTokenEndpointProvider: () -> String = { "" },
    bearerTokenProvider: () -> String = { "" },
    poTokenTtlSec: Long = PoTokenMinter.DEFAULT_PO_TOKEN_TTL_SEC,
    clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    botGuardMinter: BotGuardMinter? = null,
) {
    val minter: PoTokenMinter = PoTokenMinter(
        sessionState = sessionState,
        botGuardMinter = botGuardMinter,
        httpClient = httpClient,
        poTokenEndpointProvider = poTokenEndpointProvider,
        bearerTokenProvider = bearerTokenProvider,
        poTokenTtlSec = poTokenTtlSec,
        clockEpochSec = clockEpochSec,
    )

    fun currentVisitorData(): String = minter.currentVisitorData()
    fun currentSignatureTimestamp(): Int? = minter.currentSignatureTimestamp()
    fun currentPoToken(videoId: String = ""): String = minter.currentPoToken(videoId)
    fun recordVisitorData(visitorData: String?) = minter.recordVisitorData(visitorData)
    fun recordSignatureTimestamp(sts: Int?) = minter.recordSignatureTimestamp(sts)

    fun seedPoToken(
        poToken: String,
        visitorData: String = "",
        ttlSec: Long = PoTokenMinter.DEFAULT_PO_TOKEN_TTL_SEC,
        videoId: String = "",
    ) = minter.seedPoToken(poToken = poToken, visitorData = visitorData, ttlSec = ttlSec, videoId = videoId)

    suspend fun getPoToken(videoId: String = "", forceRefresh: Boolean = false): PoTokenBundle? =
        minter.getPoToken(videoId = videoId, forceRefresh = forceRefresh)

    fun clearCache() = minter.clearCache()

    companion object {
        const val DEFAULT_PO_TOKEN_TTL_SEC: Long = PoTokenMinter.DEFAULT_PO_TOKEN_TTL_SEC
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        }
    }
}
