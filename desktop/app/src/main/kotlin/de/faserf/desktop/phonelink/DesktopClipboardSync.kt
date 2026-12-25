// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.phonelink

import de.faserf.cast.continuity.ClipboardFilterResult
import de.faserf.cast.continuity.ClipboardPrivacyFilter
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.awt.Component
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetAdapter
import java.awt.dnd.DropTargetDropEvent
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import javax.imageio.ImageIO

/** Single searchable entry stored in the 20-item Clipboard 2.0 history ring buffer. */
data class ClipboardHistoryEntry(
    val id: String = UUID.randomUUID().toString(),
    val text: String = "",
    val kind: String = KIND_TEXT,
    val sourceDevice: String = "local",
    val mimeType: String = "text/plain",
    val imageBytes: ByteArray? = null,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is ClipboardHistoryEntry && id == other.id && text == other.text && kind == other.kind)

    override fun hashCode(): Int = id.hashCode()

    companion object {
        const val KIND_TEXT = "text"
        const val KIND_IMAGE = "image"
        const val KIND_URL = "url"
    }
}

/** Result returned by [DesktopClipboardSync.uploadDropFile] after FaserF Drop transfer. */
data class FileDropUploadResult(
    val ok: Boolean,
    val downloadUrl: String = "",
    val fileName: String = "",
    val sizeBytes: Long = 0L,
    val token: String = "",
    val error: String = "",
)

/**
 * Bidirectional Clipboard 2.0 sync with [ClipboardPrivacyFilter], SHA-256 loop suppression,
 * 20-item searchable history, image sync, and FaserF Drop file upload + drag-and-drop hook.
 */
