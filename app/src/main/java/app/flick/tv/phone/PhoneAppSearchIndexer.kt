// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.appsearch.AppSearchManager
import android.app.appsearch.AppSearchSchema
import android.app.appsearch.AppSearchSession
import android.app.appsearch.GenericDocument
import android.app.appsearch.PutDocumentsRequest
import android.app.appsearch.SearchSpec
import android.app.appsearch.SetSchemaRequest
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import app.flick.tv.apps.AppEntry
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.coroutines.resume

data class IndexedSearchHit(
    val packageName: String,
    val label: String,
    val isShortcut: Boolean = false,
    val shortcutId: String = "",
)

/**
 * Platform `AppSearchManager` (API 31+) local index for ultra-fast app & shortcut lookup,
 * with graceful no-op fallback on API < 31.
 */
object PhoneAppSearchIndexer {
    private const val DB_NAME = "faserf_launcher_search"
    private const val SCHEMA_APP = "LauncherAppDoc"
    private const val PROP_LABEL = "label"
    private const val PROP_PKG = "packageName"
    private const val PROP_SHORTCUT_ID = "shortcutId"
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var cachedSession: AppSearchSession? = null
    @Volatile private var schemaConfigured = false

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun getOrOpenSession(context: Context): AppSearchSession? {
        cachedSession?.let { return it }
        val opened = openSession(context.applicationContext) ?: return null
        synchronized(this) {
            cachedSession?.let {
                opened.close()
                return it
            }
            cachedSession = opened
            return opened
        }
    }

    /** Closes the cached platform AppSearchSession when the search drawer is disposed. */
    fun closeSession() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val session = synchronized(this) {
            val s = cachedSession
            cachedSession = null
            schemaConfigured = false
            s
        }
        runCatching { session?.close() }
    }

    suspend fun indexApps(context: Context, apps: List<AppEntry>) = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@withContext
        runCatching {
            val session = getOrOpenSession(context.applicationContext) ?: return@withContext
            if (!schemaConfigured) {
                configureSchema(session)
                schemaConfigured = true
            }
            val docs = apps.take(300).map { app ->
                GenericDocument.Builder<GenericDocument.Builder<*>>(
                    "apps",
                    "pkg_${app.userSerial}_${app.packageName}",
                    SCHEMA_APP,
                )
                    .setPropertyString(PROP_LABEL, app.name)
                    .setPropertyString(PROP_PKG, app.packageName)
                    .setPropertyString(PROP_SHORTCUT_ID, "")
                    .build()
            }
            if (docs.isNotEmpty()) putDocuments(session, docs)
        }.onFailure {
            closeSession()
            FaserfLogger.d("AppSearch", "Indexing skipped: ${it.message}")
        }
    }

    suspend fun search(context: Context, query: String, limit: Int = 8): List<IndexedSearchHit> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@withContext emptyList()
            runCatching {
                val session = getOrOpenSession(context.applicationContext) ?: return@withContext emptyList()
                val spec = SearchSpec.Builder()
                    .setResultCountPerPage(limit.coerceIn(1, 20))
                    .setTermMatch(SearchSpec.TERM_MATCH_PREFIX)
                    .build()
                val results = session.search(q, spec)
                val page = nextPage(results)
                results.close()
                page.mapNotNull { hit ->
                    val doc = hit.genericDocument
                    val pkg = doc.getPropertyString(PROP_PKG).orEmpty()
                    val label = doc.getPropertyString(PROP_LABEL).orEmpty()
                    val scId = doc.getPropertyString(PROP_SHORTCUT_ID).orEmpty()
                    if (pkg.isBlank() || label.isBlank()) null
                    else IndexedSearchHit(pkg, label, isShortcut = scId.isNotBlank(), shortcutId = scId)
                }
            }.onFailure {
                closeSession()
                FaserfLogger.d("AppSearch", "Query failed: ${it.message}")
            }.getOrDefault(emptyList())
        }

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun openSession(context: Context): AppSearchSession? = suspendCancellableCoroutine { cont ->
        val asm = context.getSystemService(AppSearchManager::class.java)
        if (asm == null) {
            cont.resume(null)
            return@suspendCancellableCoroutine
        }
        val searchContext = AppSearchManager.SearchContext.Builder(DB_NAME).build()
        asm.createSearchSession(searchContext, executor) { result ->
            if (cont.isActive) cont.resume(if (result.isSuccess) result.resultValue else null)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun configureSchema(session: AppSearchSession) = suspendCancellableCoroutine { cont ->
        val schema = AppSearchSchema.Builder(SCHEMA_APP)
            .addProperty(
                AppSearchSchema.StringPropertyConfig.Builder(PROP_LABEL)
                    .setIndexingType(AppSearchSchema.StringPropertyConfig.INDEXING_TYPE_PREFIXES)
                    .setTokenizerType(AppSearchSchema.StringPropertyConfig.TOKENIZER_TYPE_PLAIN)
                    .build(),
            )
            .addProperty(AppSearchSchema.StringPropertyConfig.Builder(PROP_PKG).build())
            .addProperty(AppSearchSchema.StringPropertyConfig.Builder(PROP_SHORTCUT_ID).build())
            .build()
        val req = SetSchemaRequest.Builder().addSchemas(schema).setForceOverride(true).build()
        session.setSchema(req, executor, executor) {
            if (cont.isActive) cont.resume(Unit)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun putDocuments(session: AppSearchSession, docs: List<GenericDocument>) =
        suspendCancellableCoroutine { cont ->
            val req = PutDocumentsRequest.Builder().addGenericDocuments(docs).build()
            session.put(req, executor) {
                if (cont.isActive) cont.resume(Unit)
            }
        }

    @RequiresApi(Build.VERSION_CODES.S)
    private suspend fun nextPage(results: android.app.appsearch.SearchResults): List<android.app.appsearch.SearchResult> =
        suspendCancellableCoroutine { cont ->
            results.getNextPage(executor) { res ->
                if (cont.isActive) cont.resume(if (res.isSuccess) res.resultValue.orEmpty() else emptyList())
            }
        }
}
