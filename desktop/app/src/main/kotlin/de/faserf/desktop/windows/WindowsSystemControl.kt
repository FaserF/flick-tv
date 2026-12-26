// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.WinDef.HWND
import com.sun.jna.platform.win32.WinDef.LPARAM
import com.sun.jna.platform.win32.WinDef.WPARAM
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import de.faserf.desktop.DesktopLog
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Snapshot of real Windows OS vitals exposed by Companion `/api/v1/vitals` & permissions checks. */
data class WindowsOsVitals(
    val batteryPercent: Int? = null,
    val acOnline: Boolean = true,
    val batterySaver: Boolean = false,
    val totalRamMb: Long = 0L,
    val usedRamMb: Long = 0L,
    val activeWindowTitle: String = "",
    val focusAssistBusy: Boolean = false,
) {
    fun ramUsedPercent(): Double =
        if (totalRamMb <= 0L) 0.0 else (usedRamMb * 100.0 / totalRamMb).coerceIn(0.0, 100.0)

    fun toJson(): JSONObject = JSONObject()
        .put("battery_percent", batteryPercent ?: JSONObject.NULL)
        .put("ac_online", acOnline)
        .put("battery_saver", batterySaver)
        .put("total_ram_mb", totalRamMb)
        .put("used_ram_mb", usedRamMb)
        .put("ram_percent", ramUsedPercent())
        .put("active_window_title", activeWindowTitle)
        .put("focus_assist_busy", focusAssistBusy)
}

/**
 * Windows OS vitals, SMTC/media transport, master mute, audio output switcher, and power/display controls.
 * Safe no-op fallbacks on non-Windows JVM hosts and unit tests.
 */
object WindowsSystemControl {
    private const val TAG = "WindowsSystemControl"
    private const val WM_SYSCOMMAND = 0x0112
    private const val SC_MONITORPOWER = 0xF170
    private const val MONITOR_OFF = 2L

    private fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    fun readVitals(): WindowsOsVitals {
        val rt = Runtime.getRuntime()
        val jvmTotalMb = rt.maxMemory().coerceAtLeast(1L) / (1024L * 1024L)
        val jvmUsedMb = (rt.totalMemory() - rt.freeMemory()).coerceAtLeast(0L) / (1024L * 1024L)
        val focusBusy = WindowsToastBridge.queryFocusAssistBusy()
        if (!isWindows()) {
            return WindowsOsVitals(
                batteryPercent = null,
                acOnline = true,
                batterySaver = false,
                totalRamMb = jvmTotalMb,
                usedRamMb = jvmUsedMb,
                activeWindowTitle = "",
                focusAssistBusy = focusBusy,
            )
        }
        var batteryPct: Int? = null
        var acOnline = true
        var saver = false
        var totalRamMb = jvmTotalMb
        var usedRamMb = jvmUsedMb
        var activeTitle = ""

        runCatching {
            val ps = SystemPowerStatus()
            if (Kernel32Api.INSTANCE.GetSystemPowerStatus(ps)) {
                acOnline = ps.acLineStatus.toInt() != 0
                saver = (ps.systemStatusFlag.toInt() and 1) != 0
                val rawPct = ps.batteryLifePercent.toInt() and 0xFF
                if (rawPct in 0..100) batteryPct = rawPct
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "GetSystemPowerStatus failed: ${err.message}" }
        }

        runCatching {
            val mem = MemoryStatusEx()
            if (Kernel32Api.INSTANCE.GlobalMemoryStatusEx(mem)) {
                totalRamMb = mem.ullTotalPhys / (1024L * 1024L)
                val availMb = mem.ullAvailPhys / (1024L * 1024L)
                usedRamMb = (totalRamMb - availMb).coerceAtLeast(0L)
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "GlobalMemoryStatusEx failed: ${err.message}" }
        }

        runCatching {
            val hwnd = User32SysApi.INSTANCE.GetForegroundWindow()
            if (hwnd != null) {
                val buf = CharArray(256)
                val len = User32SysApi.INSTANCE.GetWindowTextW(hwnd, buf, buf.size)
                if (len > 0) activeTitle = String(buf, 0, len)
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "GetForegroundWindow failed: ${err.message}" }
        }

        return WindowsOsVitals(
            batteryPercent = batteryPct,
            acOnline = acOnline,
            batterySaver = saver,
            totalRamMb = totalRamMb,
            usedRamMb = usedRamMb,
            activeWindowTitle = activeTitle,
            focusAssistBusy = focusBusy,
        )
    }

