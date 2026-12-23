package de.faserf.desktop.windows

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.win32.StdCallLibrary
import com.sun.jna.win32.W32APIOptions
import de.faserf.desktop.DesktopLog
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Window placement modes persisted across launches. */
enum class WindowPlacementMode { Normal, Maximized, Minimized, Fullscreen }

/** Cross-layer snapshot of window bounds and mode. */
data class WindowPlacementSnapshot(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val mode: WindowPlacementMode,
)

/** Returns true when the window is fullscreen or minimized directly from fullscreen. */
fun showsFullscreen(current: WindowPlacementMode, previousNonMinimized: WindowPlacementMode): Boolean =
    current == WindowPlacementMode.Fullscreen ||
        (current == WindowPlacementMode.Minimized && previousNonMinimized == WindowPlacementMode.Fullscreen)

/** Win32 `RECT`. */
data class PlacementRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun offset(dx: Int, dy: Int) = PlacementRect(left + dx, top + dy, right + dx, bottom + dy)
}

/** Monitor full bounds and work area (excluding taskbar) in screen coordinates. */
data class PlacementMonitor(val bounds: PlacementRect, val work: PlacementRect)

/**
 * Win32 `WINDOWPLACEMENT` (44 bytes little-endian) serialized to `HKCU\Software\FaserF\SmartHomeLauncher\WindowPlacement`.
 */
data class WindowPlacement(
    val flags: Int,
    val showCmd: Int,
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int,
    val normal: PlacementRect,
) {
    val maximized: Boolean get() = showCmd == SW_SHOWMAXIMIZED || (flags and WPF_RESTORETOMAXIMIZED) != 0

    fun snapshot() = WindowPlacementSnapshot(
        left = normal.left,
        top = normal.top,
        width = normal.width,
        height = normal.height,
        mode = if (maximized) WindowPlacementMode.Maximized else WindowPlacementMode.Normal,
    )

    fun encode(): ByteArray = ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN).apply {
        putInt(SIZE)
        putInt(flags)
        putInt(showCmd)
        putInt(minX)
        putInt(minY)
        putInt(maxX)
        putInt(maxY)
        putInt(normal.left)
        putInt(normal.top)
        putInt(normal.right)
        putInt(normal.bottom)
    }.array()

    companion object {
        const val SIZE = 44
        const val SW_SHOWMAXIMIZED = 3
        const val WPF_RESTORETOMAXIMIZED = 2

        fun decode(bytes: ByteArray): WindowPlacement? {
            if (bytes.size != SIZE) return null
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            b.getInt()
            return WindowPlacement(
                flags = b.getInt(),
                showCmd = b.getInt(),
                minX = b.getInt(),
                minY = b.getInt(),
                maxX = b.getInt(),
                maxY = b.getInt(),
                normal = PlacementRect(b.getInt(), b.getInt(), b.getInt(), b.getInt()),
            ).takeIf { it.normal.width > 0 && it.normal.height > 0 }
        }

        /** Converts an Aero Snap arranged window's screen rect into its monitor's workspace coordinates. */
        fun arranged(placement: WindowPlacement, windowRect: PlacementRect, monitor: PlacementMonitor): WindowPlacement =
            placement.copy(
                normal = windowRect.offset(monitor.bounds.left - monitor.work.left, monitor.bounds.top - monitor.work.top),
            )
    }
}

/** Manages borderless fullscreen toggling and persistent window/monitor bounds via JNA `user32.dll`. */
class WindowsWindowPlacement(
    private val hwndProvider: () -> Long,
    private val isFullscreen: () -> Boolean,
) {
    private var beforeFullscreen: WindowPlacement? = null
    private var savedStyle: Int = 0

    fun fullscreenChanging(entering: Boolean) {
        val hwnd = hwndProvider()
        if (hwnd == 0L) return
        if (entering) {
            beforeFullscreen = query(hwnd)
            enterBorderlessFullscreen(hwnd)
        } else {
            exitBorderlessFullscreen(hwnd)
            beforeFullscreen = null
        }
    }

    fun saveOnClose() {
        val hwnd = hwndProvider()
        if (hwnd == 0L) return
        val before = beforeFullscreen
        if (isFullscreen() && before != null) {
            write(before)
        } else if (Win32Placement.isVisible(hwnd)) {
            query(hwnd)?.let(::write)
        }
    }

    private fun enterBorderlessFullscreen(hwnd: Long) {
        val monitor = Win32Placement.monitorOf(hwnd) ?: return
        val ptr = WinDef.HWND(Pointer(hwnd))
        savedStyle = Win32Placement.Api.INSTANCE.GetWindowLongW(ptr, GWL_STYLE)
        Win32Placement.Api.INSTANCE.SetWindowLongW(ptr, GWL_STYLE, savedStyle and WS_OVERLAPPEDWINDOW.inv())
        val b = monitor.bounds
        Win32Placement.Api.INSTANCE.SetWindowPos(ptr, null, b.left, b.top, b.width, b.height, SWP_NOZORDER or SWP_FRAMECHANGED)
    }

    private fun exitBorderlessFullscreen(hwnd: Long) {
        val ptr = WinDef.HWND(Pointer(hwnd))
        if (savedStyle != 0) {
            Win32Placement.Api.INSTANCE.SetWindowLongW(ptr, GWL_STYLE, savedStyle)
        }
        val prev = beforeFullscreen ?: return
        val monitor = Win32Placement.monitorOf(hwnd)
        val dx = if (monitor != null) monitor.work.left - monitor.bounds.left else 0
        val dy = if (monitor != null) monitor.work.top - monitor.bounds.top else 0
        val r = prev.normal.offset(dx, dy)
        Win32Placement.Api.INSTANCE.SetWindowPos(ptr, null, r.left, r.top, r.width, r.height, SWP_NOZORDER or SWP_FRAMECHANGED)
    }

    private fun query(hwnd: Long): WindowPlacement? {
        val placement = Win32Placement.get(hwnd) ?: return null
        if (!Win32Placement.isArranged(hwnd)) return placement
        val rect = Win32Placement.windowRect(hwnd) ?: return placement
        val monitor = Win32Placement.monitorOf(hwnd) ?: return placement
        return WindowPlacement.arranged(placement, rect, monitor)
    }

    private fun write(placement: WindowPlacement) {
        if (!WindowsRegistry.setBinary(WindowsRegistry.Root.CURRENT_USER, KEY, VALUE, placement.encode())) {
            DesktopLog.w("WindowPlacement") { "Window placement could not be persisted" }
        }
    }

    companion object {
        const val KEY = "Software\\FaserF\\SmartHomeLauncher"
        const val VALUE = "WindowPlacement"
        private const val GWL_STYLE = -16
        private const val WS_OVERLAPPEDWINDOW = 0x00CF0000
        private const val SWP_NOZORDER = 0x0004
        private const val SWP_FRAMECHANGED = 0x0020

        fun saved(): WindowPlacementSnapshot? = try {
            WindowsRegistry.binary(WindowsRegistry.Root.CURRENT_USER, KEY, VALUE)
                ?.let(WindowPlacement::decode)
                ?.snapshot()
        } catch (e: IllegalStateException) {
            DesktopLog.w("WindowPlacement", e) { "Saved window placement could not be read" }
            null
        }
    }
}

