// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import java.util.Locale

/**
 * Pure JVM snapshot of live Android OS settings status.
 * Safe defaults ensure zero crashes on unprivileged devices or headless JVM tests.
 */
data class PixelOsLiveStatus(
    val networkSummary: String = "Tap to configure",
    val bluetoothEnabled: Boolean? = null,
    val batteryPercent: Int? = null,
    val batteryCharging: Boolean = false,
    val locationEnabled: Boolean? = null,
    val privateDnsMode: String = "",
    val privateDnsHostname: String = "",
    val aodEnabled: Boolean = false,
    val autoRotateEnabled: Boolean = false,
    val showTouchesEnabled: Boolean = false,
    val stayAwakeEnabled: Boolean = false,
    val developerOptionsEnabled: Boolean = false,
    val adbEnabled: Boolean = false,
    val freeStorageGb: Double? = null,
    val canWriteSecureSettings: Boolean = false,
    val canWriteSettings: Boolean = false,
) {
    val bluetoothSummary: String
        get() = when (bluetoothEnabled) { true -> "On"; false -> "Off"; null -> "Tap to configure" }
    val batterySummary: String
        get() = when { batteryPercent == null -> "Battery usage & saver"; batteryCharging -> "$batteryPercent% · Charging"; else -> "$batteryPercent% remaining" }
    val locationSummary: String
        get() = when (locationEnabled) { true -> "On"; false -> "Off"; null -> "Tap to configure" }
    val privateDnsSummary: String
        get() = when (privateDnsMode.lowercase(Locale.ROOT)) {
            "off" -> "Off"
            "opportunistic" -> "Automatic"
            "hostname" -> privateDnsHostname.ifBlank { "Custom provider" }
            else -> "Automatic / Custom DoT"
        }
    val storageSummary: String
        get() = freeStorageGb?.let { String.format(Locale.US, "%.1f GB free", it) } ?: "Storage usage & cleanup"
    val developerSummary: String
        get() = buildList { add(if (developerOptionsEnabled) "Developer ON" else "Developer OFF"); if (adbEnabled) add("ADB ON") }.joinToString(" · ")
}

/**
 * Clean-room reader & safe direct-toggle helper using public Android APIs only.
 * Gracefully falls back to launching the matching Settings screen when privileged
 * permissions (`WRITE_SECURE_SETTINGS` / `WRITE_SETTINGS`) are not granted.
 */
object PixelOsLiveStatusProvider {
    private const val KEY_PRIVATE_DNS_MODE = "private_dns_mode"
    private const val KEY_PRIVATE_DNS_SPECIFIER = "private_dns_specifier"
    private const val KEY_DOZE_ALWAYS_ON = "doze_always_on"
    private const val KEY_SHOW_TOUCHES = "show_touches"
    private const val STAY_AWAKE_MASK = 7 // AC | USB | WIRELESS
    private const val BYTES_PER_GB = 1024.0 * 1024.0 * 1024.0

    fun read(context: Context): PixelOsLiveStatus = runCatching {
        val cr = context.contentResolver
        val (batteryPct, batteryCharging) = readBattery(context)
        PixelOsLiveStatus(
            networkSummary = readNetworkSummary(context),
            bluetoothEnabled = readBluetoothEnabled(context),
            batteryPercent = batteryPct,
            batteryCharging = batteryCharging,
            locationEnabled = readLocationEnabled(context),
            privateDnsMode = runCatching { Settings.Global.getString(cr, KEY_PRIVATE_DNS_MODE).orEmpty() }.getOrDefault(""),
            privateDnsHostname = runCatching { Settings.Global.getString(cr, KEY_PRIVATE_DNS_SPECIFIER).orEmpty() }.getOrDefault(""),
            aodEnabled = runCatching { Settings.Secure.getInt(cr, KEY_DOZE_ALWAYS_ON, 0) == 1 }.getOrDefault(false),
            autoRotateEnabled = runCatching { Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1 }.getOrDefault(false),
            showTouchesEnabled = runCatching { Settings.System.getInt(cr, KEY_SHOW_TOUCHES, 0) == 1 }.getOrDefault(false),
            stayAwakeEnabled = runCatching { Settings.Global.getInt(cr, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0) != 0 }.getOrDefault(false),
            developerOptionsEnabled = runCatching { Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1 }.getOrDefault(false),
            adbEnabled = runCatching { Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1 }.getOrDefault(false),
            freeStorageGb = readFreeStorageGb(),
            canWriteSecureSettings = hasWriteSecureSettings(context),
            canWriteSettings = runCatching { Settings.System.canWrite(context) }.getOrDefault(false),
        )
    }.getOrDefault(PixelOsLiveStatus())

