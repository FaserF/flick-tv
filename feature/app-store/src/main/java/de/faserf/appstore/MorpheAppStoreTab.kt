// SPDX-License-Identifier: MIT
package de.faserf.appstore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.appstore.feature.R
import de.faserf.common.minios.MiniOsProviderBridge
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.MorpheCatalogApp
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.UpdateRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** View model for a patched Morphe app entry in the App Store Morphe tab. */
data class MorpheAppEntry(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val patchVersion: String,
    val arch: String = "arm64-v8a",
    val downloadUrl: String = "",
    val sizeBytes: Long = 0L,
    val updatedAt: String = "",
    val changelog: String = "",
)

/** Parsed catalog snapshot shown inside [MorpheAppStoreTab]. */
data class MorpheStoreCatalogSnapshot(
    val releaseTag: String = "",
    val updatedAt: String = "",
    val apps: List<MorpheAppEntry> = emptyList(),
    val latestRuns: List<MorpheBuildRunStatus> = emptyList(),
)

/**
 * Fetches Morphe catalogs from either the Hub endpoint (`/api/v1/morphe/catalog.json`)
 * or a direct [MorphePortalSource] portal base URL.
 */
object MorpheAppStoreClient {
    const val HUB_CATALOG_PATH = "/api/v1/morphe/catalog.json"

    fun isMorphePluginActive(): Boolean = MiniOsProviderBridge.isPluginActive("morphe")

    fun parseHubOrPortalCatalog(raw: String, baseUrl: String): MorpheStoreCatalogSnapshot {
        val base = baseUrl.trim().trimEnd('/')
        val root = JSONObject(raw)
        val parsed = MorphePortalSource.parseCatalogJson(raw, base)
        val rawArr = root.optJSONArray("apps") ?: root.optJSONArray("files") ?: JSONArray()
        val patchVersions = buildMap {
            for (i in 0 until rawArr.length()) {
                val obj = rawArr.optJSONObject(i) ?: continue
                val name = obj.optString("app_name").trim().lowercase()
                if (name.isEmpty()) continue
                val patch = obj.optString("patch_version").ifBlank { obj.optString("patches_version") }
                if (patch.isNotBlank()) put(name, patch)
            }
        }
        val entries = parsed.apps.map { app ->
            app.toEntry(
                patchVersion = patchVersions[app.appName.lowercase()]
                    ?: app.source.ifBlank { parsed.releaseTag },
            )
        }
        return MorpheStoreCatalogSnapshot(
            releaseTag = parsed.releaseTag,
            updatedAt = parsed.updatedAt,
            apps = entries,
            latestRuns = parsed.latestRuns,
        )
    }

    suspend fun loadCatalog(
        baseUrl: String,
        feedToken: String = "",
        portalSource: MorphePortalSource = MorphePortalSource(),
        httpClient: OkHttpClient = UpdateRepository.defaultClient(),
    ): Result<MorpheStoreCatalogSnapshot> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Morphe portal URL is not configured"))
        }
        val hubAttempt = runCatching {
            val req = Request.Builder()
                .url("$cleanBase$HUB_CATALOG_PATH")
                .header("Accept", "application/json")
                .apply {
                    if (feedToken.isNotBlank()) {
                        header("X-Feed-Token", feedToken.trim())
                        header("Authorization", "Bearer ${feedToken.trim()}")
                    }
                }
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                parseHubOrPortalCatalog(resp.body?.string().orEmpty(), cleanBase)
            }
        }
        if (hubAttempt.isSuccess) return@withContext hubAttempt
        portalSource.fetchCatalog(cleanBase, feedToken).map { res ->
            MorpheStoreCatalogSnapshot(
                releaseTag = res.releaseTag,
                updatedAt = res.updatedAt,
                apps = res.apps.map { it.toEntry(it.source.ifBlank { res.releaseTag }) },
                latestRuns = res.latestRuns,
            )
        }
    }

    private fun MorpheCatalogApp.toEntry(patchVersion: String): MorpheAppEntry = MorpheAppEntry(
        appName = appName,
        packageName = packageName,
        versionName = versionName,
        patchVersion = patchVersion,
        arch = arch,
        downloadUrl = downloadUrl,
        sizeBytes = sizeBytes,
        updatedAt = updatedAt,
        changelog = changelog,
    )
}

