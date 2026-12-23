package de.faserf.desktop.windows

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions

/**
 * Windows display mode & HDR dynamic range control backed by JNA `user32.dll` (JDK 17–21 compatible).
 *
 * - Refresh modes use `EnumDisplaySettingsExW` / `ChangeDisplaySettingsExW(CDS_FULLSCREEN)`.
 * - Exact fractional rates, HDR capability/state (Win11 24H2 HDR info v2 with legacy advanced color fallback),
 *   and SDR white level come from `QueryDisplayConfig` / `DisplayConfigGetDeviceInfo` / `DisplayConfigSetDeviceInfo`.
 */
class WindowsDisplay(val device: String) {
    data class Mode(val width: Int, val height: Int, val frequency: Int, val refreshHz: Double)

    data class Hdr(val supported: Boolean, val enabled: Boolean)

    private class Target(val adapterLow: Int, val adapterHigh: Int, val id: Int, val refreshHz: Double?)

    fun currentMode(): Mode? {
        val devMode = allocDevMode()
        if (!Api.INSTANCE.EnumDisplaySettingsExW(WString(device), ENUM_CURRENT_SETTINGS, devMode, 0)) return null
        val freq = devMode.getInt(DM_FREQUENCY)
        return Mode(devMode.getInt(DM_WIDTH), devMode.getInt(DM_HEIGHT), freq, target()?.refreshHz ?: refreshOf(freq))
    }

    fun modes(): List<Mode> {
        val current = currentMode() ?: return emptyList()
        val devMode = allocDevMode()
        val frequencies = sortedSetOf<Int>()
        var i = 0
        while (Api.INSTANCE.EnumDisplaySettingsExW(WString(device), i++, devMode, 0)) {
            val progressive = (devMode.getInt(DM_DISPLAY_FLAGS) and DM_INTERLACED) == 0
            if (progressive && devMode.getInt(DM_WIDTH) == current.width && devMode.getInt(DM_HEIGHT) == current.height) {
                frequencies += devMode.getInt(DM_FREQUENCY)
            }
            devMode.clear()
            devMode.setShort(DM_SIZE, DEVMODE_BYTES.toShort())
        }
        return frequencies.filter { it > 1 }.map { f ->
            if (f == current.frequency) current else Mode(current.width, current.height, f, refreshOf(f))
        }
    }

    /** Switches display mode temporarily; 24/48/60 Hz route via registry to avoid Windows NTSC rounding quirks. */
    fun setMode(mode: Mode): Boolean {
        val name = WString(device)
        val devMode = allocDevMode().apply {
            setInt(DM_FIELDS, DM_PELSWIDTH or DM_PELSHEIGHT or DM_DISPLAYFREQUENCY)
            setInt(DM_WIDTH, mode.width)
            setInt(DM_HEIGHT, mode.height)
            setInt(DM_FREQUENCY, mode.frequency)
        }
        if (mode.frequency in REGISTRY_RATES) {
            val registry = allocDevMode()
            if (Api.INSTANCE.EnumDisplaySettingsExW(name, ENUM_REGISTRY_SETTINGS, registry, 0) &&
                Api.INSTANCE.ChangeDisplaySettingsExW(name, devMode, null, CDS_UPDATEREGISTRY or CDS_NORESET, null) == DISP_CHANGE_SUCCESSFUL
            ) {
                val changed = Api.INSTANCE.ChangeDisplaySettingsExW(name, null, null, CDS_FULLSCREEN, null) == DISP_CHANGE_SUCCESSFUL
                registry.setInt(DM_FIELDS, DM_PELSWIDTH or DM_PELSHEIGHT or DM_DISPLAYFREQUENCY or DM_DISPLAYFLAGS)
                Api.INSTANCE.ChangeDisplaySettingsExW(name, registry, null, CDS_UPDATEREGISTRY or CDS_NORESET, null)
                if (changed) return true
            }
        }
        return Api.INSTANCE.ChangeDisplaySettingsExW(name, devMode, null, CDS_FULLSCREEN, null) == DISP_CHANGE_SUCCESSFUL
    }

    /** Restores user's saved display configuration via DisplayConfig database, falling back to registry mode. */
    fun restoreMode(): Boolean =
        Api.INSTANCE.SetDisplayConfig(0, null, 0, null, SDC_APPLY or SDC_USE_DATABASE_CURRENT) == 0 ||
            Api.INSTANCE.ChangeDisplaySettingsExW(WString(device), null, null, 0, null) == DISP_CHANGE_SUCCESSFUL

