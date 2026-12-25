// SPDX-License-Identifier: MIT
package app.flick.tv.phone.smartspace

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import androidx.core.content.ContextCompat
import de.faserf.common.OsDateTimeFormat
import de.faserf.hamqtt.LiveUpdateNotification
import java.util.Date
import java.util.Locale

data class BtDeviceStatus(
    val name: String,
    val batteryPct: Int = -1,
)

data class PackageDeliveryStatus(
    val id: String,
    val title: String,
    val detail: String,
    val carrier: String,
)

data class DeviceSystemSignals(
    val batteryPct: Int = -1,
    val isCharging: Boolean = false,
    val batteryTempC: Float = 0f,
    val chargeRemainingMin: Int = -1,
    val nextAlarmLabel: String = "",
    val nextAlarmEpochMs: Long = 0L,
    val bluetoothDevices: List<BtDeviceStatus> = emptyList(),
    val flashlightOn: Boolean = false,
    val dndActive: Boolean = false,
    val airplaneMode: Boolean = false,
    val storageFreeGb: Int = -1,
    val packageDeliveries: List<PackageDeliveryStatus> = emptyList(),
    val activeTimerTitle: String = "",
    val activeTimerDetail: String = "",
)

/**
 * Lightweight, permission-safe device/system telemetry collector for SmartSpace Pro
 * and Discover+ Device Monitor. Never nags for permissions and degrades gracefully.
 */
object SystemSignalsCollector {
    private val PACKAGE_KEYWORDS = listOf(
        "dhl", "dpd", "hermes", "gls", "ups", "fedex", "amazon", "paket", "delivery",
        "zustellung", "lieferung", "out for delivery", "delivered", "package", "tracking",
    )
    private val TIMER_KEYWORDS = listOf("timer", "stoppuhr", "stopwatch", "countdown")

    fun collect(
        context: Context,
        liveUpdates: List<LiveUpdateNotification> = emptyList(),
        flashlightOn: Boolean = false,
    ): DeviceSystemSignals {
        val (batPct, charging, tempC, chargeMin) = readBattery(context)
        val (alarmLabel, alarmMs) = readNextAlarm(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val dnd = nm?.let { it.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL } == true
        val airplane = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        }.getOrDefault(false)
        val storageGb = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            (stat.availableBytes / (1024L * 1024L * 1024L)).toInt()
        }.getOrDefault(-1)
        val deliveries = extractPackageDeliveries(liveUpdates)
        val timer = liveUpdates.firstOrNull { live ->
            val t = "${live.title} ${live.appLabel}".lowercase(Locale.ROOT)
            TIMER_KEYWORDS.any { t.contains(it) }
        }
        return DeviceSystemSignals(
            batteryPct = batPct,
            isCharging = charging,
            batteryTempC = tempC,
            chargeRemainingMin = chargeMin,
            nextAlarmLabel = alarmLabel,
            nextAlarmEpochMs = alarmMs,
            bluetoothDevices = readConnectedBluetooth(context),
            flashlightOn = flashlightOn,
            dndActive = dnd,
            airplaneMode = airplane,
            storageFreeGb = storageGb,
            packageDeliveries = deliveries,
            activeTimerTitle = timer?.title.orEmpty(),
            activeTimerDetail = timer?.shortCriticalText?.ifBlank { timer.text }.orEmpty(),
        )
    }

    private data class BatteryInfo(val pct: Int, val charging: Boolean, val tempC: Float, val etaMin: Int)

    private fun readBattery(context: Context): BatteryInfo {
        val intent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return BatteryInfo(-1, false, 0f, -1)
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val tempC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
        val etaMin = if (charging && Build.VERSION.SDK_INT >= 28) {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val ms = runCatching { bm?.computeChargeTimeRemaining() ?: -1L }.getOrDefault(-1L)
            if (ms > 0L) (ms / 60_000L).toInt() else -1
        } else -1
        return BatteryInfo(pct, charging, tempC, etaMin)
    }

    fun readNextAlarm(context: Context, horizonHours: Int = 12): Pair<String, Long> {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return "" to 0L
        val info = runCatching { am.nextAlarmClock }.getOrNull() ?: return "" to 0L
        val ms = info.triggerTime
        val now = System.currentTimeMillis()
        if (ms <= now || ms - now > horizonHours * 3_600_000L) return "" to 0L
        return OsDateTimeFormat.formatTime(context, Date(ms)) to ms
    }

    private fun readConnectedBluetooth(context: Context): List<BtDeviceStatus> {
        if (Build.VERSION.SDK_INT >= 31 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            return emptyList()
        }
        return runCatching {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter = bm?.adapter ?: return emptyList()
            if (!adapter.isEnabled) return emptyList()
            adapter.bondedDevices.orEmpty().mapNotNull { dev ->
                val connected = runCatching {
                    dev.javaClass.getMethod("isConnected").invoke(dev) as? Boolean ?: false
                }.getOrDefault(false)
                if (!connected) return@mapNotNull null
                val name = runCatching { dev.name }.getOrNull().orEmpty().trim()
                if (name.isBlank()) return@mapNotNull null
                val battery = readBtBattery(dev)
                BtDeviceStatus(name = name, batteryPct = battery)
            }.take(4)
        }.getOrDefault(emptyList())
    }

    private fun readBtBattery(device: BluetoothDevice): Int = runCatching {
        val raw = device.javaClass.getMethod("getBatteryLevel").invoke(device) as? Int ?: -1
        if (raw in 0..100) raw else -1
    }.getOrDefault(-1)

    fun extractPackageDeliveries(liveUpdates: List<LiveUpdateNotification>): List<PackageDeliveryStatus> =
        liveUpdates.filter { live ->
            val blob = "${live.appLabel} ${live.title} ${live.text}".lowercase(Locale.ROOT)
            PACKAGE_KEYWORDS.any { blob.contains(it) }
        }.take(3).map { live ->
            PackageDeliveryStatus(
                id = live.key,
                title = live.title.ifBlank { live.appLabel },
                detail = live.text.ifBlank { live.shortCriticalText },
                carrier = live.appLabel,
            )
        }

    fun toggleFlashlight(context: Context, currentlyOn: Boolean): Boolean = runCatching {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return currentlyOn
        val camId = cm.cameraIdList.firstOrNull { id ->
            cm.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return currentlyOn
        cm.setTorchMode(camId, !currentlyOn)
        !currentlyOn
    }.getOrDefault(currentlyOn)
}
