// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import android.content.Context
import android.content.pm.PackageInstaller
import app.flick.tv.BuildConfig
import app.flick.tv.R
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.PrivilegeCommandExecutor
import de.faserf.notify.android.FaserfNotificationChannelRegistry
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.RichNotificationRequest
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.ChangelogParser
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateRepository
import de.faserf.updater.root.RootInstaller
import de.faserf.updater.shizuku.ShizukuInstaller
import java.io.File

/**
 * Helper encapsulating Shizuku / Root silent APK installation fallback and hybrid
 * installed-version release note loading so [UpdateController] stays under the 500-line ceiling.
 */
internal object UpdateSilentInstallHelper {
    private const val TAG = "SilentInstallHelper"

    /** Returns `"Shizuku"`, `"Root"`, or `null` when silent installation is unavailable. */
    fun detectEngine(context: Context): String? = when {
        PrivilegeCommandExecutor.isShizukuAvailable(context) -> "Shizuku"
        PrivilegeCommandExecutor.isRootAvailable() -> "Root"
        else -> null
    }

    /**
     * Attempts silent install via Shizuku or Root after full SHA-256 + signing verification.
     * Returns `true` if installed silently; `false` triggers fallback to Android `PackageInstaller`.
     */
    suspend fun trySilentInstall(context: Context, apkFile: File): Boolean {
        val engine = detectEngine(context) ?: return false
        val result = when (engine) {
            "Shizuku" -> ShizukuInstaller(enabled = true).install(context, apkFile, context.packageName)
            "Root" -> RootInstaller(enabled = true).install(context, apkFile, context.packageName)
            else -> return false
        }
        return result.onFailure { err ->
            FaserfLogger.w(TAG, "Silent install via $engine failed; falling back to PackageInstaller", err)
        }.isSuccess
    }

    /**
     * Loads release date & structured changelog entries for the currently installed version.
     * Cache/GitHub first, falling back seamlessly to `BuildConfig.BUILD_DATE` + bundled raw notes.
     */
    suspend fun loadInstalledReleaseNotes(
        context: Context,
        repository: UpdateRepository,
        prefs: UpdatePreferencesStore,
        ownerRepo: String,
    ): Pair<String?, List<ChangelogEntry>> {
        val fetched = runCatching {
            repository.fetchReleaseForVersion(ownerRepo, BuildConfig.VERSION_NAME)
        }.getOrNull()
        val releaseDate = fetched?.publishedAt?.take(10)?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
            ?: prefs.lastSeenReleaseDate
            ?: BuildConfig.BUILD_DATE
        if (fetched != null && fetched.body.isNotBlank()) {
            val entries = ChangelogParser.fromReleases(listOf(fetched))
            if (entries.isNotEmpty()) return releaseDate to entries
        }
        val bundledMd = runCatching {
            context.resources.openRawResource(R.raw.latest_release_notes).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("")
        val fallbackEntries = if (bundledMd.isNotBlank()) {
            ChangelogParser.parseMarkdown("## v${BuildConfig.VERSION_NAME} ($releaseDate)\n\n$bundledMd")
        } else emptyList()
        return releaseDate to fallbackEntries
    }

    fun readBundledFallbackSummary(context: Context): String = runCatching {
        context.resources.openRawResource(R.raw.latest_release_notes).bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
    }.getOrDefault("")

    private const val LIVE_DOWNLOAD_NOTIFICATION_ID = 7110

    fun publishDownloadLiveUpdate(context: Context, version: String, percent: Int) {
        RichNotificationDispatcher.publish(
            context,
            RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                notificationId = LIVE_DOWNLOAD_NOTIFICATION_ID,
                title = "Downloading v$version",
                body = "$percent% complete",
                ongoing = true,
                silent = true,
                progress = percent.coerceIn(0, 100),
                progressMax = 100,
                promotedShortText = "$percent%",
            ),
        )
    }

    fun endDownloadLiveUpdate(context: Context) {
        RichNotificationDispatcher.endLiveUpdate(
            context = context,
            notificationId = LIVE_DOWNLOAD_NOTIFICATION_ID,
            finalRequest = RichNotificationRequest(
                channelId = FaserfNotificationChannelRegistry.CH_LIVE_UPDATES,
                notificationId = LIVE_DOWNLOAD_NOTIFICATION_ID,
                title = "Update download finished",
                body = "",
            ),
        )
    }

    fun installFailureMessage(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "Installation cancelled. You can try again."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "Android needs more free space to install this update."
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "Android could not update this installation. Keep the existing app and check its update source."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This update is not compatible with this Android device."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android blocked the update. Check install permissions and try again."
        else -> "Android could not install the update. You can try again."
    }
}
