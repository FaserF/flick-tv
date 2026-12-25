// SPDX-License-Identifier: MIT
package de.faserf.integrations.paperless

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import de.faserf.ecosystem.http.FaserfHttpPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class PaperlessDocSummary(
    val id: Int,
    val title: String,
    val created: String,
)

data class PaperlessSearchDoc(
    val id: Int,
    val title: String,
    val created: String,
    val correspondent: String = "",
    val documentType: String = "",
    val snippet: String = "",
    val webUrl: String = "",
    val pdfUrl: String = "",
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

    suspend fun searchDocuments(query: String, pageSize: Int = 6): Result<List<PaperlessSearchDoc>> =
        withContext(Dispatchers.IO) {
            if (!isConfigured()) return@withContext Result.failure(IllegalStateException("Paperless-ngx not configured"))
            val q = query.trim()
            runCatching {
                val base = baseUrl()
                val enc = URLEncoder.encode(q, Charsets.UTF_8.name())
                val path = if (q.isEmpty()) {
                    "$base/api/documents/?page_size=$pageSize&ordering=-added"
                } else {
                    "$base/api/documents/?query=$enc&page_size=$pageSize"
                }
                val req = Request.Builder()
                    .url(path)
                    .header("Authorization", "Token ${tokenProvider().trim()}")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "Paperless search HTTP ${resp.code}" }
                    val root = JSONObject(resp.body?.string().orEmpty())
                    val arr = root.optJSONArray("results") ?: return@use emptyList()
                    buildList {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val id = o.optInt("id")
                            if (id <= 0) continue
                            val hitNote = o.optJSONObject("__search_hit__")?.optString("highlights").orEmpty()
                                .replace(Regex("<[^>]+>"), "").trim()
                            add(
                                PaperlessSearchDoc(
                                    id = id,
                                    title = o.optString("title").ifBlank { "Document #$id" },
                                    created = o.optString("created").take(10),
                                    correspondent = o.optString("correspondent_name"),
                                    documentType = o.optString("document_type_name"),
                                    snippet = hitNote.ifBlank { o.optString("content").take(120) },
                                    webUrl = "$base/documents/$id/details",
                                    pdfUrl = "$base/api/documents/$id/preview/",
                                ),
                            )
                        }
                    }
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
        private val defaultClient = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 20_000)
    }
}