    fun restoreMode(width: Int, height: Int, frequency: Int): Boolean {
        if (restoreMode()) {
            val current = currentMode()
            if (current != null && current.width == width && current.height == height && current.frequency == frequency) return true
        }
        return setMode(Mode(width, height, frequency, refreshOf(frequency)))
    }

    fun isPresent(): Boolean = Api.INSTANCE.EnumDisplaySettingsExW(WString(device), ENUM_CURRENT_SETTINGS, allocDevMode(), 0)

    fun hdr(): Hdr? {
        val target = target() ?: return null
        val info = header(GET_ADVANCED_COLOR_INFO_2, 36, target)
        if (Api.INSTANCE.DisplayConfigGetDeviceInfo(info) == 0) {
            val supported = (info.getInt(20) and 0x10) != 0
            return Hdr(supported = supported, enabled = info.getInt(32) == ADVANCED_COLOR_MODE_HDR)
        }
        val legacy = header(GET_ADVANCED_COLOR_INFO, 32, target)
        if (Api.INSTANCE.DisplayConfigGetDeviceInfo(legacy) != 0) return null
        val value = legacy.getInt(20)
        val supported = (value and 0x1) != 0 && (value and 0x4) == 0
        return Hdr(supported = supported, enabled = supported && (value and 0x2) != 0)
    }

    fun setHdr(enabled: Boolean): Boolean {
        val target = target() ?: return false
        val state = header(SET_HDR_STATE, 24, target).apply { setInt(20, if (enabled) 1 else 0) }
        val sent = Api.INSTANCE.DisplayConfigSetDeviceInfo(state) == 0 || run {
            val legacy = header(SET_ADVANCED_COLOR_STATE, 24, target).apply { setInt(20, if (enabled) 1 else 0) }
            Api.INSTANCE.DisplayConfigSetDeviceInfo(legacy) == 0
        }
        if (!sent) return false
        val deadline = System.nanoTime() + HDR_WAIT_NANOS
        while (System.nanoTime() < deadline) {
            if (hdr()?.enabled == enabled) return true
            Thread.sleep(100)
        }
        return false
    }

    fun sdrWhiteNits(): Double? {
        val target = target() ?: return null
        val level = header(GET_SDR_WHITE_LEVEL, 24, target)
        if (Api.INSTANCE.DisplayConfigGetDeviceInfo(level) != 0) return null
        return level.getInt(20).toUInt().toDouble() * 80.0 / 1000.0
    }

    private fun target(): Target? {
        val pathCount = IntByReference(0)
        val modeCount = IntByReference(0)
        if (Api.INSTANCE.GetDisplayConfigBufferSizes(QDC_ONLY_ACTIVE_PATHS, pathCount, modeCount) != 0) return null
        if (pathCount.value <= 0 || modeCount.value <= 0) return null
        val paths = Memory(PATH_BYTES * pathCount.value)
        val modes = Memory(MODE_BYTES * modeCount.value)
        if (Api.INSTANCE.QueryDisplayConfig(QDC_ONLY_ACTIVE_PATHS, pathCount, paths, modeCount, modes, null) != 0) return null
        for (i in 0 until pathCount.value) {
            val off = i * PATH_BYTES
            val source = Memory(84).apply {
                clear()
                setInt(0, GET_SOURCE_NAME)
                setInt(4, 84)
                setInt(8, paths.getInt(off))
                setInt(12, paths.getInt(off + 4))
                setInt(16, paths.getInt(off + 8))
            }
            if (Api.INSTANCE.DisplayConfigGetDeviceInfo(source) != 0) continue
            val gdiName = source.getWideString(20)
            if (!gdiName.equals(device, ignoreCase = true)) continue
            val num = paths.getInt(off + 48).toUInt().toDouble()
            val den = paths.getInt(off + 52).toUInt().toDouble()
            return Target(paths.getInt(off + 20), paths.getInt(off + 24), paths.getInt(off + 28), if (den > 0) num / den else null)
        }
        return null
    }

    private fun header(type: Int, size: Int, target: Target): Memory = Memory(size.toLong()).apply {
        clear()
        setInt(0, type)
        setInt(4, size)
        setInt(8, target.adapterLow)
        setInt(12, target.adapterHigh)
        setInt(16, target.id)
    }

