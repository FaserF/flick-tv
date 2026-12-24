// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ambilight

import java.awt.GraphicsEnvironment
import java.awt.RenderingHints
import java.awt.Robot
import java.awt.image.BufferedImage

data class DesktopMonitorInfo(
    val index: Int,
    val label: String,
    val width: Int,
    val height: Int,
)

data class CapturedDesktopFrame(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
)

/**
 * Pure-JVM screen enumerator and fast downscaled frame capture for Windows Desktop Ambilight.
 * Gracefully returns empty results in headless Linux CI environments.
 */
object WindowsScreenCapture {
    private const val SAMPLE_WIDTH = 96
    private const val SAMPLE_HEIGHT = 54

    fun listMonitors(): List<DesktopMonitorInfo> {
        if (GraphicsEnvironment.isHeadless()) return emptyList()
        return runCatching {
            val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            devices.mapIndexed { idx, dev ->
                val bounds = dev.defaultConfiguration.bounds
                DesktopMonitorInfo(
                    index = idx,
                    label = "Display ${idx + 1} (${bounds.width}×${bounds.height})",
                    width = bounds.width,
                    height = bounds.height,
                )
            }
        }.getOrDefault(emptyList())
    }

    fun captureFrame(monitorIndex: Int = 0): CapturedDesktopFrame? {
        if (GraphicsEnvironment.isHeadless()) return null
        return runCatching {
            val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices
            if (devices.isEmpty()) return null
            val device = devices[monitorIndex.coerceIn(0, devices.lastIndex)]
            val bounds = device.defaultConfiguration.bounds
            val raw: BufferedImage = Robot(device).createScreenCapture(bounds)
            val scaled = BufferedImage(SAMPLE_WIDTH, SAMPLE_HEIGHT, BufferedImage.TYPE_INT_RGB)
            val g = scaled.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(raw, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT, null)
            g.dispose()
            val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
            scaled.getRGB(0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT, pixels, 0, SAMPLE_WIDTH)
            CapturedDesktopFrame(pixels, SAMPLE_WIDTH, SAMPLE_HEIGHT)
        }.getOrNull()
    }
}
