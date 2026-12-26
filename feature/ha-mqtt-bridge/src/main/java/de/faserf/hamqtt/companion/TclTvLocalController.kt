// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import dalvik.system.PathClassLoader
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LoopbackAdbClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Pure-JVM + Android TCL TV control helper powering the Companion API and TV Launcher UI.
 *
 * - Audio Output: Verified `Settings.Global["tcl_device_out_type"]` bitmask on TCL Smart TV Pro
 *   (`BeyondTV4` / `G03_4K_GB`, Android 11). Writes natively via `WRITE_SECURE_SETTINGS` when
 *   granted, falling back to loopback ADB shell.
 * - Audio Only (screen off, audio playing): 3-tier strategy reporting active `mode`:
 *   1. `tcl_hardware`: Reflection against `/product/framework/com.tcl.tvmanager.jar`
 *      (`TvFunctionApi.setPowerBacklight` / `TvVideoApi.setBacklightEnable`).
 *   2. `tcl_quick_menu`: Launches `com.tcl.settings.action.QUICKSETTINGS` if AccessibilityService
 *      is active so user/service can trigger native Audio Only.
 *   3. `blackout_overlay`: Full-screen pure-black `TYPE_APPLICATION_OVERLAY` + brightness 0
 *      (saves & restores prior brightness; any key press dismisses cleanly while keeping audio).
 */
object TclTvProtocol {
    const val GLOBAL_AUDIO_OUT_KEY = "tcl_device_out_type"
    const val TCL_SETTINGS_PKG = "com.tcl.settings"
    const val TCL_TV_PKG = "com.tcl.tv"
    const val TVMANAGER_JAR = "/product/framework/com.tcl.tvmanager.jar"

    const val MODE_NONE = "none"
    const val MODE_TCL_HARDWARE = "tcl_hardware"
    const val MODE_TCL_QUICK_MENU = "tcl_quick_menu"
    const val MODE_BLACKOUT_OVERLAY = "blackout_overlay"

    data class OutputOption(val id: String, val label: String, val vendorValue: Int)

    val audioOutputOptions: List<OutputOption> = listOf(
        OutputOption("auto", "Auto", 1),
        OutputOption("speaker", "TV Speaker", 2),
        OutputOption("bluetooth", "Bluetooth", 4),
        OutputOption("speaker_and_bluetooth", "Speaker + Bluetooth", 6),
        OutputOption("headphone", "Headphones", 8),
        OutputOption("speaker_and_headphone", "Speaker + Headphones", 10),
        OutputOption("hdmi_arc", "HDMI ARC / eARC", 16),
        OutputOption("spdif", "Optical / SPDIF", 32),
    )

    fun outputFromVendorValue(value: Int?): OutputOption? =
        audioOutputOptions.firstOrNull { it.vendorValue == value }

    fun outputFromKey(raw: String?): OutputOption? {
        val clean = raw?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_').orEmpty()
        if (clean.isEmpty()) return null
        clean.toIntOrNull()?.let { return outputFromVendorValue(it) }
        return audioOutputOptions.firstOrNull {
            it.id == clean ||
                it.label.lowercase().replace(' ', '_') == clean ||
                (clean == "arc" && it.id == "hdmi_arc") ||
                (clean == "earc" && it.id == "hdmi_arc") ||
                (clean == "optical" && it.id == "spdif") ||
                (clean == "wired" && it.id == "headphone") ||
                (clean == "speakers" && it.id == "speaker") ||
                (clean == "bt" && it.id == "bluetooth")
        }
    }

    fun sectionTarget(section: String): Triple<String, String, String> = when (section.trim().lowercase()) {
        "picture" -> Triple("android.settings.DISPLAY_SETTINGS", TCL_SETTINGS_PKG, "com.tcl.settings.PictureActivity")
        "live_tv" -> Triple("tcl.sys.intent.action.TV", TCL_TV_PKG, "com.tcl.tv.TVActivity")
        "bt_pair" -> Triple("com.tcl.settings.action.BT_PAIR", TCL_SETTINGS_PKG, "com.tcl.settings.view.BluetoothPairActivity")
        else -> Triple("com.tcl.settings.action.QUICKSETTINGS", TCL_SETTINGS_PKG, "com.tcl.settings.MainActivity")
    }
}