    companion object {
        private const val DEVMODE_BYTES = 220
        private const val DM_SIZE = 68L
        private const val DM_FIELDS = 72L
        private const val DM_WIDTH = 172L
        private const val DM_HEIGHT = 176L
        private const val DM_DISPLAY_FLAGS = 180L
        private const val DM_FREQUENCY = 184L
        private const val DM_PELSWIDTH = 0x80000
        private const val DM_PELSHEIGHT = 0x100000
        private const val DM_DISPLAYFREQUENCY = 0x400000
        private const val DM_DISPLAYFLAGS = 0x200000
        private const val DM_INTERLACED = 0x2
        private const val ENUM_CURRENT_SETTINGS = -1
        private const val ENUM_REGISTRY_SETTINGS = -2
        private const val CDS_UPDATEREGISTRY = 0x1
        private const val CDS_FULLSCREEN = 0x4
        private const val CDS_NORESET = 0x10000000
        private const val DISP_CHANGE_SUCCESSFUL = 0
        private const val SDC_APPLY = 0x80
        private const val SDC_USE_DATABASE_CURRENT = 0xF
        private const val ADVANCED_COLOR_MODE_HDR = 2
        private const val PATH_BYTES = 72L
        private const val MODE_BYTES = 64L
        private const val QDC_ONLY_ACTIVE_PATHS = 2
        private const val GET_SOURCE_NAME = 1
        private const val GET_ADVANCED_COLOR_INFO = 9
        private const val SET_ADVANCED_COLOR_STATE = 10
        private const val GET_SDR_WHITE_LEVEL = 11
        private const val GET_ADVANCED_COLOR_INFO_2 = 15
        private const val SET_HDR_STATE = 16
        private const val MONITOR_DEFAULTTONEAREST = 2
        private const val HDR_WAIT_NANOS = 5_000_000_000L
        private val REGISTRY_RATES = setOf(24, 48, 60)
        private val NTSC_FLOORS = setOf(23, 29, 47, 59, 71, 89, 95, 119, 143, 164, 239, 359, 479)

        /** Converts a GDI integer floor frequency (e.g. 23 -> 23.976 Hz, 59 -> 59.94 Hz). */
        fun refreshOf(frequency: Int): Double =
            if (frequency in NTSC_FLOORS) (frequency + 1) / 1.001 else frequency.toDouble()

        fun primaryMode(): Pair<Int, Int>? {
            val mode = allocDevMode()
            if (!Api.INSTANCE.EnumDisplaySettingsExW(null, ENUM_CURRENT_SETTINGS, mode, 0)) return null
            return mode.getInt(DM_WIDTH) to mode.getInt(DM_HEIGHT)
        }

        fun forWindow(hwnd: Long): WindowsDisplay {
            val monitor = Api.INSTANCE.MonitorFromWindow(Pointer(hwnd), MONITOR_DEFAULTTONEAREST)
                ?: error("MonitorFromWindow returned null")
            val info = Memory(104).apply { clear(); setInt(0, 104) }
            check(Api.INSTANCE.GetMonitorInfoW(monitor, info)) { "GetMonitorInfoW failed" }
            return WindowsDisplay(info.getWideString(40))
        }

        private fun allocDevMode(): Memory = Memory(DEVMODE_BYTES.toLong()).apply {
            clear()
            setShort(DM_SIZE, DEVMODE_BYTES.toShort())
        }
    }

    private interface Api : StdCallLibrary {
        fun MonitorFromWindow(hwnd: Pointer, dwFlags: Int): Pointer?
        fun GetMonitorInfoW(hMonitor: Pointer, lpmi: Pointer): Boolean
        fun EnumDisplaySettingsExW(lpszDeviceName: WString?, iModeNum: Int, lpDevMode: Pointer, dwFlags: Int): Boolean
        fun ChangeDisplaySettingsExW(lpszDeviceName: WString?, lpDevMode: Pointer?, hwnd: Pointer?, dwflags: Int, lParam: Pointer?): Int
        fun GetDisplayConfigBufferSizes(flags: Int, numPathArrayElements: IntByReference, numModeInfoArrayElements: IntByReference): Int
        fun QueryDisplayConfig(
            flags: Int,
            numPathArrayElements: IntByReference,
            pathArray: Pointer,
            numModeInfoArrayElements: IntByReference,
            modeInfoArray: Pointer,
            currentTopologyId: Pointer?,
        ): Int
        fun DisplayConfigGetDeviceInfo(requestPacket: Pointer): Int
        fun DisplayConfigSetDeviceInfo(setPacket: Pointer): Int
        fun SetDisplayConfig(numPathArrayElements: Int, pathArray: Pointer?, numModeInfoArrayElements: Int, modeInfoArray: Pointer?, flags: Int): Int

        companion object {
            val INSTANCE: Api = Native.load("user32", Api::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }
}