    fun toggleAod(context: Context, openIntent: (Intent) -> Unit = { defaultOpen(context, it) }): Boolean {
        if (!hasWriteSecureSettings(context)) {
            openIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            return false
        }
        return runCatching {
            val cr = context.contentResolver
            val next = if (Settings.Secure.getInt(cr, KEY_DOZE_ALWAYS_ON, 0) == 1) 0 else 1
            Settings.Secure.putInt(cr, KEY_DOZE_ALWAYS_ON, next)
        }.onFailure { openIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }.getOrDefault(false)
    }

    fun toggleAutoRotate(context: Context, openIntent: (Intent) -> Unit = { defaultOpen(context, it) }): Boolean {
        if (!canWriteSystemSettings(context)) {
            openIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS))
            return false
        }
        return runCatching {
            val cr = context.contentResolver
            val next = if (Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0) == 1) 0 else 1
            Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, next)
        }.onFailure { openIntent(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }.getOrDefault(false)
    }

    fun toggleShowTouches(context: Context, openIntent: (Intent) -> Unit = { defaultOpen(context, it) }): Boolean {
        if (!canWriteSystemSettings(context)) {
            openIntent(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            return false
        }
        return runCatching {
            val cr = context.contentResolver
            val next = if (Settings.System.getInt(cr, KEY_SHOW_TOUCHES, 0) == 1) 0 else 1
            Settings.System.putInt(cr, KEY_SHOW_TOUCHES, next)
        }.onFailure { openIntent(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }.getOrDefault(false)
    }

    fun toggleStayAwake(context: Context, openIntent: (Intent) -> Unit = { defaultOpen(context, it) }): Boolean {
        if (!hasWriteSecureSettings(context)) {
            openIntent(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            return false
        }
        return runCatching {
            val cr = context.contentResolver
            val cur = Settings.Global.getInt(cr, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, 0)
            Settings.Global.putInt(cr, Settings.Global.STAY_ON_WHILE_PLUGGED_IN, if (cur == 0) STAY_AWAKE_MASK else 0)
        }.onFailure { openIntent(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }.getOrDefault(false)
    }

    private fun readNetworkSummary(context: Context): String = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching "Tap to configure"
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return@runCatching "Offline"
        val transports = buildList {
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add("Wi-Fi")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add("Ethernet")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add("Mobile data")
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add("VPN")
        }
        if (transports.isEmpty()) "Connected" else transports.joinToString(" · ")
    }.getOrDefault("Tap to configure")

    private fun readBluetoothEnabled(context: Context): Boolean? = runCatching {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bm?.adapter?.isEnabled
    }.getOrNull()

    private fun readBattery(context: Context): Pair<Int?, Boolean> = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return@runCatching null to false
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        pct to charging
    }.getOrDefault(null to false)

    @Suppress("DEPRECATION")
    private fun readLocationEnabled(context: Context): Boolean? = runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm?.isLocationEnabled
        } else {
            Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF) !=
                Settings.Secure.LOCATION_MODE_OFF
        }
    }.getOrNull()

    private fun readFreeStorageGb(): Double? = runCatching {
        val stat = StatFs(Environment.getDataDirectory().path)
        stat.availableBytes / BYTES_PER_GB
    }.getOrNull()

    private fun hasWriteSecureSettings(context: Context): Boolean = runCatching {
        context.checkCallingOrSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private fun canWriteSystemSettings(context: Context): Boolean = runCatching {
        Settings.System.canWrite(context)
    }.getOrDefault(false)

    private fun defaultOpen(context: Context, intent: Intent) {
        runCatching {
            val target = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = target.resolveActivity(context.packageManager) != null
            context.startActivity(if (resolved) target else Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
