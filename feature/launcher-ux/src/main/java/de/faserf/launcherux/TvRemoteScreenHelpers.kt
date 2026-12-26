// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.launcherux

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import de.faserf.tvremote.apps.ApkBundleInstaller
import de.faserf.tvremote.devices.TvKeyValueStore
import de.faserf.tvremote.transport.TvTransport
import java.io.File
import java.net.URLEncoder

internal class PrefsTvKeyValueStore(context: Context) : TvKeyValueStore {
    private val prefs = context.applicationContext.getSharedPreferences("faserf_tvremote_store", Context.MODE_PRIVATE)
    override fun getString(key: String, defaultValue: String): String = prefs.getString(key, defaultValue).orEmpty()
    override fun putString(key: String, value: String) { prefs.edit().putString(key, value).apply() }
}

/** Platform storage/clipboard/intent helpers keeping `TvRemoteScreen.kt` compact and clean. */
internal object TvRemoteScreenHelpers {
    fun copyUriToTempFile(context: Context, uri: Uri, fallbackName: String): File? = runCatching {
        val name = queryDisplayName(context, uri) ?: fallbackName
        val safe = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        val dest = File(context.cacheDir, "pick_${System.currentTimeMillis()}_$safe")
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().buffered().use { out -> input.copyTo(out) }
        } ?: return null
        dest
    }.getOrNull()

    fun writeFileToUri(context: Context, src: File, uri: Uri): Boolean = runCatching {
        context.contentResolver.openOutputStream(uri)?.use { out ->
            src.inputStream().buffered().use { input -> input.copyTo(out) }
        } != null
    }.getOrDefault(false)

    fun saveScreenshotToMediaStore(context: Context, pngBytes: ByteArray, fileName: String): Result<String> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/SmartHomeRemote")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("Unable to create MediaStore entry")
            context.contentResolver.openOutputStream(uri)?.use { it.write(pngBytes) }
                ?: error("Unable to write screenshot to MediaStore")
            "Saved to Pictures/SmartHomeRemote/$fileName"
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "SmartHomeRemote").apply { mkdirs() }
            val out = File(dir, fileName).apply { writeBytes(pngBytes) }
            "Saved ${out.name}"
        }
    }

    fun copyToClipboard(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    fun openUrl(context: Context, url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    suspend fun hydrateAfterConnect(
        coord: de.faserf.tvremote.transport.DualTransportCoordinator,
        currentDir: String,
        currentFacts: de.faserf.tvremote.monitor.TvHardwareFacts,
        currentNowPlaying: de.faserf.tvremote.transport.NowPlayingState,
        tvId: String,
        pairing: de.faserf.tvremote.transport.AdbWirelessPairing,
        accessManager: de.faserf.tvremote.devices.TvAccessManager,
        catalog: de.faserf.tvremote.debloat.TvDebloatDevicesCatalog,
        debloat: de.faserf.tvremote.debloat.DebloatEngine,
        appsMgr: de.faserf.tvremote.apps.TvAppsManager,
        launcherSwitcher: de.faserf.tvremote.apps.HomeLauncherSwitcher,
        fileMgr: de.faserf.tvremote.files.TvFileManager,
        monitor: de.faserf.tvremote.monitor.TvAdvancedMonitor,
        history: de.faserf.tvremote.debloat.TvHistoryAndRestore,
        saved: de.faserf.tvremote.devices.SavedTvDevice,
        isLoopback: Boolean,
        uiState: de.faserf.tvremote.ui.TvRemoteUiState,
    ): de.faserf.tvremote.ui.TvRemoteUiState {
        val facts = monitor.fetchHardwareFacts(coord).getOrDefault(currentFacts)
        val apps = appsMgr.listApps(coord).getOrDefault(emptyList())
        val files = fileMgr.browse(coord, currentDir).getOrDefault(emptyList())
        val nowPlaying = coord.readNowPlaying().getOrDefault(currentNowPlaying)
        val currentHome = launcherSwitcher.queryCurrentHomePackage(coord).orEmpty()
        val ownFp = runCatching { pairing.localKeyFingerprint() }.getOrDefault("")
        val keys = if (ownFp.isNotBlank()) accessManager.fetchKeys(coord, ownFp).getOrDefault(emptyList()) else emptyList()
        val catEntries = catalog.fetchIndex(false).getOrDefault(emptyList())
        val match = debloat.matchModel(catEntries, facts.manufacturer, facts.model, facts.deviceCode)
        val debloatApps = match.exact?.let { catalog.fetchDeviceList(it, false).getOrDefault(emptyList()) }.orEmpty()
        monitor.poll(coord)
        monitor.pollAppStats(coord)
        return uiState.copy(
            connectionState = de.faserf.tvremote.transport.ConnectionState.CONNECTED,
            statusMessage = if (isLoopback) "Connected · This TV (Loopback)" else "Connected · ${saved.name}",
            hardwareFacts = facts,
            installedApps = apps,
            currentHomePackage = currentHome,
            files = files,
            nowPlaying = nowPlaying,
            authorizedKeys = keys,
            matchedCatalog = match.exact,
            catalogSuggestions = match.suggestions,
            debloatApps = debloatApps,
            history = history.getHistory(tvId),
        )
    }

    suspend fun searchYouTubeOnTv(transport: TvTransport, query: String): Result<Unit> {
        val enc = URLEncoder.encode(query.trim(), "UTF-8")
        return transport.shell(
            "am start -a android.intent.action.VIEW -d \"https://www.youtube.com/results?search_query=$enc\"",
        ).map { Unit }
    }

    suspend fun downloadAndHandleFileClick(
        context: Context,
        transport: TvTransport,
        entry: de.faserf.tvremote.transport.TvFileEntry,
        fileMgr: de.faserf.tvremote.files.TvFileManager,
        apkInstaller: ApkBundleInstaller,
        onStatus: (String) -> Unit,
    ) {
        val lower = entry.name.lowercase()
        val isApk = lower.endsWith(".apk") || lower.endsWith(".apks") ||
            lower.endsWith(".apkm") || lower.endsWith(".xapk")
        val localFile = File(context.cacheDir, "tv_dl_${entry.name}")
        onStatus("Downloading ${entry.name}…")
        val dlRes = fileMgr.downloadFromTv(transport, entry.path, localFile)
        if (dlRes.isFailure) {
            onStatus(dlRes.exceptionOrNull()?.message ?: "Download failed")
            return
        }
        if (!isApk) {
            onStatus("Saved ${localFile.name}")
            return
        }
        val inspection = apkInstaller.inspectBundle(localFile).getOrElse { err ->
            onStatus(err.message ?: "Invalid APK bundle")
            return
        }
        onStatus("Installing ${inspection.fileName}…")
        val installRes = apkInstaller.installFile(transport, localFile, inspection, allowDowngrade = false)
        onStatus(
            if (installRes.isSuccess) "Installed ${inspection.fileName}"
            else installRes.exceptionOrNull()?.message ?: "Install failed",
        )
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()
}
