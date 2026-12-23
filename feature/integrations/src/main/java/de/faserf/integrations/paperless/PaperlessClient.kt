// SPDX-License-Identifier: MIT
package de.faserf.integrations.paperless

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class PaperlessDocSummary(
    val id: Int,
    val title: String,
    val created: String,
)

/**
 * Direct REST client for Paperless-ngx (`/api/documents/`, `/api/documents/post_document/`).
 */
class PaperlessClient(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    fun isConfigured(): Boolean =
        baseUrlProvider().trim().startsWith("http") && tokenProvider().trim().isNotEmpty()

    suspend fun fetchRecentDocuments(pageSize: Int = 5): Result<Pair<Int, List<PaperlessDocSummary>>> =
        withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Paperless-ngx not configured"))
            runCatching {
                val req = Request.Builder()
                    .url("${baseUrl()}/api/documents/?page_size=$pageSize&ordering=-added")
                    .header("Authorization", "Token ${tokenProvider().trim()}")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "Paperless HTTP ${resp.code}" }
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val count = root.optInt("count", 0)
                    val arr = root.optJSONArray("results")
                    val docs = buildList {
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                add(
                                    PaperlessDocSummary(
                                        id = o.optInt("id"),
                                        title = o.optString("title"),
                                        created = o.optString("created"),
                                    ),
                                )
                            }
                        }
                    }
                    count to docs
                }
            }
        }

    suspend fun uploadDocument(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        title: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Paperless-ngx not configured"))
        runCatching {
            val bodyBuilder = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart(
                    "document",
                    fileName,
                    bytes.toRequestBody(mimeType.toMediaTypeOrNull()),
                )
            if (!title.isNullOrBlank()) {
                bodyBuilder.addFormDataPart("title", title)
            }
            val req = Request.Builder()
                .url("${baseUrl()}/api/documents/post_document/")
                .header("Authorization", "Token ${tokenProvider().trim()}")
                .post(bodyBuilder.build())
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Paperless upload HTTP ${resp.code}" }
                resp.body?.string().orEmpty()
            }
        }
    }

    private fun baseUrl(): String = baseUrlProvider().trim().trimEnd('/')

    companion object {
        private val defaultClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
