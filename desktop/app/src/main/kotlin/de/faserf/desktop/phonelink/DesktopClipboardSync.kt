// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.phonelink

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.security.MessageDigest
import javax.imageio.ImageIO

/**
 * Opt-in bidirectional clipboard sync with SHA-256 loop suppression plus image-to-clipboard copy.
 */
class DesktopClipboardSync(
    private val onLocalTextChanged: (String) -> Unit,
    private val onLocalImageChanged: (ByteArray) -> Unit = {},
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    @Volatile private var lastHash: String = ""
    @Volatile var enabled: Boolean = false
        private set

    fun setEnabled(enable: Boolean) {
        enabled = enable
        if (enable && pollJob == null) {
            pollJob = scope.launch {
                while (isActive) {
                    if (enabled) checkLocalClipboard()
                    delay(1_500L)
                }
            }
        } else if (!enable) {
            pollJob?.cancel()
            pollJob = null
        }
    }

    fun applyRemoteText(text: String) {
        val hash = sha256(text)
        if (hash == lastHash) return
        lastHash = hash
        if (GraphicsEnvironment.isHeadless()) return
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }.onFailure { err ->
            DesktopLog.d(TAG) { "Failed writing local clipboard: ${err.message}" }
        }
    }

    internal fun checkTextCandidate(text: String): Boolean {
        if (text.isBlank()) return false
        val hash = sha256(text)
        if (hash == lastHash) return false
        lastHash = hash
        onLocalTextChanged(text)
        return true
    }

    private fun checkLocalClipboard() {
        if (GraphicsEnvironment.isHeadless()) return
        runCatching {
            val cb = Toolkit.getDefaultToolkit().systemClipboard
            if (cb.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
                val img = cb.getData(DataFlavor.imageFlavor) as? Image
                if (img != null) {
                    val png = encodeImageToPng(img)
                    if (png != null && png.isNotEmpty()) {
                        val hash = sha256Bytes(png)
                        if (hash != lastHash) {
                            lastHash = hash
                            onLocalImageChanged(png)
                        }
                        return
                    }
                }
            }
            if (cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                val txt = cb.getData(DataFlavor.stringFlavor) as? String ?: return
                checkTextCandidate(txt)
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "Clipboard read skipped: ${err.message}" }
        }
    }

    private fun encodeImageToPng(img: Image): ByteArray? = runCatching {
        val w = img.getWidth(null)
        val h = img.getHeight(null)
        if (w <= 0 || h <= 0) return null
        val buffered = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = buffered.createGraphics()
        g.drawImage(img, 0, 0, null)
        g.dispose()
        java.io.ByteArrayOutputStream().use { out ->
            ImageIO.write(buffered, "png", out)
            out.toByteArray()
        }
    }.getOrNull()

    override fun close() {
        pollJob?.cancel()
        scope.cancel()
    }

    companion object {
        private const val TAG = "DesktopClipboardSync"

        fun sha256(text: String): String = sha256Bytes(text.toByteArray(Charsets.UTF_8))

        private fun sha256Bytes(bytes: ByteArray): String {
            val md = MessageDigest.getInstance("SHA-256")
            return md.digest(bytes).joinToString("") { "%02x".format(it) }
        }

        fun copyImageBytesToClipboard(bytes: ByteArray): Boolean {
            if (GraphicsEnvironment.isHeadless() || bytes.isEmpty()) return false
            return runCatching {
                val img = ImageIO.read(ByteArrayInputStream(bytes)) ?: return false
                val transferable = object : Transferable {
                    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)
                    override fun isDataFlavorSupported(flavor: DataFlavor): Boolean = flavor == DataFlavor.imageFlavor
                    override fun getTransferData(flavor: DataFlavor): Any {
                        if (flavor != DataFlavor.imageFlavor) throw UnsupportedFlavorException(flavor)
                        return img as Image
                    }
                }
                Toolkit.getDefaultToolkit().systemClipboard.setContents(transferable, null)
                true
            }.onFailure { err ->
                DesktopLog.w(TAG, err) { "Failed copying image to clipboard" }
            }.getOrDefault(false)
        }
    }
}
