// SPDX-License-Identifier: MIT
package de.faserf.integrations.paperless

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.OpenableColumns
import android.system.Os
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Android Share Sheet receiver (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`) uploading shared PDFs
 * and images straight to the user's configured Paperless-ngx inbox.
 */
class PaperlessShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uris = extractUris(intent)
        if (uris.isEmpty()) {
            finish()
            return
        }
        val cfg = EcosystemConfigStore.get(this).current
        val client = PaperlessClient({ cfg.paperlessUrl }, { cfg.paperlessToken })
        if (!client.isConfigured()) {
            Toast.makeText(this, "Configure Paperless-ngx in Launcher Settings first", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        Toast.makeText(this, "Uploading ${uris.size} file(s) to Paperless-ngx…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch(Dispatchers.IO) {
            var ok = 0
            uris.forEach { uri ->
                if (!isSafeSharedUri(uri)) {
                    FaserfLogger.w(TAG, "Rejected unsafe shared URI scheme/owner: ${uri.scheme}")
                    return@forEach
                }
                val mime = contentResolver.getType(uri) ?: "application/octet-stream"
                val name = resolveFileName(uri) ?: "scan_${System.currentTimeMillis()}"
                val bytes = readBoundedBytes(uri, MAX_UPLOAD_BYTES)
                if (bytes != null && bytes.isNotEmpty()) {
                    client.uploadDocument(bytes, name, mime, title = name.substringBeforeLast('.'))
                        .onSuccess { ok++ }
                        .onFailure { err -> FaserfLogger.w(TAG, "Paperless upload failed for $name", err) }
                }
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    this@PaperlessShareActivity,
                    "Uploaded $ok/${uris.size} to Paperless-ngx",
                    Toast.LENGTH_LONG,
                ).show()
                finish()
            }
        }
    }

    private fun isSafeSharedUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "file" || scheme != "content") return false
        val dataDir = runCatching { File(applicationInfo.dataDir).canonicalPath }.getOrNull()
        val pfd = runCatching { contentResolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return false
        return pfd.use { descriptor ->
            val uidOk = runCatching {
                Os.fstat(descriptor.fileDescriptor).st_uid != Process.myUid()
            }.getOrDefault(false)
            if (!uidOk) return@use false
            if (dataDir != null) {
                val procPath = runCatching { Os.readlink("/proc/self/fd/${descriptor.fd}") }.getOrNull()
                if (procPath != null) {
                    val canonical = runCatching { File(procPath).canonicalPath }.getOrNull()
                    if (canonical != null && (canonical == dataDir || canonical.startsWith("$dataDir${File.separator}"))) {
                        return@use false
                    }
                }
            }
            true
        }
    }

    private fun readBoundedBytes(uri: Uri, maxBytes: Int): ByteArray? = runCatching {
        contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                if (total > maxBytes) {
                    FaserfLogger.w(TAG, "Rejected oversized shared file (>$maxBytes bytes)")
                    return@use null
                }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }.getOrNull()

    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(getParcelableUri(intent, Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> getParcelableUriList(intent, Intent.EXTRA_STREAM)
            else -> emptyList()
        }
    }

    @Suppress("DEPRECATION")
    private fun getParcelableUri(intent: Intent, key: String): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, Uri::class.java)
        } else {
            intent.getParcelableExtra(key)
        }

    @Suppress("DEPRECATION")
    private fun getParcelableUriList(intent: Intent, key: String): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(key, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(key).orEmpty()
        }

    private fun resolveFileName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        private const val TAG = "PaperlessShareActivity"
        private const val MAX_UPLOAD_BYTES = 25 * 1024 * 1024
    }
}
