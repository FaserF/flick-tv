// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Extended AccessibilityService RPC helpers: swipe, scroll, compact UI tree introspection,
 * node selector actions, and zero-prompt API 30+ screenshot fallback (blocked on sensitive apps).
 */
object AccessibilityRpcHelper {
    private val screenshotExecutor = Executors.newSingleThreadExecutor()

    fun performSwipePct(
        svc: LauncherAccessibilityService,
        x1Pct: Double,
        y1Pct: Double,
        x2Pct: Double,
        y2Pct: Double,
        durationMs: Long = 260L,
    ): Boolean {
        if (svc.isProtectedForeground()) return false
        val dm = svc.resources.displayMetrics
        val path = Path().apply {
            moveTo((x1Pct.coerceIn(0.0, 1.0) * dm.widthPixels).toFloat(), (y1Pct.coerceIn(0.0, 1.0) * dm.heightPixels).toFloat())
            lineTo((x2Pct.coerceIn(0.0, 1.0) * dm.widthPixels).toFloat(), (y2Pct.coerceIn(0.0, 1.0) * dm.heightPixels).toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(60L, 1200L))
        return svc.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun performScroll(svc: LauncherAccessibilityService, direction: String): Boolean {
        return when (direction.lowercase()) {
            "up" -> performSwipePct(svc, 0.5, 0.3, 0.5, 0.78, 220L)
            "down" -> performSwipePct(svc, 0.5, 0.78, 0.5, 0.3, 220L)
            "left" -> performSwipePct(svc, 0.25, 0.5, 0.8, 0.5, 220L)
            "right" -> performSwipePct(svc, 0.8, 0.5, 0.25, 0.5, 220L)
            else -> performSwipePct(svc, 0.5, 0.75, 0.5, 0.3, 220L)
        }
    }

    fun dumpCompactUiTree(svc: LauncherAccessibilityService, maxNodes: Int = 80): JSONObject {
        val result = JSONObject()
            .put("untrusted_content", true)
            .put("foreground_package", LauncherAccessibilityService.foregroundPackage)
        if (svc.isProtectedForeground()) {
            return result.put("protected", true).put("nodes", JSONArray())
        }
        val nodes = JSONArray()
        val root = svc.rootInActiveWindow ?: return result.put("nodes", nodes)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var idx = 0
        while (queue.isNotEmpty() && nodes.length() < maxNodes) {
            val node = queue.removeFirst()
            val text = node.text?.toString().orEmpty().trim()
            val desc = node.contentDescription?.toString().orEmpty().trim()
            val resId = node.viewIdResourceName.orEmpty()
            if (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                nodes.put(
                    JSONObject()
                        .put("node_id", "node_$idx")
                        .put("text", text.take(120))
                        .put("desc", desc.take(120))
                        .put("res_id", resId)
                        .put("bounds", "${rect.left},${rect.top},${rect.right},${rect.bottom}")
                        .put("clickable", node.isClickable)
                        .put("editable", node.isEditable),
                )
            }
            idx++
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return result.put("protected", false).put("nodes", nodes)
    }

    fun actOnNode(
        svc: LauncherAccessibilityService,
        selectorKey: String,
        selectorValue: String,
        action: String,
        text: String = "",
    ): Boolean {
        if (svc.isProtectedForeground() || selectorValue.isBlank()) return false
        val root = svc.rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val candidate = when (selectorKey.lowercase()) {
                "res_id" -> node.viewIdResourceName.orEmpty()
                "desc" -> node.contentDescription?.toString().orEmpty()
                else -> node.text?.toString().orEmpty()
            }
            if (candidate.contains(selectorValue, ignoreCase = true)) {
                return when (action.lowercase()) {
                    "type", "set_text" -> {
                        val args = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                        }
                        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    }
                    "long_click" -> node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
                    else -> {
                        var target: AccessibilityNodeInfo? = node
                        while (target != null && !target.isClickable) target = target.parent
                        (target ?: node).performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    suspend fun captureScreenshotWebp(
        svc: LauncherAccessibilityService,
        quality: Int = 62,
        maxWidth: Int = 720,
    ): ByteArray? {
        if (svc.isProtectedForeground() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            svc.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        val bytes = runCatching {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            screenshot.hardwareBuffer.close()
                            if (hw == null) return@runCatching null
                            val sw = hw.copy(Bitmap.Config.ARGB_8888, false)
                            hw.recycle()
                            val scaled = if (sw.width > maxWidth) {
                                val h = (sw.height.toLong() * maxWidth / sw.width).toInt().coerceAtLeast(1)
                                Bitmap.createScaledBitmap(sw, maxWidth, h, true).also {
                                    if (it !== sw) sw.recycle()
                                }
                            } else {
                                sw
                            }
                            val out = ByteArrayOutputStream()
                            val fmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                Bitmap.CompressFormat.WEBP_LOSSY
                            } else {
                                @Suppress("DEPRECATION")
                                Bitmap.CompressFormat.WEBP
                            }
                            scaled.compress(fmt, quality.coerceIn(25, 90), out)
                            scaled.recycle()
                            out.toByteArray()
                        }.getOrNull()
                        if (cont.isActive) cont.resume(bytes)
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                },
            )
        }
    }
}