class TclTvLocalController(
    private val context: Context,
    private val adb: LoopbackAdbClient,
    private val adbHost: () -> String,
    private val adbPort: () -> Int,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var blackoutView: View? = null

    @Volatile
    private var audioOnlyActive: Boolean = false

    @Volatile
    private var audioOnlyMode: String = TclTvProtocol.MODE_NONE

    @Volatile
    private var savedBrightnessInt: Int? = null

    fun isTclTv(): Boolean {
        if (Build.MANUFACTURER.equals("TCL", ignoreCase = true) || Build.BRAND.equals("TCL", ignoreCase = true)) {
            return true
        }
        return isPackageInstalled(TclTvProtocol.TCL_SETTINGS_PKG) || isPackageInstalled(TclTvProtocol.TCL_TV_PKG)
    }

    fun isAudioOnlyActive(): Boolean = audioOnlyActive

    fun getAudioOutputRaw(): Int? = runCatching {
        Settings.Global.getInt(context.contentResolver, TclTvProtocol.GLOBAL_AUDIO_OUT_KEY)
    }.getOrNull()

    suspend fun getStateJson(): JSONObject {
        val supported = isTclTv()
        val outVal = getAudioOutputRaw() ?: if (supported) {
            adb.shell("settings get global ${TclTvProtocol.GLOBAL_AUDIO_OUT_KEY}", adbHost(), adbPort())
                .getOrNull()?.trim()?.toIntOrNull()
        } else null
        val opt = TclTvProtocol.outputFromVendorValue(outVal)
        val hwBacklightOff = if (supported) readHardwareBacklightOff() else null
        val effectiveAudioOnly = audioOnlyActive || (hwBacklightOff == true)
        val optionsArr = JSONArray().apply {
            TclTvProtocol.audioOutputOptions.forEach { put(it.id) }
        }
        val optionLabelsArr = JSONArray().apply {
            TclTvProtocol.audioOutputOptions.forEach {
                put(JSONObject().put("id", it.id).put("label", it.label).put("value", it.vendorValue))
            }
        }
        return JSONObject()
            .put("ok", true)
            .put("supported", supported)
            .put("manufacturer", Build.MANUFACTURER)
            .put("model", Build.MODEL)
            .put("audio_only", effectiveAudioOnly)
            .put("audio_only_mode", if (effectiveAudioOnly) audioOnlyMode.ifBlank { TclTvProtocol.MODE_TCL_HARDWARE } else TclTvProtocol.MODE_NONE)
            .put("audio_output", opt?.id ?: JSONObject.NULL)
            .put("audio_output_label", opt?.label ?: JSONObject.NULL)
            .put("audio_output_value", outVal ?: JSONObject.NULL)
            .put("audio_output_options", optionsArr)
            .put("audio_output_catalog", optionLabelsArr)
            .put("panel_on", !effectiveAudioOnly)
            .put("accessibility_ready", LauncherAccessibilityService.instance != null)
            .put("overlay_ready", Settings.canDrawOverlays(context))
    }

    suspend fun setAudioOutput(rawOutput: String): JSONObject {
        val target = TclTvProtocol.outputFromKey(rawOutput)
            ?: return JSONObject().put("ok", false).put("error", "Unsupported TCL audio output: $rawOutput")
        val wroteNative = runCatching {
            Settings.Global.putInt(context.contentResolver, TclTvProtocol.GLOBAL_AUDIO_OUT_KEY, target.vendorValue)
        }.getOrDefault(false)
        val via = if (wroteNative) {
            "native"
        } else {
            val res = adb.shell("settings put global ${TclTvProtocol.GLOBAL_AUDIO_OUT_KEY} ${target.vendorValue}", adbHost(), adbPort())
            if (res.isFailure) {
                return JSONObject().put("ok", false).put("error", res.exceptionOrNull()?.message ?: "Failed to set audio output")
            }
            "adb"
        }
        return getStateJson()
            .put("ok", true)
            .put("via", via)
            .put("audio_output", target.id)
            .put("audio_output_label", target.label)
            .put("audio_output_value", target.vendorValue)
    }

    suspend fun setAudioOnly(enabled: Boolean?): JSONObject {
        val target = enabled ?: !audioOnlyActive
        return if (target) enableAudioOnly() else disableAudioOnly()
    }

    private suspend fun enableAudioOnly(): JSONObject {
        // Tier 1: Direct TCL hardware backlight control via com.tcl.tvmanager.jar reflection
        if (trySetHardwareBacklight(on = false)) {
            audioOnlyActive = true
            audioOnlyMode = TclTvProtocol.MODE_TCL_HARDWARE
            return getStateJson().put("ok", true).put("via", TclTvProtocol.MODE_TCL_HARDWARE)
        }

        // Tier 2: Blackout overlay + brightness 0 (instant, reversible, never stops audio)
        val curBri = runCatching { Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) }.getOrNull()
        if (savedBrightnessInt == null && curBri != null && curBri > 0) {
            savedBrightnessInt = curBri
        }
        val overlayShown = showBlackoutOverlay()
        val dimOk = runCatching {
            adb.shell("cmd display set-brightness 0 && settings put system screen_brightness 0", adbHost(), adbPort()).isSuccess
        }.getOrDefault(false)
        if (overlayShown || dimOk) {
            audioOnlyActive = true
            audioOnlyMode = TclTvProtocol.MODE_BLACKOUT_OVERLAY
            return getStateJson()
                .put("ok", true)
                .put("via", TclTvProtocol.MODE_BLACKOUT_OVERLAY)
                .put("overlay_active", overlayShown)
                .put("brightness_dimmed", dimOk)
        }

        // Tier 3: Open TCL Quick Settings if AccessibilityService is ready
        if (LauncherAccessibilityService.instance != null) {
            openSettings("quick")
            audioOnlyMode = TclTvProtocol.MODE_TCL_QUICK_MENU
            return getStateJson().put("ok", true).put("via", TclTvProtocol.MODE_TCL_QUICK_MENU)
        }

        return JSONObject().put("ok", false).put("error", "Audio Only unavailable (overlay permission and ADB denied)")
    }

    private suspend fun disableAudioOnly(): JSONObject {
        val hwRestored = if (audioOnlyMode == TclTvProtocol.MODE_TCL_HARDWARE) {
            trySetHardwareBacklight(on = true)
        } else {
            false
        }
        dismissBlackoutOverlay()
        val restoreInt = (savedBrightnessInt ?: 87).coerceIn(10, 255)
        val restoreFloat = (restoreInt / 255f).coerceIn(0.05f, 1.0f)
        adb.shell("cmd display set-brightness $restoreFloat && settings put system screen_brightness $restoreInt", adbHost(), adbPort())
        savedBrightnessInt = null
        audioOnlyActive = false
        audioOnlyMode = TclTvProtocol.MODE_NONE
        return getStateJson()
            .put("ok", true)
            .put("via", if (hwRestored) TclTvProtocol.MODE_TCL_HARDWARE else "restore")
    }

    fun openSettings(section: String = "main"): JSONObject {
        val (action, pkg, cls) = TclTvProtocol.sectionTarget(section)
        val pm = context.packageManager
        val compIntent = Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val actionIntent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launched = runCatching {
            when {
                compIntent.resolveActivity(pm) != null -> { context.startActivity(compIntent); true }
                actionIntent.resolveActivity(pm) != null -> { context.startActivity(actionIntent); true }
                else -> false
            }
        }.onFailure {
            FaserfLogger.w("TclTv", "Failed opening TCL settings section=$section: ${it.message}")
        }.getOrDefault(false)
        return JSONObject()
            .put("ok", launched)
            .put("section", section)
            .put("target", "$pkg/$cls")
            .apply { if (!launched) put("error", "TCL settings target not available") }
    }

    private fun readHardwareBacklightOff(): Boolean? {
        if (!File(TclTvProtocol.TVMANAGER_JAR).exists()) return null
        return runCatching {
            val loader = PathClassLoader(TclTvProtocol.TVMANAGER_JAR, context.classLoader)
            val fnCls = loader.loadClass("com.tcl.tosapi.atv.TvFunctionApi")
            val inst = fnCls.getMethod("getInstance").invoke(null) ?: return null
            val on = fnCls.getMethod("getPowerBacklightSate").invoke(inst) as? Boolean ?: return null
            !on
        }.getOrNull()
    }

    private fun trySetHardwareBacklight(on: Boolean): Boolean {
        if (!File(TclTvProtocol.TVMANAGER_JAR).exists()) return false
        val loader = runCatching { PathClassLoader(TclTvProtocol.TVMANAGER_JAR, context.classLoader) }.getOrNull()
            ?: return false
        val fnOk = runCatching {
            val fnCls = loader.loadClass("com.tcl.tosapi.atv.TvFunctionApi")
            val inst = fnCls.getMethod("getInstance").invoke(null) ?: return@runCatching false
            fnCls.getMethod("setPowerBacklight", Boolean::class.javaPrimitiveType).invoke(inst, on)
            val stateAfter = fnCls.getMethod("getPowerBacklightSate").invoke(inst) as? Boolean
            stateAfter == on
        }.getOrDefault(false)
        if (fnOk) return true
        return runCatching {
            val vidCls = loader.loadClass("com.tcl.tosapi.atv.TvVideoApi")
            val inst = vidCls.getMethod("getInstance").invoke(null) ?: return@runCatching false
            val rc = vidCls.getMethod("setBacklightEnable", Boolean::class.javaPrimitiveType).invoke(inst, on) as? Int
            rc == 0
        }.getOrDefault(false)
    }

    private suspend fun showBlackoutOverlay(): Boolean = withContext(Dispatchers.Main) {
        if (!Settings.canDrawOverlays(context)) return@withContext false
        if (blackoutView != null) return@withContext true
        runCatching {
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = object : FrameLayout(context) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        dismissBlackoutOverlay()
                        audioOnlyActive = false
                        audioOnlyMode = TclTvProtocol.MODE_NONE
                    }
                    return false
                }
            }.apply {
                setBackgroundColor(Color.BLACK)
                isFocusable = true
                isFocusableInTouchMode = true
                setOnClickListener {
                    dismissBlackoutOverlay()
                    audioOnlyActive = false
                    audioOnlyMode = TclTvProtocol.MODE_NONE
                }
            }
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                type,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_FULLSCREEN,
                PixelFormat.OPAQUE,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                screenBrightness = 0.0f
            }
            wm.addView(view, params)
            blackoutView = view
            true
        }.getOrElse {
            FaserfLogger.w("TclTv", "Blackout overlay failed: ${it.message}")
            false
        }
    }

    private fun dismissBlackoutOverlay() {
        val current = blackoutView ?: return
        blackoutView = null
        mainHandler.post {
            runCatching {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeViewImmediate(current)
            }
        }
    }

    private fun isPackageInstalled(pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)
}