    /** Executes a supported Windows system/SMTC/power/audio action. */
    fun executeAction(action: String, params: JSONObject = JSONObject()): JSONObject {
        val norm = action.trim().lowercase()
        return when (norm) {
            "play_pause", "next", "prev", "volume_up", "volume_down", "mute_toggle" -> {
                val key = when (norm) {
                    "play_pause" -> "media_play_pause"
                    "next" -> "media_next"
                    "prev" -> "media_prev"
                    "volume_up" -> "volume_up"
                    "volume_down" -> "volume_down"
                    else -> "volume_mute"
                }
                val ok = WindowsInputInjector.inject(key, params)
                JSONObject().put("ok", ok).put("action", norm)
            }
            "lock" -> runProcess("rundll32.exe", "user32.dll,LockWorkStation", action = norm)
            "sleep" -> runProcess("rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0", action = norm)
            "mute" -> executeAction("mute_toggle", params)
            "display_off", "monitor_off" -> {
                val ok = if (isWindows()) {
                    runCatching {
                        User32SysApi.INSTANCE.SendMessageW(
                            HWND(Pointer.createConstant(0xFFFFL)),
                            WM_SYSCOMMAND,
                            WPARAM(SC_MONITORPOWER.toLong()),
                            LPARAM(MONITOR_OFF),
                        )
                        true
                    }.getOrDefault(false)
                } else {
                    false
                }
                JSONObject().put("ok", ok).put("action", norm)
            }
            "audio_outputs" -> listAudioOutputs()
            "set_audio_output", "audio_output" -> setAudioOutput(params.optString("name", params.optString("value")))
            else -> JSONObject().put("ok", false).put("error", "Unknown system action: $norm")
        }
    }

