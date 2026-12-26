// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videoengine.innertube

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebViewFeature
import de.faserf.common.FaserfLogger
import de.faserf.videobridge.innertube.InnerTubeSessionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.Closeable
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class PoTokenBundle(
    val poToken: String,
    val visitorData: String,
    val expiresAtEpochSec: Long,
    val signatureTimestamp: Int? = null,
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        expiresAtEpochSec > 0L && nowEpochSec >= expiresAtEpochSec

    fun toServiceIntegrityJson(): JSONObject = JSONObject().put("poToken", poToken)
}

/** On-device BotGuard Proof-of-Origin token minter (e.g., headless WebView). */
interface BotGuardMinter : Closeable {
    suspend fun mint(contentBinding: String, visitorData: String = ""): String?
    override fun close() = Unit
}

/**
 * Clean-room on-device WebView BotGuard minter using `androidx.webkit` (zero `libj2v8.so`).
 * Invokes an injected/cached BotGuard mint hook inside a sandboxed WebView and degrades
 * cleanly to `null` on headless/JVM targets so callers fall back to `bgutil` / Media Hub.
 */
class WebViewBotGuardMinter(
    context: Context,
    private val mintBootstrapJsProvider: () -> String = { "" },
) : BotGuardMinter {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var bootstrapped = false

    @SuppressLint("SetJavaScriptEnabled")
    override suspend fun mint(contentBinding: String, visitorData: String): String? {
        if (contentBinding.isBlank()) return null
        val bootstrapJs = mintBootstrapJsProvider().trim()
        if (bootstrapJs.isEmpty()) return null
        return withContext(Dispatchers.Main.immediate) {
            runCatching {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.CREATE_WEB_MESSAGE_CHANNEL)) {
                    return@withContext null
                }
                val wv = webView ?: WebView(appContext).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.blockNetworkLoads = true
                }.also { webView = it }
                if (!bootstrapped) {
                    evalJs(wv, bootstrapJs)
                    bootstrapped = true
                }
                val bindingLiteral = JSONObject.quote(contentBinding)
                val visitorLiteral = JSONObject.quote(visitorData)
                val expr = "(function(){try{return typeof window.__bgMint==='function'?String(window.__bgMint($bindingLiteral,$visitorLiteral)):null;}catch(e){return null;}})();"
                evalJs(wv, expr)?.takeIf { it.isNotBlank() }
            }.onFailure { err ->
                FaserfLogger.d(TAG, "On-device WebView BotGuard mint unavailable: ${err.message}")
            }.getOrNull()
        }
    }

    private suspend fun evalJs(wv: WebView, script: String): String? =
        suspendCancellableCoroutine { cont ->
            wv.evaluateJavascript(script) { raw ->
                val clean = raw?.takeIf { it != "null" && it != "undefined" }?.let {
                    runCatching { JSONObject("{\"v\":$it}").optString("v") }.getOrDefault(it.trim('"'))
                }
                if (cont.isActive) cont.resume(clean)
            }
        }

    override fun close() {
        mainHandler.post {
            runCatching {
                webView?.stopLoading()
                webView?.destroy()
            }.onFailure { err ->
                FaserfLogger.d(TAG, "WebViewBotGuardMinter cleanup error: ${err.message}")
            }
            webView = null
            bootstrapped = false
        }
    }

    companion object {
        private const val TAG = "WebViewBotGuardMinter"
    }
}

/**
 * Clean-room PoToken + `visitorData` + `signatureTimestamp` cache and minter.
 *
 * Resolution order:
 * 1. Fresh in-memory per-video or global TTL cache
 * 2. On-device [BotGuardMinter] (e.g., [WebViewBotGuardMinter])
 * 3. Optional Media Hub / `bgutil` HTTP endpoint fallback (`serviceIntegrityDimensions.poToken`)
 * 4. Persisted [InnerTubeSessionState] fallback
 */
