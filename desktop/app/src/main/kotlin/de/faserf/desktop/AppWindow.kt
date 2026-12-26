// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import de.faserf.desktop.shell.Win32BackdropType
import de.faserf.desktop.shell.Win32DesktopChrome
import de.faserf.desktop.shell.Win32WindowCorner
import de.faserf.desktop.windows.PlacementRect
import de.faserf.desktop.windows.clampBoundsToMonitors
import dev.composedcomp.DirectCompositionCloseReason
import dev.composedcomp.DirectCompositionConfig
import dev.composedcomp.DirectCompositionWindowScope
import dev.composedcomp.DirectCompositionWindowState
import dev.composedcomp.UnsafeNativeHandleApi
import dev.composedcomp.WindowPlacementMode
import dev.composedcomp.runDirectCompositionWindow
import kotlinx.coroutines.flow.filter
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import kotlin.math.roundToInt

private val isWindowsOs = System.getProperty("os.name").startsWith("Windows")

/**
 * Native Windows 11 DirectComposition host window (`compose-dcomp`) with Win32 DWM chrome
 * (immersive dark title bar, rounded corners, Mica backdrop, and multi-resolution `.ico` icon).
 */
@OptIn(UnsafeNativeHandleApi::class)
internal class AppWindow(
    initialTitle: String = "Smart Home Launcher",
    private val appId: String = "FaserF.SmartHomeLauncher",
) {
    val state = DirectCompositionWindowState(initialTitle = initialTitle)

    private val ready = CompletableFuture<DirectCompositionWindowScope>()
    private val ended = CountDownLatch(1)
    private val slot = mutableStateOf<@Composable () -> Unit>({})
    private var beforeFullscreen = WindowPlacementMode.Normal
    @Volatile private var restoresTo = WindowPlacementMode.Normal
    @Volatile var onClose: (DirectCompositionCloseReason) -> Unit = { close() }
    @Volatile var closing = false
        private set

    val isFullscreen: Boolean
        get() = state.placementMode == WindowPlacementMode.Fullscreen ||
            (state.placementMode == WindowPlacementMode.Minimized && restoresTo == WindowPlacementMode.Fullscreen)

    fun setContent(content: @Composable () -> Unit) {
        slot.value = content
    }

    fun run(
        widthDp: Int = 1280,
        heightDp: Int = 780,
        startHidden: Boolean = false,
        restoredBounds: PlacementRect? = null,
        content: @Composable () -> Unit,
    ) {
        slot.value = content
        val fit = if (isWindowsOs) runCatching { Win32WorkArea.fit(widthDp, heightDp) }.getOrNull() else null
        val rawX = restoredBounds?.left ?: fit?.x ?: Int.MIN_VALUE
        val rawY = restoredBounds?.top ?: fit?.y ?: Int.MIN_VALUE
        val rawW = restoredBounds?.width ?: fit?.widthDp ?: widthDp
        val rawH = restoredBounds?.height ?: fit?.heightDp ?: heightDp
        val clamped = if (rawX != Int.MIN_VALUE && rawY != Int.MIN_VALUE) {
            runCatching {
                clampBoundsToMonitors(
                    x = rawX,
                    y = rawY,
                    width = rawW,
                    height = rawH,
                    minWidth = minOf(900, rawW),
                    minHeight = minOf(600, rawH),
                )
            }.getOrNull()
        } else {
            null
        }
        val dcompNative = System.getProperty("compose.application.resources.dir")?.let { resources ->
            val candidate = Path.of(resources, "dcomp", if (isWindowsOs) "dcomp_host.dll" else "libdcomp_host.so")
            candidate.takeIf { Files.isRegularFile(it) }
        }
        val config = DirectCompositionConfig(
            widthDp = clamped?.width ?: rawW,
            heightDp = clamped?.height ?: rawH,
            x = clamped?.left ?: rawX,
            y = clamped?.top ?: rawY,
            appId = appId,
            nativeLibraryPath = dcompNative,
        )
        try {
            runDirectCompositionWindow(
                state = state,
                config = config,
                exceptionHandler = { err ->
                    DesktopLog.e("AppWindow", err) { "Unhandled UI frame exception" }
                },
                onCloseRequest = { reason -> onClose(reason) },
                onReady = { scope ->
                    val scale = state.dpiScale
                    state.setMinMaxSizePx(
                        (minOf(900, config.widthDp) * scale).roundToInt(),
                        (minOf(600, config.heightDp) * scale).roundToInt(),
                    )
                    applyNativeChrome(scope)
                    if (startHidden) {
                        state.isVisible = false
                    }
                    ready.complete(scope)
                },
            ) {
                slot.value()
                LaunchedEffect(Unit) {
                    snapshotFlow { state.placementMode }
                        .filter { it != WindowPlacementMode.Minimized }
                        .collect { restoresTo = it }
                }
            }
        } finally {
            ready.completeExceptionally(IllegalStateException("AppWindow closed"))
            ended.countDown()
        }
    }

    @Composable
    fun SyncDarkTitleBar(isDark: Boolean) {
        SideEffect {
            state.darkTitleBar = isDark
            if (ready.isDone && !ready.isCompletedExceptionally) {
                runCatching {
                    Win32DesktopChrome.setImmersiveDarkMode(ready.join().nativeSurfaceHandle, isDark)
                }
            }
        }
    }

    fun show() {
        ready.thenAccept { scope ->
            scope.runOnUiThread {
                if (closing) return@runOnUiThread
                state.isVisible = true
                if (state.placementMode == WindowPlacementMode.Minimized) {
                    state.placementMode = restoresTo
                }
                state.bringToFront()
            }
        }
    }

    fun hide() {
        ready.thenAccept { scope ->
            scope.runOnUiThread {
                if (!closing) state.isVisible = false
            }
        }
    }

    fun toggleFullscreen() {
        ready.thenAccept { scope ->
            scope.runOnUiThread {
                if (closing) return@runOnUiThread
                val enter = !isFullscreen
                if (enter) {
                    beforeFullscreen = state.placementMode
                        .takeIf { it == WindowPlacementMode.Maximized } ?: WindowPlacementMode.Normal
                }
                val mode = if (enter) WindowPlacementMode.Fullscreen else beforeFullscreen
                restoresTo = mode
                state.placementMode = mode
            }
        }
    }

    fun close() {
        closing = true
        ready.thenAccept { scope -> scope.runOnUiThread(state::close) }
    }

    private fun applyNativeChrome(scope: DirectCompositionWindowScope) {
        state.darkTitleBar = true
        if (isWindowsOs) {
            val hwnd = scope.nativeSurfaceHandle
            Win32DesktopChrome.applyWindows11Chrome(
                hwnd = hwnd,
                darkMode = true,
                corner = Win32WindowCorner.ROUND,
                backdrop = Win32BackdropType.MICA,
            )
            resolveBrandIconPath("SmartHomeLauncher.ico")?.let { ico ->
                Win32DesktopChrome.setWindowIconFromIco(hwnd, ico)
            }
        }
        applyBgraIconFallback(scope)
    }

    private fun applyBgraIconFallback(scope: DirectCompositionWindowScope) {
        val png = AppWindow::class.java.getResource("/icons/SmartHomeLauncher.png") ?: return
        Thread({
            runCatching {
                val image = Image.makeFromEncoded(png.readBytes())
                val info = ImageInfo(image.width, image.height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
                val bitmap = Bitmap().apply { allocPixels(info) }
                if (!image.readPixels(bitmap, 0, 0)) return@runCatching
                val pixels = bitmap.readPixels(info) ?: return@runCatching
                scope.runOnUiThread { if (!closing) state.setIconBgra(pixels, info.width, info.height) }
            }
        }, "shl-window-icon").apply { isDaemon = true }.start()
    }

    companion object {
        internal fun resolveBrandIconPath(fileName: String): Path? {
            System.getProperty("compose.application.resources.dir")?.let { resources ->
                val candidate = Path.of(resources, "icons", fileName)
                if (Files.isRegularFile(candidate)) return candidate
            }
            val devCandidate = Path.of("desktop", "app", "icons", fileName)
            if (Files.isRegularFile(devCandidate)) return devCandidate
            val localCandidate = Path.of("icons", fileName)
            if (Files.isRegularFile(localCandidate)) return localCandidate
            val resource = AppWindow::class.java.getResource("/icons/$fileName") ?: return null
            return runCatching {
                val target = DesktopCache.dataDirectory().resolve("icons").resolve(fileName)
                Files.createDirectories(target.parent)
                if (!Files.isRegularFile(target)) {
                    resource.openStream().use { input -> Files.copy(input, target) }
                }
                target
            }.getOrNull()
        }
    }
}

private object Win32WorkArea {
    class Fit(val widthDp: Int, val heightDp: Int, val x: Int, val y: Int)

    private const val SPI_GETWORKAREA = 0x0030
    private const val STYLE = 0x00CF0000
    private const val EX_STYLE = 0x00200000

    private val linker = Linker.nativeLinker()
    private val user32 = SymbolLookup.libraryLookup("user32", Arena.global())
    private val systemParametersInfoW = linker.downcallHandle(
        user32.find("SystemParametersInfoW").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT),
    )
    private val getDpiForSystem = linker.downcallHandle(
        user32.find("GetDpiForSystem").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT),
    )
    private val adjustWindowRectExForDpi = linker.downcallHandle(
        user32.find("AdjustWindowRectExForDpi").orElseThrow(),
        FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT),
    )

    fun fit(widthDp: Int, heightDp: Int): Fit = Arena.ofConfined().use { arena ->
        val work = arena.allocate(16L, 4L)
        check((systemParametersInfoW.invokeExact(SPI_GETWORKAREA, 0, work, 0) as Int) != 0)
        val left = work.get(JAVA_INT, 0L)
        val top = work.get(JAVA_INT, 4L)
        val right = work.get(JAVA_INT, 8L)
        val bottom = work.get(JAVA_INT, 12L)
        val dpi = getDpiForSystem.invokeExact() as Int
        val scale = dpi / 96f
        val frame = arena.allocate(16L, 4L)
        check((adjustWindowRectExForDpi.invokeExact(frame, STYLE, 0, EX_STYLE, dpi) as Int) != 0)
        val frameW = frame.get(JAVA_INT, 8L) - frame.get(JAVA_INT, 0L)
        val frameH = frame.get(JAVA_INT, 12L) - frame.get(JAVA_INT, 4L)
        val ratio = minOf(1f, (right - left - frameW) / (widthDp * scale), (bottom - top - frameH) / (heightDp * scale))
        val w = (widthDp * ratio).roundToInt()
        val h = (heightDp * ratio).roundToInt()
        val outerW = (w * scale).roundToInt() + frameW
        val outerH = (h * scale).roundToInt() + frameH
        Fit(w, h, left + (right - left - outerW) / 2, top + (bottom - top - outerH) / 2)
    }
}