/**
 * Morphe / Patched Apps section inside the native App Store.
 * Gracefully degrades when unconfigured or offline and supports rebuild dispatch + download/install callback.
 */
@Composable
fun MorpheAppStoreTab(
    portalBaseUrl: String,
    feedToken: String = "",
    portalSource: MorphePortalSource = remember { MorphePortalSource() },
    onInstallApp: (MorpheAppEntry) -> Unit = {},
    onStatusMessage: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<MorpheStoreCatalogSnapshot?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val unconfiguredMsg = stringResource(R.string.app_store_morphe_unconfigured)
    val offlineMsg = stringResource(R.string.app_store_morphe_offline)
    val rebuildTriggeredMsg = stringResource(R.string.app_store_morphe_rebuild_triggered)
    val rebuildFailedMsg = stringResource(R.string.app_store_morphe_rebuild_failed)

    fun refresh() {
        if (portalBaseUrl.isBlank()) {
            snapshot = null
            errorMsg = unconfiguredMsg
            return
        }
        scope.launch {
            isLoading = true
            errorMsg = null
            MorpheAppStoreClient.loadCatalog(portalBaseUrl, feedToken, portalSource)
                .onSuccess { snapshot = it }
                .onFailure { err -> errorMsg = "$offlineMsg (${err.message ?: "error"})" }
            isLoading = false
        }
    }

    fun triggerRebuild(targetApps: String = "") {
        if (portalBaseUrl.isBlank()) {
            onStatusMessage(unconfiguredMsg)
            return
        }
        scope.launch {
            portalSource.triggerRebuild(portalBaseUrl, feedToken, targetApps = targetApps)
                .onSuccess { onStatusMessage(rebuildTriggeredMsg) }
                .onFailure { err -> onStatusMessage("$rebuildFailedMsg: ${err.message ?: "error"}") }
        }
    }

    LaunchedEffect(portalBaseUrl, feedToken) {
        refresh()
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.app_store_morphe_title),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { triggerRebuild() }, enabled = portalBaseUrl.isNotBlank()) {
                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.app_store_morphe_trigger_rebuild))
                }
                OutlinedButton(onClick = { refresh() }, enabled = !isLoading) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.app_store_refresh))
                }
            }
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
            return@Column
        }

        errorMsg?.let { msg ->
            FaserfEmptyStateCard(
                title = msg,
                icon = Icons.Default.Build,
                accentColor = MaterialTheme.colorScheme.tertiary,
                actionLabel = if (portalBaseUrl.isNotBlank()) stringResource(R.string.app_store_refresh) else null,
                onAction = if (portalBaseUrl.isNotBlank()) ({ refresh() }) else null,
                compact = true,
            )
            return@Column
        }

        val apps = snapshot?.apps.orEmpty()
        if (apps.isEmpty()) {
            FaserfEmptyStateCard(
                title = stringResource(R.string.app_store_morphe_empty),
                icon = Icons.Default.Build,
                accentColor = MaterialTheme.colorScheme.primary,
                compact = true,
            )
            return@Column
        }

        snapshot?.latestRuns?.firstOrNull()?.let { latest ->
            Text(
                stringResource(
                    R.string.app_store_morphe_latest_run,
                    latest.runNumber,
                    latest.conclusion ?: latest.status,
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
            )
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(apps, key = { "${it.packageName}_${it.appName}_${it.arch}" }) { entry ->
                MorpheAppCard(
                    entry = entry,
                    onRebuild = { triggerRebuild(entry.appName) },
                    onInstall = { onInstallApp(entry) },
                )
            }
        }
    }
}

@Composable
private fun MorpheAppCard(
    entry: MorpheAppEntry,
    onRebuild: () -> Unit,
    onInstall: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.13f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.appName, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${entry.packageName.ifBlank { entry.arch }} · v${entry.versionName.ifBlank { "?" }}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (entry.patchVersion.isNotBlank()) {
                    Text(
                        stringResource(R.string.app_store_morphe_patch_version, entry.patchVersion),
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onRebuild) {
                    Text(stringResource(R.string.app_store_morphe_rebuild_short))
                }
                Button(onClick = onInstall, enabled = entry.downloadUrl.isNotBlank()) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.app_store_install))
                }
            }
        }
    }
}