private object Win32Placement {
    private const val MONITOR_DEFAULTTONEAREST = 2
    private const val MONITORINFO_SIZE = 40

    fun get(hwnd: Long): WindowPlacement? {
        val buffer = Memory(WindowPlacement.SIZE.toLong()).apply {
            clear()
            setInt(0, WindowPlacement.SIZE)
        }
        return if (Api.INSTANCE.GetWindowPlacement(WinDef.HWND(Pointer(hwnd)), buffer)) {
            WindowPlacement.decode(buffer.getByteArray(0, WindowPlacement.SIZE))
        } else {
            null
        }
    }

    fun isVisible(hwnd: Long): Boolean = Api.INSTANCE.IsWindowVisible(WinDef.HWND(Pointer(hwnd)))

    fun isArranged(hwnd: Long): Boolean {
        val ptr = WinDef.HWND(Pointer(hwnd))
        if (Api.INSTANCE.IsIconic(ptr) || Api.INSTANCE.IsZoomed(ptr)) return false
        return try {
            Api.INSTANCE.IsWindowArranged(ptr)
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    fun windowRect(hwnd: Long): PlacementRect? {
        val rect = Memory(16)
        return if (Api.INSTANCE.GetWindowRect(WinDef.HWND(Pointer(hwnd)), rect)) rect.toRect(0) else null
    }

    fun monitorOf(hwnd: Long): PlacementMonitor? {
        val monitor = Api.INSTANCE.MonitorFromWindow(WinDef.HWND(Pointer(hwnd)), MONITOR_DEFAULTTONEAREST) ?: return null
        val info = Memory(MONITORINFO_SIZE.toLong()).apply {
            clear()
            setInt(0, MONITORINFO_SIZE)
        }
        return if (Api.INSTANCE.GetMonitorInfoW(monitor, info)) {
            PlacementMonitor(info.toRect(4), info.toRect(20))
        } else {
            null
        }
    }

    private fun Memory.toRect(offset: Long) =
        PlacementRect(getInt(offset), getInt(offset + 4), getInt(offset + 8), getInt(offset + 12))

    interface Api : StdCallLibrary {
        fun GetWindowPlacement(hwnd: WinDef.HWND, lpwndpl: Pointer): Boolean
        fun IsWindowVisible(hwnd: WinDef.HWND): Boolean
        fun IsIconic(hwnd: WinDef.HWND): Boolean
        fun IsZoomed(hwnd: WinDef.HWND): Boolean
        fun IsWindowArranged(hwnd: WinDef.HWND): Boolean
        fun GetWindowRect(hwnd: WinDef.HWND, lpRect: Pointer): Boolean
        fun MonitorFromWindow(hwnd: WinDef.HWND, dwFlags: Int): Pointer?
        fun GetMonitorInfoW(hMonitor: Pointer, lpmi: Pointer): Boolean
        fun GetWindowLongW(hwnd: WinDef.HWND, nIndex: Int): Int
        fun SetWindowLongW(hwnd: WinDef.HWND, nIndex: Int, dwNewLong: Int): Int
        fun SetWindowPos(hwnd: WinDef.HWND, insertAfter: WinDef.HWND?, x: Int, y: Int, cx: Int, cy: Int, flags: Int): Boolean

        companion object {
            val INSTANCE: Api = Native.load("user32", Api::class.java, W32APIOptions.DEFAULT_OPTIONS)
        }
    }
}
