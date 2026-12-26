package de.faserf.pluginstore

import android.content.res.AssetManager
import de.faserf.common.FaserfLogger
import de.faserf.plugin.AudioExtensionCatalogEntry
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginRepositoryIndex
import de.faserf.plugin.PluginTranslations
import de.faserf.plugin.PluginYamlParser
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Bundled snapshot loaded from `plugins/` (Android `AssetManager` or local directory in tests).
 */
data class BundledOfficialPluginAsset(
    val manifest: PluginManifest,
    val docsMarkdown: String,
    val translationsEn: PluginTranslations?,
    val translationsDe: PluginTranslations?,
    val pluginJs: String? = null,
    val catalogMeta: PluginCatalogMeta? = null,
)

/**
 * Complete bundled official catalog extracted from `plugins/`.
 */
data class BundledPluginCatalog(
    val repositoryIndex: PluginRepositoryIndex,
    val officialPlugins: List<BundledOfficialPluginAsset>,
    val audioExtensions: List<AudioExtensionCatalogEntry>,
)

/**
 * Loads `plugins/repository.json`, `plugins/<slug>/{config.yaml,DOCS.md,translations/{en,de}.yaml}`,
 * and `plugins/audio-extensions/index.json` without reflection or hardcoded schemas.
 */
object BundledOfficialPluginsLoader {
    private const val TAG = "BundledPluginsLoader"
    const val DEFAULT_ROOT_PATH = "plugins"

    fun loadFromAssets(
        assets: AssetManager,
        rootPath: String = DEFAULT_ROOT_PATH,
    ): BundledPluginCatalog? = loadWithReader(rootPath) { path ->
        try {
            assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: IOException) {
            FaserfLogger.d(TAG, "Bundled asset missing: $path")
            null
        }
    }

    fun loadFromDirectory(directory: File): BundledPluginCatalog? {
        if (!directory.isDirectory) return null
        return loadWithReader("") { relative ->
            val target = File(directory, relative.trimStart('/'))
            if (target.isFile) target.readText(Charsets.UTF_8) else null
        }
    }

    internal fun loadWithReader(
        rootPath: String,
        readText: (String) -> String?,
    ): BundledPluginCatalog? {
        val prefix = rootPath.trim('/').let { if (it.isEmpty()) "" else "$it/" }
        val repoJson = readText("${prefix}repository.json") ?: run {
            FaserfLogger.w(TAG, "No repository.json found under '$prefix'")
            return null
        }

        val index = try {
            PluginYamlParser.parseRepositoryIndex(repoJson)
        } catch (e: RuntimeException) {
            FaserfLogger.e(TAG, "Failed parsing bundled repository.json", e)
            return null
        }

        val changelogBySlug = readText("${prefix}changelog-cache.json")?.let(PluginChangelogCache::parse).orEmpty()

        val plugins = index.plugins.mapNotNull { entry ->
            val slugDir = "${prefix}${entry.path.trim('/')}/"
            val configYaml = readText("${slugDir}config.yaml") ?: run {
                FaserfLogger.w(TAG, "Missing config.yaml for bundled plugin '${entry.slug}'")
                return@mapNotNull null
            }
            val parsed = try {
                PluginYamlParser.parseManifest(configYaml, defaultSlug = entry.slug)
            } catch (e: RuntimeException) {
                FaserfLogger.w(TAG, "Failed parsing config.yaml for '${entry.slug}'", e)
                return@mapNotNull null
            }
            // Preserve v2 soft-uninstall flags; only core-protected plugins (e.g. app-store) are locked.
            val coreProtected = parsed.coreProtected || entry.slug == BuiltinPluginConfigBridge.SLUG_APP_STORE
            val normalizedManifest = parsed.copy(
                builtin = true,
                coreProtected = coreProtected,
                removable = !coreProtected,
            )
            val docs = readText("${slugDir}DOCS.md").orEmpty()
            val en = readText("${slugDir}translations/en.yaml")?.let {
                runCatching { PluginYamlParser.parseTranslations(it, "en") }.getOrNull()
            }
            val de = readText("${slugDir}translations/de.yaml")?.let {
                runCatching { PluginYamlParser.parseTranslations(it, "de") }.getOrNull()
            }
            val pluginJs = readText("${slugDir}plugin.js")
            BundledOfficialPluginAsset(
                manifest = normalizedManifest,
                docsMarkdown = docs,
                translationsEn = en,
                translationsDe = de,
                pluginJs = pluginJs,
                catalogMeta = changelogBySlug[entry.slug] ?: PluginChangelogCache.fallbackFor(entry.slug, index.url),
            )
        }

        val audioRel = index.audioExtensionsIndex?.trim('/').orEmpty()
            .ifEmpty { "audio-extensions/index.json" }
        val audioJson = readText("${prefix}$audioRel")
        val audioCatalog = if (!audioJson.isNullOrBlank()) {
            parseAudioCatalogWithFallbacks(audioJson)
        } else {
            emptyList()
        }

        return BundledPluginCatalog(
            repositoryIndex = index,
            officialPlugins = plugins,
            audioExtensions = audioCatalog,
        )
    }

    /**
     * Parses `audio-extensions/index.json`, honoring both `plugin-core` canonical keys
     * (`author`, `repo_url`) and `plugins/audio-extensions/index.json` keys (`maintainer`, `repository`).
     */
    internal fun parseAudioCatalogWithFallbacks(json: String): List<AudioExtensionCatalogEntry> {
        val base = try {
            PluginYamlParser.parseAudioExtensionCatalog(json)
        } catch (e: RuntimeException) {
            FaserfLogger.w(TAG, "Failed parsing bundled audio-extensions index", e)
            return emptyList()
        }
        val extraById = runCatching {
            val root = JSONObject(json)
            val arr = root.optJSONArray("extensions") ?: JSONArray()
            val map = mutableMapOf<String, JSONObject>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isNotEmpty()) map[id] = obj
            }
            map
        }.getOrDefault(emptyMap())

        return base.map { entry ->
            val raw = extraById[entry.id]
            val author = entry.author.ifBlank { raw?.optString("maintainer").orEmpty() }
            val repoUrl = entry.repoUrl.ifBlank { raw?.optString("repository").orEmpty() }
            val tags = entry.tags.ifEmpty {
                listOfNotNull(
                    raw?.optString("category")?.takeIf { it.isNotBlank() },
                    raw?.optString("provider")?.takeIf { it.isNotBlank() },
                )
            }
            entry.copy(author = author, repoUrl = repoUrl, tags = tags)
        }
    }
}
