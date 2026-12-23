package de.faserf.hamqtt

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Dual Notification Engine:
 * 1) Renders rich floating overlay over any running app via SYSTEM_ALERT_WINDOW
 *    (supports snapshot/MJPEG preview, position, duration, and interactive action buttons).
 * 2) Simultaneously posts into the native Android TV Notification Center (NotificationManager).
 */
class DualNotificationEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onActionCallback: (noticeId: String, actionId: String) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val http = de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000)
    private var activeOverlay: View? = null
    private var activeOverlayId: String = ""
    private var dismissRunnable: Runnable? = null

    init {
        ensureChannels()
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERTS, "Home Assistant Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Rich notifications and camera alerts synced from Home Assistant"
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_UPDATES, "System & App Updates", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }

    fun dispatch(payload: JSONObject) {
        val dismissId = payload.optString("dismiss_id").trim()
        if (dismissId.isNotBlank()) {
            dismissById(dismissId)
            if (payload.optString("title").isBlank() && payload.optString("message").isBlank()) return
        }
        val id = payload.optString("id").ifBlank { "notice_${System.currentTimeMillis()}" }
        val title = payload.optString("title", "Home Assistant")
        val message = payload.optString("message", "")
        val badge = payload.optString("badge").ifBlank { payload.optString("source_label") }.trim()
        val accentHex = payload.optString("accent_hex", "#38BDF8").trim()
        val durationMs = (payload.optInt("duration_s", 8).coerceIn(2, 60)) * 1000L
        val position = payload.optString("position", "top_end")
        val mediaUrl = payload.optString("media_url").trim()
        val postSystem = payload.optBoolean("post_system_notification", true)
        val actions = parseActions(payload.optJSONArray("actions"))

        if (postSystem) {
            postSystemNotification(id, title, message, badge, payload.optString("channel", CHANNEL_ALERTS))
        }
        if (Settings.canDrawOverlays(context)) {
            showOverlay(id, title, message, badge, accentHex, mediaUrl, position, durationMs, actions)
        }
    }

    fun dismissById(noticeId: String) {
        if (noticeId.isBlank()) return
        runCatching { nm.cancel(noticeId.hashCode()) }
        mainHandler.post {
            if (activeOverlayId == noticeId) dismissOverlay()
        }
    }

    private fun parseAccentColor(hex: String): Int =
        runCatching { Color.parseColor(hex) }.getOrDefault(Color.parseColor("#38BDF8"))

    private fun postSystemNotification(noticeId: String, title: String, message: String, badge: String, channel: String) {
        val ch = if (channel == CHANNEL_UPDATES) CHANNEL_UPDATES else CHANNEL_ALERTS
        val fullTitle = if (badge.isNotBlank()) "[$badge] $title" else title
        val notif = NotificationCompat.Builder(context, ch)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(fullTitle)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        nm.notify(noticeId.hashCode(), notif)
    }

    private fun showOverlay(
        id: String,
        title: String,
        message: String,
        badge: String,
        accentHex: String,
        mediaUrl: String,
        position: String,
        durationMs: Long,
        actions: List<Pair<String, String>>,
    ) {
        val accentColor = parseAccentColor(accentHex)
        val borderColor = Color.argb(170, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
        mainHandler.post {
            dismissOverlay()
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(28, 22, 28, 22)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#EB0B1220"))
                    cornerRadius = 24f
                    setStroke(3, borderColor)
                }
            }
            if (badge.isNotBlank()) {
                val badgeView = TextView(context).apply {
                    text = badge.uppercase()
                    setTextColor(accentColor)
                    textSize = 11f
                    setPadding(16, 4, 16, 4)
                    background = GradientDrawable().apply {
                        setColor(Color.argb(46, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                        cornerRadius = 99f
                    }
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = 8 }
                }
                card.addView(badgeView)
            }
            val titleView = TextView(context).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = 18f
            }
            val bodyView = TextView(context).apply {
                text = message
                setTextColor(Color.parseColor("#CBD5E1"))
                textSize = 14f
                setPadding(0, 6, 0, 0)
            }
            card.addView(titleView)
            if (message.isNotBlank()) card.addView(bodyView)

            if (mediaUrl.isNotBlank() && (mediaUrl.startsWith("http://") || mediaUrl.startsWith("https://"))) {
                val img = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(420, 236).apply { topMargin = 14 }
                }
                card.addView(img)
                loadSnapshotInto(mediaUrl, img)
            }

            if (actions.isNotEmpty()) {
                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { topMargin = 14 }
                }
                actions.take(3).forEach { (actionId, label) ->
                    val btn = Button(context).apply {
                        text = label
                        isFocusable = true
                        isAllCaps = false
                        setTextColor(Color.WHITE)
                        setPadding(26, 8, 26, 8)
                        background = GradientDrawable().apply {
                            setColor(Color.argb(64, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                            cornerRadius = 99f
                            setStroke(2, borderColor)
                        }
                        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 12 }
                        setOnClickListener {
                            onActionCallback(id, actionId)
                            dismissOverlay()
                        }
                    }
                    btnRow.addView(btn)
                }
                card.addView(btnRow)
            }

            val gravity = when (position.lowercase()) {
                "top_start" -> Gravity.TOP or Gravity.START
                "bottom_end" -> Gravity.BOTTOM or Gravity.END
                "bottom_start" -> Gravity.BOTTOM or Gravity.START
                "center" -> Gravity.CENTER
                else -> Gravity.TOP or Gravity.END
            }
            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }
            val flags = if (actions.isNotEmpty()) {
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                flags,
                PixelFormat.TRANSLUCENT,
            ).apply {
                this.gravity = gravity
                x = 40
                y = 40
            }
            runCatching {
                wm.addView(card, lp)
                activeOverlay = card
                activeOverlayId = id
                dismissRunnable = Runnable { dismissOverlay() }.also { mainHandler.postDelayed(it, durationMs) }
            }
        }
    }

    private fun loadSnapshotInto(url: String, target: ImageView) {
        scope.launch(Dispatchers.IO) {
            val bmp: Bitmap? = runCatching {
                http.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body?.bytes() ?: return@use null
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }
            }.getOrNull()
            if (bmp != null) {
                withContext(Dispatchers.Main) { target.setImageBitmap(bmp) }
            }
        }
    }

    private fun parseActions(arr: JSONArray?): List<Pair<String, String>> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { obj.optString("action") }
                val label = obj.optString("label").ifBlank { obj.optString("title").ifBlank { id } }
                if (id.isNotBlank()) add(id to label)
            }
        }
    }

    fun dismissOverlay() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        activeOverlay?.let { view ->
            runCatching { wm.removeViewImmediate(view) }
        }
        activeOverlay = null
        activeOverlayId = ""
    }

    companion object {
        const val CHANNEL_ALERTS = "faserf_ha_alerts"
        const val CHANNEL_UPDATES = "faserf_ha_updates"
    }
}