    /** Toggles master mute on Windows (used for incoming-call auto-mute & restore). */
    fun setMasterMute(mute: Boolean): Boolean {
        if (!isWindows()) return false
        val script = """
            if (Get-Module -ListAvailable -Name AudioDeviceCmdlets) {
                Import-Module AudioDeviceCmdlets -ErrorAction Stop
                Set-AudioDevice -PlaybackMute ${'$'}${if (mute) "true" else "false"} | Out-Null
                exit 0
            }
            exit 2
        """.trimIndent()
        return runCatching {
            val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", script)
                .redirectErrorStream(true)
                .start()
            if (!proc.waitFor(4, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                return@runCatching false
            }
            proc.exitValue() == 0
        }.getOrDefault(false)
    }

    private fun listAudioOutputs(): JSONObject {
        if (!isWindows()) return JSONObject().put("ok", false).put("outputs", JSONArray()).put("error", "Windows only")
        val script = "if (Get-Module -ListAvailable -Name AudioDeviceCmdlets) { Get-AudioDevice -List | Where-Object { ${'$'}_.Type -eq 'Playback' } | Select-Object -ExpandProperty Name }"
        val lines = runPowerShellLines(script)
        return JSONObject().put("ok", true).put("outputs", JSONArray(lines))
    }

    private fun setAudioOutput(deviceName: String): JSONObject {
        if (deviceName.isBlank()) return JSONObject().put("ok", false).put("error", "Missing device name")
        if (!isWindows()) return JSONObject().put("ok", false).put("error", "Windows only")
        val script = "Import-Module AudioDeviceCmdlets -ErrorAction Stop; ${'$'}target = ${'$'}env:SHL_AUDIO_DEV; if ([string]::IsNullOrWhiteSpace(${'$'}target)) { exit 2 }; ${'$'}dev = Get-AudioDevice -List | Where-Object { ${'$'}_.Type -eq 'Playback' -and ${'$'}_.Name.IndexOf(${'$'}target, [StringComparison]::OrdinalIgnoreCase) -ge 0 } | Select-Object -First 1; if (-not ${'$'}dev) { exit 3 }; ${'$'}dev | Set-AudioDevice | Out-Null"
        val ok = runPowerShellLines(script, mapOf("SHL_AUDIO_DEV" to deviceName)) != null
        return JSONObject().put("ok", ok).put("device", deviceName)
    }

    private fun runProcess(vararg cmd: String, action: String): JSONObject {
        if (!isWindows()) return JSONObject().put("ok", false).put("action", action).put("error", "Windows only")
        val ok = runCatching {
            ProcessBuilder(*cmd).start()
            true
        }.onFailure { err ->
            DesktopLog.w(TAG, err) { "System action '$action' failed" }
        }.getOrDefault(false)
        return JSONObject().put("ok", ok).put("action", action)
    }

    private fun runPowerShellLines(script: String, envOverrides: Map<String, String> = emptyMap()): List<String>? = runCatching {
        val pb = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-Command", script)
            .redirectErrorStream(true)
        if (envOverrides.isNotEmpty()) pb.environment().putAll(envOverrides)
        val proc = pb.start()
        val output = StringBuilder()
        val readerThread = Thread {
            runCatching {
                proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.lineSequence().forEach { line ->
                        synchronized(output) { output.appendLine(line) }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        if (!proc.waitFor(5, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            readerThread.join(500L)
            return null
        }
        readerThread.join(1_000L)
        if (proc.exitValue() != 0) return null
        val text = synchronized(output) { output.toString() }
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }.getOrNull()

    @Structure.FieldOrder("acLineStatus", "batteryFlag", "batteryLifePercent", "systemStatusFlag", "batteryLifeTime", "batteryFullLifeTime")
    class SystemPowerStatus : Structure() {
        @JvmField var acLineStatus: Byte = 0
        @JvmField var batteryFlag: Byte = 0
        @JvmField var batteryLifePercent: Byte = 0
        @JvmField var systemStatusFlag: Byte = 0
        @JvmField var batteryLifeTime: Int = 0
        @JvmField var batteryFullLifeTime: Int = 0
    }

    @Structure.FieldOrder("dwLength", "dwMemoryLoad", "ullTotalPhys", "ullAvailPhys", "ullTotalPageFile", "ullAvailPageFile", "ullTotalVirtual", "ullAvailVirtual", "ullAvailExtendedVirtual")
    class MemoryStatusEx : Structure() {
        @JvmField var dwLength: Int = size()
        @JvmField var dwMemoryLoad: Int = 0
        @JvmField var ullTotalPhys: Long = 0
        @JvmField var ullAvailPhys: Long = 0
        @JvmField var ullTotalPageFile: Long = 0
        @JvmField var ullAvailPageFile: Long = 0
        @JvmField var ullTotalVirtual: Long = 0
        @JvmField var ullAvailVirtual: Long = 0
        @JvmField var ullAvailExtendedVirtual: Long = 0
    }

    private interface Kernel32Api : StdCallLibrary {
        fun GetSystemPowerStatus(lpSystemPowerStatus: SystemPowerStatus): Boolean
        fun GlobalMemoryStatusEx(lpBuffer: MemoryStatusEx): Boolean

        companion object {
            val INSTANCE: Kernel32Api = Native.load("kernel32", Kernel32Api::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }

    private interface User32SysApi : StdCallLibrary {
        fun GetForegroundWindow(): HWND?
        fun GetWindowTextW(hWnd: HWND, lpString: CharArray, nMaxCount: Int): Int
        fun SendMessageW(hWnd: HWND, msg: Int, wParam: WPARAM, lParam: LPARAM): Long

        companion object {
            val INSTANCE: User32SysApi = Native.load("user32", User32SysApi::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }
}