class DesktopClipboardSync(
    private val onLocalTextChanged: (String) -> Unit,
    private val onLocalImageChanged: (ByteArray) -> Unit = {},
    private val onBlockedByPrivacy: (ClipboardFilterResult) -> Unit = {},
    private val onFileDropped: (List<File>) -> Unit = {},
    private val kidsModeProvider: () -> Boolean = { false },
    private val httpClient: OkHttpClient = OkHttpClient(),
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pollLock = Any()
    private var pollJob: Job? = null
    @Volatile private var lastHash: String = ""
    @Volatile private var lastImageKey: String? = null
    @Volatile private var lastImageRef: java.lang.ref.WeakReference<Image>? = null
    @Volatile private var lastImageDims: Pair<Int, Int> = 0 to 0
    @Volatile var enabled: Boolean = false
        private set

    private val _history = MutableStateFlow<List<ClipboardHistoryEntry>>(emptyList())
    val history: StateFlow<List<ClipboardHistoryEntry>> = _history.asStateFlow()

    private val _lastBlockedReason = MutableStateFlow<String?>(null)
    val lastBlockedReason: StateFlow<String?> = _lastBlockedReason.asStateFlow()

    fun setEnabled(enable: Boolean) {
        synchronized(pollLock) {
            enabled = enable
            if (enable && pollJob?.isActive != true) {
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
    }

    fun applyRemoteText(text: String, sourceDevice: String = "remote"): Boolean {
        val filter = ClipboardPrivacyFilter.evaluate(text, isSensitive = false, kidsMode = kidsModeProvider())
        if (!filter.allowed) {
            _lastBlockedReason.value = filter.reason
            onBlockedByPrivacy(filter)
            return false
        }
        val hash = sha256(text)
        if (hash == lastHash) return false
        lastHash = hash
        recordHistory(
            ClipboardHistoryEntry(
                text = text,
                kind = if (looksLikeUrl(text)) ClipboardHistoryEntry.KIND_URL else ClipboardHistoryEntry.KIND_TEXT,
                sourceDevice = sourceDevice,
            ),
        )
        if (GraphicsEnvironment.isHeadless()) return true
        return runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            true
        }.onFailure { err ->
            DesktopLog.d(TAG) { "Failed writing local clipboard: ${err.message}" }
        }.getOrDefault(false)
    }

    fun applyRemoteImage(bytes: ByteArray, sourceDevice: String = "remote", mimeType: String = "image/png"): Boolean {
        if (bytes.isEmpty()) return false
        val hash = sha256Bytes(bytes)
        if (hash == lastHash) return false
        lastHash = hash
        recordHistory(
            ClipboardHistoryEntry(
                text = "[Image ${bytes.size / 1024} KB]",
                kind = ClipboardHistoryEntry.KIND_IMAGE,
                sourceDevice = sourceDevice,
                mimeType = mimeType,
                imageBytes = bytes,
            ),
        )
        return copyImageBytesToClipboard(bytes)
    }

    fun evaluatePrivacy(text: String, isSensitive: Boolean = false): ClipboardFilterResult =
        ClipboardPrivacyFilter.evaluate(text, isSensitive = isSensitive, kidsMode = kidsModeProvider())

    internal fun checkTextCandidate(text: String, isSensitive: Boolean = false): Boolean {
        if (text.isBlank()) return false
        val filter = evaluatePrivacy(text, isSensitive = isSensitive)
        if (!filter.allowed) {
            _lastBlockedReason.value = filter.reason
            onBlockedByPrivacy(filter)
            return false
        }
        val hash = sha256(text)
        if (hash == lastHash) return false
        lastHash = hash
        _lastBlockedReason.value = null
        recordHistory(
            ClipboardHistoryEntry(
                text = text,
                kind = if (looksLikeUrl(text)) ClipboardHistoryEntry.KIND_URL else ClipboardHistoryEntry.KIND_TEXT,
                sourceDevice = "local",
            ),
        )
        onLocalTextChanged(text)
        return true
    }

    fun searchHistory(query: String): List<ClipboardHistoryEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return _history.value
        return _history.value.filter {
            it.text.lowercase().contains(q) || it.sourceDevice.lowercase().contains(q) || it.kind.lowercase().contains(q)
        }
    }

    fun pasteFromHistory(entry: ClipboardHistoryEntry): Boolean {
        return if (entry.kind == ClipboardHistoryEntry.KIND_IMAGE && entry.imageBytes != null) {
            copyImageBytesToClipboard(entry.imageBytes)
        } else {
            lastHash = sha256(entry.text)
            if (GraphicsEnvironment.isHeadless()) return true
            runCatching {
                Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(entry.text), null)
                true
            }.getOrDefault(false)
        }
    }

    fun clearHistory() {
        _history.value = emptyList()
    }

    /** Uploads a file to the hub `/api/v1/handoff/file` FaserF Drop endpoint. */
    suspend fun uploadDropFile(
        baseUrl: String,
        authToken: String,
        file: File,
        sourceDeviceId: String,
        targetIds: List<String> = emptyList(),
    ): FileDropUploadResult = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isBlank()) return@withContext FileDropUploadResult(false, error = "Hub URL not configured")
        if (!file.isFile) return@withContext FileDropUploadResult(false, error = "File does not exist: ${file.name}")
        val mime = runCatching { Files.probeContentType(file.toPath()) }.getOrNull() ?: "application/octet-stream"
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", file.name, file.asRequestBody(mime.toMediaTypeOrNull()))
            .addFormDataPart("source_device_id", sourceDeviceId)
            .addFormDataPart("target_ids", targetIds.joinToString(","))
            .build()
        val req = Request.Builder()
            .url("$cleanBase/api/v1/handoff/file")
            .post(body)
            .apply { if (authToken.isNotBlank()) header("Authorization", "Bearer $authToken") }
            .build()
        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use FileDropUploadResult(false, error = "Upload failed (HTTP ${resp.code})")
                }
                val json = if (raw.isNotBlank()) JSONObject(raw) else JSONObject()
                FileDropUploadResult(
                    ok = json.optBoolean("ok", true),
                    downloadUrl = json.optString("download_url", ""),
                    fileName = json.optString("file_name", file.name),
                    sizeBytes = json.optLong("size_bytes", file.length()),
                    token = json.optString("token", ""),
                )
            }
        }.getOrElse { err ->
            DesktopLog.w(TAG, err) { "File drop upload failed for ${file.name}" }
            FileDropUploadResult(false, error = err.message ?: "Upload failed")
        }
    }

    /** Installs an AWT drag-and-drop listener on [component] forwarding dropped files to [onFileDropped]. */
    fun attachFileDropTarget(component: Component): DropTarget {
        return DropTarget(
            component,
            DnDConstants.ACTION_COPY,
            object : DropTargetAdapter() {
                override fun drop(dtde: DropTargetDropEvent) {
                    runCatching {
                        dtde.acceptDrop(DnDConstants.ACTION_COPY)
                        val transferable = dtde.transferable
                        if (transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                            @Suppress("UNCHECKED_CAST")
                            val files = (transferable.getTransferData(DataFlavor.javaFileListFlavor) as? List<File>)
                                .orEmpty()
                                .filter { it.isFile }
                            if (files.isNotEmpty()) onFileDropped(files)
                            dtde.dropComplete(true)
                        } else {
                            dtde.dropComplete(false)
                        }
                    }.onFailure { err ->
                        DesktopLog.w(TAG, err) { "Drag-and-drop file handling failed" }
                        dtde.dropComplete(false)
                    }
                }
            },
        )
    }

    private fun recordHistory(entry: ClipboardHistoryEntry) {
        val deduped = _history.value.filterNot {
            it.kind == entry.kind && it.text == entry.text && entry.kind != ClipboardHistoryEntry.KIND_IMAGE
        }
        _history.value = (listOf(entry) + deduped).take(MAX_HISTORY_ITEMS)
    }

    private fun checkLocalClipboard() {
        if (GraphicsEnvironment.isHeadless()) return
        runCatching {
            val cb = Toolkit.getDefaultToolkit().systemClipboard
            if (cb.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
                val img = cb.getData(DataFlavor.imageFlavor) as? Image
                if (img != null) {
                    val w = img.getWidth(null)
                    val h = img.getHeight(null)
                    val fastKey = fastImageKey(img, w, h)
                    val sameImage = if (fastKey != null) {
                        fastKey == lastImageKey
                    } else {
                        w > 0 && h > 0 && lastImageRef?.get() === img && lastImageDims == (w to h)
                    }
                    if (sameImage) return
                    val png = encodeImageToPng(img)
                    if (png != null && png.isNotEmpty()) {
                        lastImageKey = fastKey
                        lastImageRef = java.lang.ref.WeakReference(img)
                        lastImageDims = w to h
                        val hash = sha256Bytes(png)
                        if (hash != lastHash) {
                            lastHash = hash
                            recordHistory(
                                ClipboardHistoryEntry(
                                    text = "[Image ${png.size / 1024} KB]",
                                    kind = ClipboardHistoryEntry.KIND_IMAGE,
                                    sourceDevice = "local",
                                    mimeType = "image/png",
                                    imageBytes = png,
                                ),
                            )
                            onLocalImageChanged(png)
                        }
                        return
                    }
                }
            }
            if (cb.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                val txt = cb.getData(DataFlavor.stringFlavor) as? String ?: return
                lastImageKey = null
                lastImageRef = null
                lastImageDims = 0 to 0
                checkTextCandidate(txt)
            }
        }.onFailure { err ->
            DesktopLog.d(TAG) { "Clipboard read skipped: ${err.message}" }
        }
    }

    private fun fastImageKey(img: Image, w: Int, h: Int): String? {
        if (w <= 0 || h <= 0) return null
        if (img is java.awt.image.BufferedImage) {
            var hash = w.toLong() * 31L + h.toLong()
            val stepX = (w / 16).coerceAtLeast(1)
            val stepY = (h / 16).coerceAtLeast(1)
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    hash = hash * 31L + img.getRGB(x, y).toLong()
                    x += stepX
                }
                y += stepY
            }
            return "bi:$w:$h:${img.type}:$hash"
        }
        return null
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
        synchronized(pollLock) {
            enabled = false
            pollJob?.cancel()
            pollJob = null
        }
        scope.cancel()
    }

    companion object {
        private const val TAG = "DesktopClipboardSync"
        const val MAX_HISTORY_ITEMS = 20

        private fun looksLikeUrl(text: String): Boolean {
            val trimmed = text.trim()
            return trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)
        }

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
