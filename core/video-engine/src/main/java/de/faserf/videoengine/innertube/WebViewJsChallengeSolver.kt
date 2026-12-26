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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Clean-room headless Android WebView JS challenge solver powered by `androidx.webkit`
 * (zero `libj2v8.so`, 16 KB ELF page-size compliant).
 *
 * Solves YouTube `signatureCipher` (`s` + `sp` + `url`) AND throttling `n` query parameters
 * inside a sandboxed offline WebView (network loading disabled), with automatic pure-JVM
 * [RegexNTransformSolver] fallback when WebView is unavailable or JS execution fails.
 */
class WebViewJsChallengeSolver(
    context: Context,
    private val fallback: RegexNTransformSolver = RegexNTransformSolver(),
    private val cacheTtlMs: Long = RegexNTransformSolver.DEFAULT_CACHE_TTL_MS,
) : JsChallengeSolver {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var webView: WebView? = null
    private var loadedScriptUrl: String = ""
    private var loadedAtMs: Long = 0L

    override suspend fun decipherSignature(signature: String, playerJsUrl: String): String? {
        if (signature.isBlank()) return null
        val script = fetchScript(playerJsUrl)
        if (!script.isNullOrBlank()) {
            val safeSig = JSONObject.quote(signature)
            val discoveredFn = JsChallengeSolver.extractSigFunctionName(script)
            val invocation = buildInvokerExpression(
                hookName = "window.__ytSigDecipher",
                discoveredExpr = discoveredFn,
                argLiteral = safeSig,
            )
            evalInWebView(playerJsUrl, script, invocation)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return fallback.decipherSignature(signature, playerJsUrl)
    }

    override suspend fun transformNParam(n: String, playerJsUrl: String): String? {
        if (n.isBlank()) return null
        val script = fetchScript(playerJsUrl)
        if (!script.isNullOrBlank()) {
            val safeN = JSONObject.quote(n)
            val discoveredFn = JsChallengeSolver.extractNFunctionName(script)
            val invocation = buildInvokerExpression(
                hookName = "window.__ytNTransform",
                discoveredExpr = discoveredFn,
                argLiteral = safeN,
            )
            evalInWebView(playerJsUrl, script, invocation)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return fallback.transformNParam(n, playerJsUrl)
    }

    suspend fun extractSignatureTimestamp(playerJsUrl: String): Int? =
        fallback.extractSignatureTimestamp(playerJsUrl)

    private suspend fun fetchScript(playerJsUrl: String): String? =
        if (playerJsUrl.isBlank()) null else fallback.fetchScriptIfAvailable(playerJsUrl)

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun evalInWebView(scriptUrl: String, scriptBody: String, expression: String): String? =
        withContext(Dispatchers.Main.immediate) {
            runCatching {
                val hasWebMsg = WebViewFeature.isFeatureSupported(WebViewFeature.CREATE_WEB_MESSAGE_CHANNEL)
                if (!hasWebMsg) return@withContext null
                val wv = webView ?: WebView(appContext).apply {
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.blockNetworkLoads = true
                }.also { webView = it }
                val now = System.currentTimeMillis()
                if (loadedScriptUrl != scriptUrl || now - loadedAtMs >= cacheTtlMs) {
                    val exportShim = "(function(){try{if(typeof _yt_player==='object'&&_yt_player){window._yt_player=_yt_player;}}catch(e){}})();"
                    evaluate(wv, scriptBody + "\n" + exportShim)
                    loadedScriptUrl = scriptUrl
                    loadedAtMs = now
                }
                evaluate(wv, expression)
            }.onFailure { err ->
                FaserfLogger.w(TAG, "WebView JS challenge eval failed; using regex fallback: ${err.message}", err)
            }.getOrNull()
        }

    private suspend fun evaluate(wv: WebView, script: String): String? =
        withTimeoutOrNull(4_000L) {
            suspendCancellableCoroutine { cont ->
                wv.evaluateJavascript(script) { raw ->
                    val unquoted = raw?.takeIf { it != "null" && it != "undefined" }?.let {
                        runCatching { JSONObject("{\"v\":$it}").optString("v") }.getOrDefault(it.trim('"'))
                    }
                    if (cont.isActive) cont.resume(unquoted)
                }
            }
        }

    override fun close() {
        mainHandler.post {
            runCatching {
                webView?.stopLoading()
                webView?.destroy()
            }.onFailure { err ->
                FaserfLogger.d(TAG, "WebView cleanup error: ${err.message}")
            }
            webView = null
            loadedScriptUrl = ""
        }
    }

    companion object {
        private const val TAG = "WebViewJsChallengeSolver"
        private val SAFE_IDENT = Regex("""^[A-Za-z_$][A-Za-z0-9_$]*(?:\[\d+\])?$""")

        internal fun buildInvokerExpression(hookName: String, discoveredExpr: String?, argLiteral: String): String {
            val safeDiscovered = discoveredExpr?.takeIf { SAFE_IDENT.matches(it) }
            val fallbackClause = if (safeDiscovered != null) {
                "if (typeof $safeDiscovered === 'function') return String($safeDiscovered($argLiteral));"
            } else {
                ""
            }
            return """
                (function() {
                    try {
                        if (typeof $hookName === 'function') return String($hookName($argLiteral));
                        $fallbackClause
                    } catch (e) {}
                    return null;
                })();
            """.trimIndent()
        }
    }
}
