package de.faserf.desktop.updates

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.lang.ProcessBuilder.Redirect
import java.nio.file.Files
import java.nio.file.Path

/** Pure JVM release asset descriptor matching `updater-core`'s `ReleaseAsset` wire schema. */
data class DesktopReleaseAsset(
    val name: String,
    val size: Long,
    val digest: String?,
    val browserDownloadUrl: String,
)

/** Pure JVM release descriptor matching `updater-core`'s `ReleaseInfo` wire schema. */
data class DesktopReleaseInfo(
    val tagName: String,
    val name: String = tagName,
    val prerelease: Boolean = false,
    val assets: List<DesktopReleaseAsset> = emptyList(),
)

/** Thrown when a downloaded installer fails size, SHA-256, or Ed25519 signature verification. */
class UpdateRejectedException(message: String) : Exception(message)

/**
 * Self-updater for `SmartHomeLauncher.exe`.
 *
 * Supports two verified update sources:
 * 1. Signed Appcast RSS feed (Ed25519 signature + exact byte length).
 * 2. GitHub Releases paired with `SHA256SUMS.txt`.
 */
class WindowsUpdater(
    private val http: OkHttpClient,
    private val currentBuild: Long,
    private val feedUrl: String,
    private val publicKey: String,
    private val directory: Path,
    private val start: (installer: Path, arguments: List<String>) -> Unit = ::startDetached,
    private val exit: () -> Unit = {},
) {
    suspend fun check(): AppcastItem? = withContext(Dispatchers.IO) {
        val xml = fetchText(feedUrl, MAX_FEED_BYTES)
        Appcast.parse(xml, OS).firstOrNull()?.takeIf { it.build > currentBuild }
    }

    suspend fun install(update: AppcastItem, progress: (Float) -> Unit = {}) {
        val installer = update.installer
        val file = downloadTo(installer.url, directory.resolve(INSTALLER_NAME), installer.length, progress)
        val verified = withContext(Dispatchers.IO) { UpdateSignature.verify(file, installer.signature, publicKey) }
        if (!verified) {
            Files.deleteIfExists(file)
            DesktopLog.e(TAG) { "Installer signature mismatch for ${update.version}: refused" }
            throw UpdateRejectedException("The installer's Ed25519 signature does not match the update key")
        }
        DesktopLog.i(TAG) { "Launching verified installer for ${update.version} (build ${update.build})" }
        start(file, INSTALLER_ARGUMENTS)
        exit()
    }

    suspend fun installFromRelease(
        release: DesktopReleaseInfo,
        asset: DesktopReleaseAsset,
        expectedSha256: String?,
        checksumsAsset: DesktopReleaseAsset? = release.assets.firstOrNull { it.name.equals("SHA256SUMS.txt", ignoreCase = true) },
        progress: (Float) -> Unit = {},
    ) {
        val sha256 = expectedSha256?.trim()?.removePrefix("sha256:")?.takeIf { it.length == 64 }
            ?: asset.digest?.trim()?.removePrefix("sha256:")?.takeIf { it.length == 64 }
            ?: checksumsAsset?.let { sums ->
                val text = withContext(Dispatchers.IO) { fetchText(sums.browserDownloadUrl, MAX_FEED_BYTES) }
                UpdateSignature.parseSha256Sums(text)[asset.name]
            }
            ?: throw UpdateRejectedException("No SHA-256 checksum available for ${asset.name}")

        val target = directory.resolve(asset.name)
        downloadTo(asset.browserDownloadUrl, target, asset.size.takeIf { it > 0 }, progress)
        val ok = withContext(Dispatchers.IO) { UpdateSignature.verifySha256(target, sha256) }
        if (!ok) {
            Files.deleteIfExists(target)
            throw UpdateRejectedException("SHA-256 verification failed for ${asset.name}")
        }
        DesktopLog.i(TAG) { "Launching SHA-256 verified release asset ${asset.name} (${release.tagName})" }
        start(target, INSTALLER_ARGUMENTS)
        exit()
    }

    private fun fetchText(url: String, maxBytes: Long): String {
        val request = Request.Builder().url(url).get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Update fetch answered HTTP ${response.code}")
            val body = response.body ?: throw IOException("Update fetch returned an empty body")
            val bytes = body.source().use { source ->
                source.request(maxBytes + 1)
                if (source.buffer.size > maxBytes) throw IOException("Update metadata exceeds $maxBytes bytes")
                source.readByteArray()
            }
            return bytes.toString(Charsets.UTF_8)
        }
    }

    private suspend fun downloadTo(
        url: String,
        target: Path,
        expectedLength: Long?,
        progress: (Float) -> Unit,
    ): Path = withContext(Dispatchers.IO) {
        Files.createDirectories(directory)
        val request = Request.Builder().url(url).get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Installer download answered HTTP ${response.code}")
            val body = response.body ?: throw IOException("Installer download returned an empty body")
            val total = expectedLength ?: body.contentLength().takeIf { it > 0 }
            var written = 0L
            var lastPercent = -1
            body.byteStream().use { input ->
                Files.newOutputStream(target).use { output ->
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        written += read
                        if (expectedLength != null && written > expectedLength) break
                        output.write(buffer, 0, read)
                        if (total != null && total > 0) {
                            val pct = ((written * 100) / total).toInt().coerceIn(0, 100)
                            if (pct != lastPercent) {
                                lastPercent = pct
                                progress(pct / 100f)
                            }
                        }
                    }
                }
            }
            if (expectedLength != null && written != expectedLength) {
                Files.deleteIfExists(target)
                throw UpdateRejectedException("Installer size mismatch: expected $expectedLength bytes, got $written")
            }
        }
        target
    }

    companion object {
        private const val TAG = "Updates"
        private const val OS = "windows"
        const val INSTALLER_NAME = "SmartHomeLauncher-windows-installer.exe"
        private const val MAX_FEED_BYTES = 1L shl 20
        val INSTALLER_ARGUMENTS: List<String> = listOf("/SILENT", "/SP-")

        fun startDetached(installer: Path, arguments: List<String>) {
            ProcessBuilder(listOf(installer.toString()) + arguments)
                .redirectInput(Redirect.from(Path.of("NUL").toFile()))
                .redirectOutput(Redirect.DISCARD)
                .redirectError(Redirect.DISCARD)
                .start()
        }
    }
}
