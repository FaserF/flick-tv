// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.system.Os
import app.flick.tv.FlickApplication
import app.flick.tv.MainActivity
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.platform.Android18PlatformCompat
import java.io.File
import java.net.URI
import kotlinx.coroutines.launch

/**
 * Pure JVM-testable parser converting external `ACTION_SEND` text/URLs/YouTube/Spotify links
 * into structured [UniversalHandoffPayload] instances.
 */
object HandoffShareParser {
    private val URL_REGEX = Regex("""https?://\S+""")
    private val YT_ID_REGEX = Regex("""(?:youtube\.com/watch\?.*?[?&]?v=|youtu\.be/|youtube\.com/shorts/)([A-Za-z0-9_-]{11})""")
    private val SPOTIFY_REGEX = Regex("""open\.spotify\.com/(track|album|playlist|episode)/([A-Za-z0-9]+)""")

    fun parseSharedText(rawText: String, subject: String? = null): UniversalHandoffPayload {
        val text = rawText.trim()
        val url = URL_REGEX.find(text)?.value?.trimEnd('.', ',', ')', ']')
        if (url != null) {
            YT_ID_REGEX.find(url)?.groupValues?.getOrNull(1)?.let { videoId ->
                return UniversalHandoffPayload(
                    kind = HandoffContentKind.VIDEO_YOUTUBE,
                    title = subject?.takeIf { it.isNotBlank() } ?: "YouTube Video",
                    subtitle = url,
                    videoId = videoId,
                    webUrl = url,
                )
            }
            SPOTIFY_REGEX.find(url)?.let { match ->
                val kind = match.groupValues[1]
                val id = match.groupValues[2]
                return UniversalHandoffPayload(
                    kind = HandoffContentKind.MUSIC_AUDIO,
                    title = subject?.takeIf { it.isNotBlank() } ?: "Spotify $kind",
                    subtitle = url,
                    itemId = id,
                    provider = "spotify",
                    webUrl = url,
                    trackIds = listOf(id),
                )
            }
            val host = runCatching { URI(url).host }.getOrNull().orEmpty()
            return UniversalHandoffPayload(
                kind = HandoffContentKind.WEB_URL,
                title = subject?.takeIf { it.isNotBlank() } ?: host.ifBlank { "Shared Link" },
                subtitle = url,
                webUrl = url,
            )
        }
        return UniversalHandoffPayload(
            kind = HandoffContentKind.CLIPBOARD_TEXT,
            title = subject?.takeIf { it.isNotBlank() } ?: text.take(42).ifBlank { "Clipboard Text" },
            subtitle = "Clipboard snippet",
            clipboardText = text,
        )
    }

    fun parseFilePayload(
        fileName: String,
        mimeType: String,
        downloadUrl: String,
    ): UniversalHandoffPayload = UniversalHandoffPayload(
        kind = HandoffContentKind.SHARED_FILE,
        title = fileName.ifBlank { "Shared File" },
        subtitle = mimeType.ifBlank { "application/octet-stream" },
        fileName = fileName,
        fileMimeType = mimeType,
        fileTransferUrl = downloadUrl,
        streamUrl = downloadUrl,
        contentType = mimeType,
    )
}

/**
 * External share-sheet target ("FaserF Handoff") handling `ACTION_SEND` & `ACTION_SEND_MULTIPLE`
 * for text, URLs, YouTube/Spotify links, and files (uploaded via FaserF Drop when configured).
 */
class HandoffShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext as? FlickApplication
        val coordinator = app?.ecosystem?.universalHandoff
        if (coordinator == null) {
            finish()
            return
        }
        val incoming = intent
        val sharedText = incoming?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val subject = incoming?.getStringExtra(Intent.EXTRA_SUBJECT)
        val uris = extractStreamUris(incoming)
        if (uris.isNotEmpty()) {
            val mime = incoming?.type ?: "application/octet-stream"
            app.ecosystem.ioScope.launch {
                val uri = uris.first()
                if (incoming != null) {
                    Android18PlatformCompat.attachExplicitUriGrant(incoming, uri, allowWrite = false)
                }
                val payload = uploadUriAsDrop(uri, mime, app)
                    ?: HandoffShareParser.parseSharedText(uri.toString(), subject)
                coordinator.openPicker(payload, titleOverride = "FaserF Drop")
                openMainLauncher()
                finish()
            }
            return
        }
        val payload = HandoffShareParser.parseSharedText(sharedText, subject)
        coordinator.openPicker(payload, titleOverride = "Hand off")
        openMainLauncher()
        finish()
    }

    private fun extractStreamUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                },
            )
            Intent.ACTION_SEND_MULTIPLE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
            }
            else -> emptyList()
        }
    }

    private suspend fun uploadUriAsDrop(uri: Uri, mimeType: String, app: FlickApplication): UniversalHandoffPayload? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            FaserfLogger.w("HandoffShare", "Rejected file:// URI share")
            return null
        }
        val rawPath = uri.path.orEmpty()
        val dataDir = runCatching { File(applicationInfo.dataDir).canonicalPath }.getOrNull()
        if (rawPath.isNotBlank() && dataDir != null) {
            val canonical = runCatching { File(rawPath).canonicalPath }.getOrNull()
            if (canonical != null && (canonical == dataDir || canonical.startsWith("$dataDir${File.separator}"))) {
                FaserfLogger.w("HandoffShare", "Rejected URI pointing inside app data directory")
                return null
            }
        }
        val rawName = uri.lastPathSegment?.substringAfterLast('/').orEmpty()
        val fileName = sanitizeFileName(rawName)
        val tmp = File(cacheDir, "drop-${System.currentTimeMillis()}-$fileName")
        return try {
            val pfd = contentResolver.openFileDescriptor(uri, "r") ?: return null
            pfd.use { descriptor ->
                val stat = runCatching { Os.fstat(descriptor.fileDescriptor) }.getOrNull()
                if (stat != null && stat.st_uid == Process.myUid()) {
                    FaserfLogger.w("HandoffShare", "Rejected descriptor owned by app UID")
                    return null
                }
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                    tmp.outputStream().use { out -> input.copyTo(out) }
                }
            }
            val url = app.ecosystem.universalHandoff.serverClient.uploadFile(tmp, fileName, mimeType) ?: return null
            HandoffShareParser.parseFilePayload(fileName, mimeType, url)
        } catch (err: Exception) {
            FaserfLogger.w("HandoffShare", "File drop upload failed: ${err.message}", err)
            null
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    internal fun sanitizeFileName(raw: String): String {
        val stripped = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('.', '_', ' ')
            .take(80)
        return stripped.ifBlank { "shared_file" }
    }

    private fun openMainLauncher() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                ),
            )
        }
    }
}