class PoTokenMinter(
    private val sessionState: InnerTubeSessionState = InnerTubeSessionState(),
    private val botGuardMinter: BotGuardMinter? = null,
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val poTokenEndpointProvider: () -> String = { "" },
    private val bearerTokenProvider: () -> String = { "" },
    private val poTokenTtlSec: Long = DEFAULT_PO_TOKEN_TTL_SEC,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
) : Closeable {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val cacheLock = Any()
    private var cachedGlobal: PoTokenBundle? = null
    private val cachedByVideo = object : LinkedHashMap<String, PoTokenBundle>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PoTokenBundle>?): Boolean =
            size > MAX_CACHED_VIDEOS
    }

    @Volatile
    private var cachedSignatureTimestamp: Int? = null

    fun currentVisitorData(): String = sessionState.current().visitorData.orEmpty()

    fun currentSignatureTimestamp(): Int? = cachedSignatureTimestamp

    fun recordSignatureTimestamp(sts: Int?) {
        if (sts != null && sts > 0) cachedSignatureTimestamp = sts
    }

    fun updateSignatureTimestampFromJs(playerJs: String): Int? {
        val extracted = JsChallengeSolver.extractSignatureTimestamp(playerJs)
        if (extracted != null) cachedSignatureTimestamp = extracted
        return extracted
    }

    fun currentPoToken(videoId: String = ""): String {
        val now = clockEpochSec()
        synchronized(cacheLock) {
            if (videoId.isNotBlank()) {
                cachedByVideo[videoId]?.takeIf { !it.isExpired(now) }?.let { return it.poToken }
            }
            cachedGlobal?.takeIf { !it.isExpired(now) }?.let { return it.poToken }
        }
        return sessionState.current().poToken.orEmpty()
    }

    fun recordVisitorData(visitorData: String?) {
        val clean = visitorData?.trim().orEmpty()
        if (clean.isEmpty()) return
        sessionState.updateVisitorData(clean)
    }

    fun seedPoToken(
        poToken: String,
        visitorData: String = "",
        ttlSec: Long = poTokenTtlSec,
        videoId: String = "",
        signatureTimestamp: Int? = cachedSignatureTimestamp,
    ) {
        val cleanToken = poToken.trim()
        if (cleanToken.isEmpty()) return
        val cleanVisitor = visitorData.trim().ifBlank { currentVisitorData() }
        if (cleanVisitor.isNotEmpty()) sessionState.updateVisitorData(cleanVisitor)
        if (signatureTimestamp != null && signatureTimestamp > 0) cachedSignatureTimestamp = signatureTimestamp
        sessionState.updatePoToken(cleanToken)
        val bundle = PoTokenBundle(
            poToken = cleanToken,
            visitorData = cleanVisitor,
            expiresAtEpochSec = clockEpochSec() + ttlSec.coerceAtLeast(60L),
            signatureTimestamp = signatureTimestamp ?: cachedSignatureTimestamp,
        )
        synchronized(cacheLock) {
            if (videoId.isNotBlank()) {
                cachedByVideo[videoId] = bundle
            } else {
                cachedGlobal = bundle
            }
        }
    }

    suspend fun getPoToken(videoId: String = "", forceRefresh: Boolean = false): PoTokenBundle? {
        val now = clockEpochSec()
        if (!forceRefresh) {
            synchronized(cacheLock) {
                if (videoId.isNotBlank()) {
                    cachedByVideo[videoId]?.takeIf { !it.isExpired(now) }?.let { return it }
                }
                cachedGlobal?.takeIf { !it.isExpired(now) }?.let { return it }
            }
        }

        val binding = videoId.ifBlank { currentVisitorData() }
        val minted = botGuardMinter?.let { minter ->
            runCatching { minter.mint(binding, currentVisitorData()) }
                .onFailure { err -> FaserfLogger.d(TAG, "BotGuard mint failed: ${err.message}") }
                .getOrNull()
        }?.trim().orEmpty()
        if (minted.isNotEmpty()) {
            seedPoToken(poToken = minted, visitorData = currentVisitorData(), ttlSec = poTokenTtlSec, videoId = videoId)
            return PoTokenBundle(minted, currentVisitorData(), now + poTokenTtlSec, cachedSignatureTimestamp)
        }

        val endpoint = poTokenEndpointProvider().trim()
        if (endpoint.isNotBlank()) {
            fetchFromBgutilEndpoint(endpoint, videoId)?.let { return it }
        }

        val state = sessionState.current()
        val token = state.poToken.orEmpty()
        return if (token.isNotBlank()) {
            PoTokenBundle(token, state.visitorData.orEmpty(), now + poTokenTtlSec, cachedSignatureTimestamp)
        } else {
            null
        }
    }

    private suspend fun fetchFromBgutilEndpoint(endpoint: String, videoId: String): PoTokenBundle? =
        withContext(Dispatchers.IO) {
            val bodyJson = JSONObject().apply {
                val contentBinding = videoId.ifBlank { currentVisitorData() }
                if (contentBinding.isNotBlank()) put("content_binding", contentBinding)
                if (videoId.isNotBlank()) put("video_id", videoId)
            }
            val reqBuilder = Request.Builder()
                .url(endpoint)
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
            val bearer = bearerTokenProvider().trim()
            if (bearer.isNotBlank()) {
                reqBuilder.header("Authorization", "Bearer $bearer")
            }
            runCatching {
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        FaserfLogger.d(TAG, "PoToken bgutil/sidecar HTTP ${resp.code} from $endpoint")
                        return@withContext null
                    }
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val poToken = obj.optString("poToken")
                        .ifBlank { obj.optString("po_token") }
                        .trim()
                    if (poToken.isEmpty()) return@withContext null
                    val visitor = obj.optString("visitorData")
                        .ifBlank { obj.optString("visitor_data") }
                        .ifBlank { currentVisitorData() }
                        .trim()
                    val sts = obj.optInt("signatureTimestamp", obj.optInt("signature_timestamp", 0))
                        .takeIf { it > 0 } ?: cachedSignatureTimestamp
                    val ttl = obj.optLong("expiresIn", obj.optLong("expires_in", poTokenTtlSec))
                        .coerceAtLeast(60L)
                    seedPoToken(
                        poToken = poToken,
                        visitorData = visitor,
                        ttlSec = ttl,
                        videoId = videoId,
                        signatureTimestamp = sts,
                    )
                    PoTokenBundle(poToken, visitor, clockEpochSec() + ttl, sts)
                }
            }.onFailure { err ->
                FaserfLogger.w(TAG, "PoToken fetch failed from $endpoint: ${err.message}", err)
            }.getOrNull()
        }

    fun clearCache() {
        synchronized(cacheLock) {
            cachedGlobal = null
            cachedByVideo.clear()
        }
        cachedSignatureTimestamp = null
        sessionState.updatePoToken(null)
    }

    override fun close() {
        botGuardMinter?.close()
    }

    companion object {
        private const val TAG = "PoTokenMinter"
        private const val MAX_CACHED_VIDEOS = 64
        const val DEFAULT_PO_TOKEN_TTL_SEC: Long = 6L * 60L * 60L
        private val defaultHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(4, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
        }
    }
}
