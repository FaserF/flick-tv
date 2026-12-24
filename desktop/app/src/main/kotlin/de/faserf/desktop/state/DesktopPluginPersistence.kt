// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginUiDslCodec
import de.faserf.plugin.PluginYamlParser
import org.json.JSONObject
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Persisted third-party or AI-generated plugin bundle loaded from disk. */
data class PersistedPluginBundle(
    val manifest: PluginManifest,
    val sourceJs: String? = null,
    val uiDocument: PluginUiDocument? = null,
    val sourceRepoUrl: String = "",
    val kind: String = "github",
)

/**
 * Disk persistence helper for third-party GitHub & AI-generated plugins under `<dataDir>/installed-plugins/<slug>/`.
 */
class DesktopPluginPersistence(
    private val dataDir: Path,
) {
    private val pluginsDir: Path = dataDir.resolve("installed-plugins")

    fun save(
        manifest: PluginManifest,
        configYaml: String,
        sourceJs: String?,
        uiJson: String?,
        sourceRepoUrl: String = "",
        kind: String = "github",
    ) {
        val dir = pluginsDir.resolve(sanitizeSlug(manifest.slug))
        try {
            DesktopCache.createPrivateDirectories(dir)
            Files.writeString(dir.resolve("config.yaml"), configYaml)
            if (!sourceJs.isNullOrBlank()) Files.writeString(dir.resolve("plugin.js"), sourceJs)
            if (!uiJson.isNullOrBlank()) Files.writeString(dir.resolve("ui.json"), uiJson)
            val meta = JSONObject()
                .put("slug", manifest.slug)
                .put("version", manifest.version)
                .put("repo_url", sourceRepoUrl)
                .put("kind", kind)
                .put("installed_at_ms", System.currentTimeMillis())
            Files.writeString(dir.resolve("meta.json"), meta.toString(2))
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Failed to persist plugin '${manifest.slug}'" }
        }
    }

    fun loadAll(): List<PersistedPluginBundle> {
        if (!Files.isDirectory(pluginsDir)) return emptyList()
        val result = mutableListOf<PersistedPluginBundle>()
        Files.list(pluginsDir).use { stream ->
            stream.filter { Files.isDirectory(it) }.forEach { dir ->
                loadOne(dir)?.let(result::add)
            }
        }
        return result
    }

    fun delete(slug: String) {
        val dir = pluginsDir.resolve(sanitizeSlug(slug))
        if (!Files.isDirectory(dir)) return
        try {
            dir.toFile().deleteRecursively()
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Failed to delete persisted plugin '$slug'" }
        }
    }

    fun loadSourceJs(slug: String): String? {
        val file = pluginsDir.resolve(sanitizeSlug(slug)).resolve("plugin.js")
        return if (Files.isRegularFile(file)) Files.readString(file) else null
    }

    fun loadUiDocument(slug: String): PluginUiDocument? {
        val file = pluginsDir.resolve(sanitizeSlug(slug)).resolve("ui.json")
        if (!Files.isRegularFile(file)) return null
        return runCatching { PluginUiDslCodec.parse(Files.readString(file)) }
            .onFailure { err -> DesktopLog.w(TAG, err) { "Failed to parse ui.json for '$slug'" } }
            .getOrNull()
    }

    private fun loadOne(dir: Path): PersistedPluginBundle? {
        val yamlFile = dir.resolve("config.yaml")
        if (!Files.isRegularFile(yamlFile)) return null
        return try {
            val manifest = PluginYamlParser.parseManifest(Files.readString(yamlFile), defaultSlug = dir.fileName.toString())
            val jsFile = dir.resolve("plugin.js")
            val sourceJs = if (Files.isRegularFile(jsFile)) Files.readString(jsFile) else null
            val uiDoc = loadUiDocument(dir.fileName.toString())
            val metaFile = dir.resolve("meta.json")
            val meta = if (Files.isRegularFile(metaFile)) JSONObject(Files.readString(metaFile)) else JSONObject()
            PersistedPluginBundle(
                manifest = manifest,
                sourceJs = sourceJs,
                uiDocument = uiDoc,
                sourceRepoUrl = meta.optString("repo_url", ""),
                kind = meta.optString("kind", "github"),
            )
        } catch (ex: Exception) {
            DesktopLog.w(TAG, ex) { "Failed to reload persisted plugin from $dir" }
            null
        }
    }

    private fun sanitizeSlug(slug: String): String =
        slug.trim().lowercase().replace(Regex("""[^a-z0-9._-]"""), "_")

    companion object {
        private const val TAG = "DesktopPluginPersistence"
    }
}
