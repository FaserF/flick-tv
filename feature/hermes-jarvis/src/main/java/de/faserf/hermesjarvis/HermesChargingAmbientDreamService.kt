package de.faserf.hermesjarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.OsDateTimeFormat
import de.faserf.hamqtt.LauncherNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Date

/**
 * True-black `#000000` OLED Charging Ambient [DreamService] with low dim brightness (`0.08f`),
 * 60-second burn-in pixel shift, live battery telemetry, and priority pills for Home Assistant,
 * AGY sessions/approvals, Hermes tasks, energy/weather, and active media.
 */
class HermesChargingAmbientDreamService : DreamService() {
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var nowPlayingJob: Job? = null
    private var liveUpdatesJob: Job? = null

    private lateinit var root: FrameLayout
    private lateinit var content: LinearLayout
    private lateinit var clockTv: TextView
    private lateinit var dateTv: TextView
    private lateinit var batteryTv: TextView
    private lateinit var pillsContainer: LinearLayout
    private lateinit var mediaTv: TextView

    private var batteryPct = 0
    private var isCharging = false
    private var chargeSource = ""
    private var receiverRegistered = false
    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            if (level >= 0) batteryPct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            chargeSource = when (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)) {
                BatteryManager.BATTERY_PLUGGED_AC -> "AC"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
                BatteryManager.BATTERY_PLUGGED_DOCK -> "Dock"
                else -> ""
            }
            renderState()
        }
    }

    private val clockAndShiftTick = object : Runnable {
        override fun run() {
            val now = Date()
            clockTv.text = OsDateTimeFormat.formatTime(this@HermesChargingAmbientDreamService, now)
            dateTv.text = OsDateTimeFormat.formatFullDate(this@HermesChargingAmbientDreamService, now)
            applyOledPixelShift()
            renderState()
            val delayMs = (60_000L - (System.currentTimeMillis() % 60_000L)).coerceAtLeast(1_000L)
            handler.postDelayed(this, delayMs)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = true; isFullscreen = true; isScreenBright = false
        window?.attributes = window?.attributes?.apply { screenBrightness = DIM_BRIGHTNESS }
        buildUi(); setContentView(root)
    }

    override fun onDreamingStarted() {
        super.onDreamingStarted()
        if (!receiverRegistered) {
            registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            receiverRegistered = true
        }
        nowPlayingJob?.cancel()
        nowPlayingJob = scope.launch {
            NowPlayingDreamBus.state.collect { renderState() }
        }
        liveUpdatesJob?.cancel()
        liveUpdatesJob = scope.launch {
            LauncherNotificationListenerService.liveUpdates.collect { renderState() }
        }
        handler.removeCallbacks(clockAndShiftTick)
        handler.post(clockAndShiftTick)
    }

    override fun onDreamingStopped() {
        handler.removeCallbacks(clockAndShiftTick)
        nowPlayingJob?.cancel()
        nowPlayingJob = null
        liveUpdatesJob?.cancel()
        liveUpdatesJob = null
        if (receiverRegistered) {
            runCatching { unregisterReceiver(batteryReceiver) }; receiverRegistered = false
        }
        super.onDreamingStopped()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(28), dp(24), dp(28), dp(24))
        }
        clockTv = TextView(this).apply {
            setTextColor(Color.parseColor("#E6FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 68f)
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            gravity = Gravity.CENTER
        }
        dateTv = TextView(this).apply {
            setTextColor(Color.parseColor("#99CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(10))
        }
        batteryTv = TextView(this).apply {
            setTextColor(Color.parseColor("#B334D399"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(18))
        }
        pillsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        mediaTv = TextView(this).apply {
            setTextColor(Color.parseColor("#B3E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(18), 0, 0)
            visibility = View.GONE
        }

        content.addView(clockTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        content.addView(dateTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        content.addView(batteryTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        content.addView(pillsContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        content.addView(mediaTv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(content, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
    }

    private fun renderState() {
        val snap = NowPlayingDreamBus.state.value
        val cfg = EcosystemConfigStore.get(this).current
        val cached = runCatching { HermesTvDreamConfig.loadCachedDreamState(this) }.getOrNull()
        val topLive = LauncherNotificationListenerService.liveUpdates.value.firstOrNull()
        val german = resources.configuration.locales[0]?.language == "de"
        val alarmLabel = runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager
            val ts = am?.nextAlarmClock?.triggerTime ?: 0L
            val now = System.currentTimeMillis()
            if (ts > now && ts - now <= 12 * 3_600_000L) OsDateTimeFormat.formatTime(this, Date(ts)) else ""
        }.getOrDefault("")
        val etaLabel = if (isCharging && android.os.Build.VERSION.SDK_INT >= 28) {
            runCatching {
                val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                val min = (bm?.computeChargeTimeRemaining() ?: -1L) / 60_000L
                if (min > 0) (if (german) "~${min} Min." else "~${min}m") else ""
            }.getOrDefault("")
        } else ""
        val breakingNews = cached?.insights?.firstOrNull { it.category.contains("BREAKING", true) || it.category.contains("EILMELDUNG", true) }?.title.orEmpty()
        val display = ChargingAmbientPriorityBuilder.build(
            ChargingAmbientInput(
                batteryPct = batteryPct,
                isCharging = isCharging,
                chargeSourceLabel = chargeSource,
                chargeEtaLabel = etaLabel,
                nextAlarmLabel = alarmLabel,
                breakingNewsHeadline = breakingNews,
                german = german,
                hermesActiveTasks = cached?.activeAgents ?: 0,
                hermesAlertText = if (cfg.hermesUrl.isBlank()) "" else "",
                haWarningText = cached?.warning.orEmpty(),
                haCriticalCount = if (!cached?.warning.isNullOrBlank()) 1 else 0,
                powerWatts = cached?.powerWatts,
                weatherSummary = cached?.weatherFormatted.orEmpty(),
                mediaTitle = snap?.title.orEmpty(),
                mediaArtist = snap?.artist.orEmpty(),
                activeLiveUpdateTitle = topLive?.title.orEmpty(),
                activeLiveUpdateDetail = topLive?.text.orEmpty(),
                activeLiveUpdateChip = topLive?.shortCriticalText.orEmpty(),
            ),
        )

        batteryTv.text = display.batteryLine
        pillsContainer.removeAllViews()
        if (!display.isMinimalIdle) {
            display.priorityItems.forEach { pill ->
                pillsContainer.addView(createPillView(pill))
            }
        }
        val media = display.mediaLine
        mediaTv.visibility = if (media != null) View.VISIBLE else View.GONE
        mediaTv.text = media.orEmpty()
    }

    private fun createPillView(pill: AmbientPriorityPill): TextView {
        val accent = runCatching { Color.parseColor(pill.accentHex) }.getOrDefault(Color.parseColor("#38BDF8"))
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(Color.parseColor("#14FFFFFF"))
            setStroke(dp(1), Color.argb(120, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        val text = if (pill.detail.isNotBlank()) {
            "${pill.icon} ${pill.label} · ${pill.detail}"
        } else {
            "${pill.icon} ${pill.label}"
        }
        return TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#E6F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = bg
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        }
    }

    private fun applyOledPixelShift() {
        val dx = dp((-8..8).random()).toFloat()
        val dy = dp((-6..6).random()).toFloat()
        content.translationX = dx
        content.translationY = dy
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    private companion object {
        const val DIM_BRIGHTNESS = 0.08f
    }
}
