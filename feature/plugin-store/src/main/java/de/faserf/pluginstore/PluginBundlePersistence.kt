package de.faserf.pluginstore

import de.faserf.common.FaserfLogger
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginPermission
import de.faserf.plugin.PluginUiDocument
import de.faserf.plugin.PluginUiDslCodec
import de.faserf.plugin.RemotePluginPackage
import de.faserf.plugin.sync.PluginSyncKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Disk persistence and JSON manifest codec for installed third-party GitHub & AI plugin bundles
 * stored under `<storageDir>/<slug>/{manifest.json,plugin.js,ui.json,DOCS.md,meta.json}`.
 */
internal object PluginBundlePersistence {
    private const val TAG = "PluginBundlePersistence"
    private const val FILE_MANIFEST = "manifest.json"
    private const val FILE_PLUGIN_JS = "plugin.js"
    private const val FILE_UI_JSON = "ui.json"
    private const val FILE_DOCS = "DOCS.md"
    private const val FILE_META = "meta.json"
    private val SAFE_SLUG_REGEX = Regex("""^[A-Za-z0-9._-]+$""")

    fun persist(
        storageDir: File,
        pkg: RemotePluginPackage,
        sourceUrl: String,
        kind: PluginSyncKind,
        approvedDomains: Set<String> = pkg.manifest.allowedDomains.toSet(),
        permissionApprovalToken: String? = null,
    ): File? {
        val slug = pkg.manifest.slug.trim()
        val pluginDir = resolvePluginDir(storageDir, slug) ?: return null
        return runCatching {
            pluginDir.mkdirs()
            val cleanManifest = pkg.manifest.copy(builtin = false, removable = true)
            File(pluginDir, FILE_MANIFEST).writeText(manifestToJson(cleanManifest).toString(2), Charsets.UTF_8)
            File(pluginDir, FILE_PLUGIN_JS).writeText(pkg.pluginJs.orEmpty(), Charsets.UTF_8)
            val uiFile = File(pluginDir, FILE_UI_JSON)
            if (pkg.uiDocument != null) {
                uiFile.writeText(PluginUiDslCodec.toJson(pkg.uiDocument!!, indent = 2), Charsets.UTF_8)
            } else if (uiFile.exists()) {
                uiFile.delete()
            }
            File(pluginDir, FILE_DOCS).writeText(pkg.docsMd.orEmpty(), Charsets.UTF_8)
            val metaJson = JSONObject()
                .put("slug", slug)
                .put("source_url", sourceUrl.ifBlank { pkg.repo.htmlUrl })
                .put("kind", kind.wireName)
                .put("installed_at_epoch_ms", System.currentTimeMillis())
                .put("approved_domains", JSONArray(approvedDomains.map { it.lowercase() }.sorted()))
            if (!permissionApprovalToken.isNullOrBlank()) {
                metaJson.put("permission_approval_token", permissionApprovalToken)
            }
            File(pluginDir, FILE_META).writeText(metaJson.toString(2), Charsets.UTF_8)
            pluginDir
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed persisting plugin bundle '$slug'", err)
        }.getOrNull()
    }

    fun delete(storageDir: File, slug: String): Boolean {
        val dir = resolvePluginDir(storageDir, slug) ?: return false
        return if (dir.exists()) dir.deleteRecursively() else false
    }

    fun loadAll(storageDir: File): List<PersistedPluginBundle> {
        if (!storageDir.isDirectory) return emptyList()
        val children = storageDir.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return children.mapNotNull { dir ->
            val manifestFile = File(dir, FILE_MANIFEST)
            if (!manifestFile.isFile) return@mapNotNull null
            runCatching {
                val manifest = manifestFromJson(JSONObject(manifestFile.readText(Charsets.UTF_8)), dir.name)
                    .copy(builtin = false, removable = true)
                val pluginJs = File(dir, FILE_PLUGIN_JS).takeIf { it.isFile }?.readText(Charsets.UTF_8).orEmpty()
                val uiDoc = File(dir, FILE_UI_JSON).takeIf { it.isFile }?.let { file ->
                    runCatching { PluginUiDslCodec.parse(file.readText(Charsets.UTF_8)) }
                        .onFailure { err -> FaserfLogger.w(TAG, "Ignoring invalid ui.json for '${manifest.slug}'", err) }
                        .getOrNull()
                }
                val docs = File(dir, FILE_DOCS).takeIf { it.isFile }?.readText(Charsets.UTF_8).orEmpty()
                PersistedPluginBundle(manifest, pluginJs, uiDoc, docs, loadMeta(dir, manifest))
            }.onFailure { err ->
                FaserfLogger.w(TAG, "Skipping corrupt persisted plugin dir '${dir.name}'", err)
            }.getOrNull()
        }.sortedBy { it.manifest.slug }
    }

