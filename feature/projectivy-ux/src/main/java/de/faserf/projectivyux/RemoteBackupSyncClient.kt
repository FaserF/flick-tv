package de.faserf.projectivyux

import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Syncs launcher ZIP backups automatically to the `media-hub` add-on
 * (`/api/v1/launcher/backups`) for fresh-install auto-restore and manual backup/restore.
 */
class RemoteBackupSyncClient(
    private val configStore: EcosystemConfigStore,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private fun authHeaders(builder: Request.Builder): Request.Builder {
        val tok = configStore.current.mediaHubToken
        if (tok.isNotBlank()) builder.header("Authorization", "Bearer $tok")
        return builder
    }

    suspend fun uploadBackup(zipFile: File, appVersion: String, note: String = "auto"): Result<String> =
        withContext(Dispatchers.IO) {
            val base = configStore.current.mediaHubUrl.trimEnd('/')
            if (base.isBlank()) return@withContext Result.failure(IllegalStateException("Media Hub not configured"))
            if (!zipFile.exists()) return@withContext Result.failure(IllegalArgumentException("Backup ZIP missing"))
            runCatching {
                val form = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("device_id", configStore.current.deviceId)
                    .addFormDataPart("app_version", appVersion)
                    .addFormDataPart("note", note)
                    .addFormDataPart("archive", zipFile.name, zipFile.asRequestBody("application/zip".toMediaType()))
                    .build()
                val req = authHeaders(Request.Builder().url("$base/api/v1/launcher/backups").post(form)).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Backup upload HTTP ${resp.code}")
                    JSONObject(resp.body?.string().orEmpty()).optJSONObject("backup")?.optString("backup_id").orEmpty()
                }
            }
        }

    suspend fun downloadLatestBackup(destFile: File): Result<File> = withContext(Dispatchers.IO) {
        val base = configStore.current.mediaHubUrl.trimEnd('/')
        if (base.isBlank()) return@withContext Result.failure(IllegalStateException("Media Hub not configured"))
        runCatching {
            val url = "$base/api/v1/launcher/backups/latest?device_id=${configStore.current.deviceId}"
            val req = authHeaders(Request.Builder().url(url).get()).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Backup download HTTP ${resp.code}")
                val body = resp.body ?: error("Empty backup body")
                destFile.parentFile?.mkdirs()
                body.byteStream().use { input -> destFile.outputStream().use { output -> input.copyTo(output) } }
                destFile
            }
        }
    }
}
