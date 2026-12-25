// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import de.faserf.common.FaserfLogger
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

internal fun persistCatalogueMetadata(
    context: Context,
    entries: List<AppEntry>,
    versionMeta: Map<String, Pair<Long, Long>> = emptyMap(),
) {
    runCatching {
        val arr = JSONArray()
        entries.forEach { e ->
            val meta = versionMeta[e.packageName]
            arr.put(
                JSONObject()
                    .put("p", e.packageName)
                    .put("n", e.name)
                    .put("s", e.system)
                    .put("b", e.artworkIsBanner)
                    .put("u", e.canUninstall)
                    .put("c", e.category)
                    .put("us", e.userSerial)
                    .put("cn", e.componentName)
                    .put("wk", e.isWorkProfile)
                    .put("pr", e.isPrivateSpace)
                    .put("ar", e.isArchived)
                    .apply {
                        if (meta != null) {
                            put("vc", meta.first)
                            put("lut", meta.second)
                        }
                    },
            )
        }
        val metaFile = File(context.filesDir, "app_catalogue_meta_v1.json")
        val tmp = File(context.filesDir, "app_catalogue_meta_v1.json.tmp")
        tmp.writeText(arr.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(metaFile)) {
            metaFile.writeText(arr.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }.onFailure { FaserfLogger.w("AndroidCatalogue", "Meta cache save failed", it) }
}