    fun parseLiveExtensions(raw: String): List<LiveAudioExtension> {
        val arr = if (raw.trim().startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("extensions") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").trim()
                if (id.isEmpty()) continue
                add(LiveAudioExtension(id, obj.optString("name").ifBlank { id }, obj.optString("version"), obj.optString("description"), obj.optBoolean("enabled", true)))
            }
        }
    }

    private fun manifestToJson(manifest: PluginManifest): JSONObject = manifest.toJson().apply {
        val schemaObj = JSONObject()
        manifest.schema.forEach { (key, spec) ->
            schemaObj.put(
                key,
                JSONObject()
                    .put("type", spec.type.wireName)
                    .put("required", spec.required)
                    .put("is_secret", spec.isSecret)
                    .put("choices", JSONArray(spec.choices))
                    .apply {
                        spec.min?.let { put("min", it) }
                        spec.max?.let { put("max", it) }
                        spec.defaultValue?.let { put("default", it) }
                    },
            )
        }
        put("schema", schemaObj)
    }

    private fun manifestFromJson(obj: JSONObject, defaultSlug: String): PluginManifest {
        val options = buildMap<String, Any?> {
            obj.optJSONObject("options")?.let { opts ->
                for (key in opts.keys()) {
                    val value = opts.opt(key)
                    put(key, if (value === JSONObject.NULL) null else value)
                }
            }
        }
        val schema = buildMap<String, PluginOptionSpec> {
            obj.optJSONObject("schema")?.let { schemaObj ->
                for (key in schemaObj.keys()) {
                    val specObj = schemaObj.optJSONObject(key) ?: continue
                    val type = PluginOptionType.fromWire(specObj.optString("type")) ?: PluginOptionType.STR
                    put(
                        key,
                        PluginOptionSpec(
                            key = key,
                            type = type,
                            required = specObj.optBoolean("required", true),
                            min = if (specObj.has("min")) specObj.optDouble("min") else null,
                            max = if (specObj.has("max")) specObj.optDouble("max") else null,
                            choices = specObj.optJSONArray("choices").toStringList(),
                            defaultValue = specObj.opt("default")?.takeUnless { it === JSONObject.NULL },
                            isSecret = specObj.optBoolean("is_secret", type == PluginOptionType.PASSWORD),
                        ),
                    )
                }
            }
        }
        val slug = obj.optString("slug").trim().ifEmpty { defaultSlug }
        return PluginManifest(
            slug = slug,
            name = obj.optString("name").trim().ifEmpty { slug },
            version = obj.optString("version").trim().ifEmpty { "1.0.0" },
            schemaVersion = obj.optString("schema_version").trim().ifEmpty { "1.0" },
            author = obj.optString("author"),
            description = obj.optString("description"),
            url = obj.optString("url"),
            builtin = false,
            removable = true,
            engine = obj.optString("engine").trim().ifEmpty { "sandboxed:js" },
            capabilities = obj.optJSONArray("capabilities").toStringList().mapNotNull(PluginCapability::fromWire),
            permissions = obj.optJSONArray("permissions").toStringList().mapNotNull(PluginPermission::fromWire),
            allowedDomains = obj.optJSONArray("allowed_domains").toStringList(),
            options = options,
            schema = schema,
            secrets = obj.optJSONArray("secrets").toStringList(),
            requiresPlugins = obj.optJSONArray("requires_plugins").toStringList(),
        )
    }

    private fun loadMeta(dir: File, manifest: PluginManifest): PersistedPluginMeta {
        val metaFile = File(dir, FILE_META)
        if (!metaFile.isFile) {
            return PersistedPluginMeta(manifest.slug, approvedDomains = manifest.allowedDomains.map { it.lowercase() }.toSet())
        }
        val obj = JSONObject(metaFile.readText(Charsets.UTF_8))
        val approved = obj.optJSONArray("approved_domains")?.toStringList()?.map { it.lowercase() }?.toSet()
            ?: manifest.allowedDomains.map { it.lowercase() }.toSet()
        return PersistedPluginMeta(
            slug = manifest.slug,
            sourceUrl = obj.optString("source_url"),
            kind = PluginSyncKind.fromWire(obj.optString("kind")),
            installedAtEpochMs = obj.optLong("installed_at_epoch_ms", 0L),
            approvedDomains = approved,
            permissionApprovalToken = obj.optString("permission_approval_token").ifBlank { null },
        )
    }

    private fun resolvePluginDir(storageDir: File, slug: String): File? {
        val clean = slug.trim()
        if (clean.isEmpty() || clean == "." || clean == ".." || !SAFE_SLUG_REGEX.matches(clean)) {
            FaserfLogger.w(TAG, "Refusing unsafe plugin slug path: '$slug'")
            return null
        }
        storageDir.mkdirs()
        val target = File(storageDir, clean)
        if (!target.canonicalPath.startsWith(storageDir.canonicalPath + File.separator)) {
            FaserfLogger.w(TAG, "Blocked plugin path traversal for slug '$slug'")
            return null
        }
        return target
    }

    private fun JSONArray?.toStringList(): List<String> = if (this == null) emptyList() else buildList {
        for (i in 0 until length()) optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
    }
}
