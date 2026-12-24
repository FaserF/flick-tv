// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopDownloads
import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

enum class DownloadTaskStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED,
}

data class DesktopDownloadTask(
    val id: String,
    val title: String,
    val url: String,
    val targetPath: Path,
    val status: DownloadTaskStatus = DownloadTaskStatus.QUEUED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val errorMessage: String? = null,
) {
    val progress: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * Background HTTP download queue for offline Cinema playback with progress, cancel, and delete.
 */
class DesktopDownloadQueue(
    private val downloads: DesktopDownloads = DesktopDownloads(),
    private val http: OkHttpClient = OkHttpClient(),
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val _tasks = MutableStateFlow<List<DesktopDownloadTask>>(emptyList())
    val tasks: StateFlow<List<DesktopDownloadTask>> = _tasks.asStateFlow()

    fun enqueue(id: String, title: String, url: String, fileName: String = "${sanitizeFileName(title)}-$id.mp4"): DesktopDownloadTask {
        val dir = Path.of(downloads.tempDirectory).parent ?: Path.of(downloads.tempDirectory)
        Files.createDirectories(dir)
        val safeName = sanitizeFileName(fileName).ifBlank { "$id.mp4" }
        val target = dir.resolve(safeName)
        val existing = _tasks.value.firstOrNull { it.id == id }
        if (existing != null && existing.status == DownloadTaskStatus.DOWNLOADING) return existing

        val task = DesktopDownloadTask(id = id, title = title, url = url, targetPath = target)
        _tasks.update { list -> list.filterNot { it.id == id } + task }
        jobs[id] = scope.launch { runDownload(task) }
        return task
    }

    fun cancel(id: String) {
        jobs.remove(id)?.cancel()
        updateTask(id) { it.copy(status = DownloadTaskStatus.CANCELLED) }
    }

    fun delete(id: String): Boolean {
        jobs.remove(id)?.cancel()
        val task = _tasks.value.firstOrNull { it.id == id } ?: return false
        val deleted = try {
            Files.deleteIfExists(task.targetPath)
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Failed to delete downloaded file ${task.targetPath}" }
            false
        }
        _tasks.update { list -> list.filterNot { it.id == id } }
        return deleted
    }

    private fun runDownload(task: DesktopDownloadTask) {
        updateTask(task.id) { it.copy(status = DownloadTaskStatus.DOWNLOADING, errorMessage = null) }
        try {
            val req = Request.Builder().url(task.url).get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val body = resp.body ?: throw IOException("Empty response body")
                val total = body.contentLength()
                var written = 0L
                var lastReported = 0L
                body.byteStream().use { input ->
                    Files.newOutputStream(task.targetPath).use { output ->
                        val buf = ByteArray(1 shl 15)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            written += n
                            if (written - lastReported >= PROGRESS_STEP_BYTES || (total > 0 && written >= total)) {
                                lastReported = written
                                updateTask(task.id) { it.copy(bytesDownloaded = written, totalBytes = total) }
                            }
                        }
                    }
                }
                updateTask(task.id) {
                    it.copy(status = DownloadTaskStatus.COMPLETED, bytesDownloaded = written, totalBytes = total.takeIf { t -> t > 0 } ?: written)
                }
            }
        } catch (ex: Exception) {
            if (_tasks.value.firstOrNull { it.id == task.id }?.status == DownloadTaskStatus.CANCELLED) return
            DesktopLog.w(TAG, ex) { "Download failed for ${task.title}" }
            updateTask(task.id) { it.copy(status = DownloadTaskStatus.FAILED, errorMessage = ex.message ?: "Download failed") }
        } finally {
            jobs.remove(task.id)
        }
    }

    private fun updateTask(id: String, transform: (DesktopDownloadTask) -> DesktopDownloadTask) {
        _tasks.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    override fun close() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        scope.cancel()
    }

    companion object {
        private const val TAG = "DesktopDownloadQueue"
        private const val PROGRESS_STEP_BYTES = 128L * 1024L

        fun sanitizeFileName(raw: String): String =
            raw.trim().replace(Regex("""[^A-Za-z0-9._-]+"""), "_").take(96)
    }
}
