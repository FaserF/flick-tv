// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import org.json.JSONArray
import org.json.JSONObject
import java.awt.Desktop
import java.io.IOException
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/** User-pinned generic PWA entry matching the shared fleet ledger `pwa_apps` schema. */
data class DesktopPwaAppEntry(
    val id: String,
    val name: String,
    val url: String,
    val templateId: String? = null,
    val icon: String? = null,
    val deleted: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("url", url)
        templateId?.let { put("template_id", it) }
        icon?.let { put("icon", it) }
        if (deleted) put("deleted", true)
        put("updated_at_ms", updatedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): DesktopPwaAppEntry? {
            val id = obj.optString("id").trim()
            val url = obj.optString("url").trim()
            val deleted = obj.optBoolean("deleted", false)
            if (id.isEmpty() || (url.isEmpty() && !deleted)) return null
            return DesktopPwaAppEntry(
                id = id,
                name = obj.optString("name").trim().ifEmpty { id },
                url = url,
                templateId = obj.optString("template_id").takeIf { it.isNotBlank() },
                icon = obj.optString("icon").takeIf { it.isNotBlank() },
                deleted = deleted,
                updatedAtMs = obj.optLong("updated_at_ms", 0L),
            )
        }
    }
}

/** Starter template descriptor (user always supplies their own server URL). */
data class DesktopPwaStarterTemplate(
    val id: String,
    val name: String,
    val placeholderUrl: String,
    val icon: String,
)

/**
 * Pure-JVM generic PWA app store & Chromium/Edge `--app=<url>` launcher for Compose Desktop.
 * Mirrors the `pwa_apps` JSON schema synced with Android TV, Phone, and Web PWA
 * (used instead of Android-only `de.faserf:pwa-engine-core`).
 */
class DesktopPwaLauncher(
    private val dataDir: Path = DesktopCache.dataDirectory(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val storeFile: Path = dataDir.resolve("pwa-apps.json")

    fun loadAll(): List<DesktopPwaAppEntry> {
        if (!Files.isRegularFile(storeFile)) return emptyList()
        return try {
            val arr = JSONArray(Files.readString(storeFile, Charsets.UTF_8))
            (0 until arr.length()).mapNotNull { idx ->
                arr.optJSONObject(idx)?.let(DesktopPwaAppEntry::fromJson)
            }
        } catch (ex: IOException) {
            DesktopLog.w(TAG, ex) { "Failed to read pwa-apps.json" }
            emptyList()
        } catch (ex: RuntimeException) {
            DesktopLog.w(TAG, ex) { "Failed to parse pwa-apps.json" }
            emptyList()
        }
    }

    fun loadVisible(): List<DesktopPwaAppEntry> = loadAll().filterNot { it.deleted }

    fun saveAll(apps: List<DesktopPwaAppEntry>) {
        DesktopCache.createPrivateDirectories(dataDir)
        val arr = JSONArray()
        apps.sortedBy { it.id }.forEach { arr.put(it.toJson()) }
        Files.writeString(storeFile, arr.toString(2), Charsets.UTF_8)
    }

    fun upsert(
        name: String,
        url: String,
        templateId: String? = null,
        icon: String? = null,
        idOverride: String? = null,
    ): DesktopPwaAppEntry {
        val cleanUrl = validateUrl(url).getOrThrow()
        val uri = URI(cleanUrl)
        val fallbackName = uri.host ?: "Web App"
        val slugBase = (idOverride ?: name.ifBlank { fallbackName })
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
        val entry = DesktopPwaAppEntry(
            id = slugBase.ifEmpty { "pwa-${clockMs()}" },
            name = name.trim().ifEmpty { fallbackName },
            url = cleanUrl,
            templateId = templateId,
            icon = icon,
            deleted = false,
            updatedAtMs = clockMs(),
        )
        saveAll(merge(loadAll(), listOf(entry)))
        return entry
    }

    fun remove(id: String): List<DesktopPwaAppEntry> {
        val existing = loadAll().firstOrNull { it.id == id }
        val tombstone = DesktopPwaAppEntry(
            id = id,
            name = existing?.name ?: id,
            url = existing?.url.orEmpty(),
            templateId = existing?.templateId,
            icon = existing?.icon,
            deleted = true,
            updatedAtMs = clockMs(),
        )
        val merged = merge(loadAll(), listOf(tombstone))
        saveAll(merged)
        return merged
    }

    fun mergeWithRemote(remote: List<DesktopPwaAppEntry>): List<DesktopPwaAppEntry> {
        val merged = merge(loadAll(), remote)
        saveAll(merged)
        return merged
    }

    fun exportJsonArray(): JSONArray = JSONArray().apply {
        loadAll().sortedBy { it.id }.forEach { put(it.toJson()) }
    }

    fun launch(url: String, browserOverride: Path? = null): Result<List<String>> = runCatching {
        val cleanUrl = validateUrl(url).getOrThrow()
        val browser = browserOverride ?: detectChromiumBrowser()
        if (browser != null) {
            val cmd = buildLaunchCommand(cleanUrl, browser)
            ProcessBuilder(cmd).start()
            cmd
        } else {
            check(Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                "No Chromium/Edge executable or desktop browser handler available"
            }
            Desktop.getDesktop().browse(URI(cleanUrl))
            listOf("browse", cleanUrl)
        }
    }

    companion object {
        private const val TAG = "DesktopPwaLauncher"

        val STARTER_TEMPLATES = listOf(
            DesktopPwaStarterTemplate("home-assistant", "Home Assistant", "https://ha.your-domain.example", "HA"),
            DesktopPwaStarterTemplate("nextcloud", "Nextcloud", "https://cloud.your-domain.example", "NC"),
            DesktopPwaStarterTemplate("jellyfin-web", "Jellyfin Web", "https://jellyfin.your-domain.example", "JF"),
            DesktopPwaStarterTemplate("vaultwarden", "Vaultwarden", "https://vault.your-domain.example", "VW"),
        )

        fun validateUrl(raw: String): Result<String> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return Result.failure(IllegalArgumentException("PWA URL must not be empty"))
            return runCatching {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase()
                require(scheme == "http" || scheme == "https") { "PWA URL must use http:// or https://" }
                require(!uri.host.isNullOrBlank()) { "PWA URL must include a host" }
                trimmed
            }
        }

        fun buildLaunchCommand(url: String, browserExecutable: Path): List<String> {
            val cleanUrl = validateUrl(url).getOrThrow()
            return listOf(browserExecutable.toString(), "--app=$cleanUrl")
        }

        fun merge(local: List<DesktopPwaAppEntry>, remote: List<DesktopPwaAppEntry>): List<DesktopPwaAppEntry> {
            val byId = LinkedHashMap<String, DesktopPwaAppEntry>()
            for (list in listOf(local, remote)) {
                for (entry in list) {
                    if (entry.id.isBlank()) continue
                    val existing = byId[entry.id]
                    if (existing == null || entry.updatedAtMs >= existing.updatedAtMs) {
                        byId[entry.id] = entry
                    }
                }
            }
            return byId.values.sortedBy { it.id }
        }

        fun detectChromiumBrowser(): Path? {
            val candidates = listOf(
                // Windows Edge / Chrome / Brave
                System.getenv("ProgramFiles(x86)")?.let { Path.of(it, "Microsoft", "Edge", "Application", "msedge.exe") },
                System.getenv("ProgramFiles")?.let { Path.of(it, "Microsoft", "Edge", "Application", "msedge.exe") },
                System.getenv("ProgramFiles")?.let { Path.of(it, "Google", "Chrome", "Application", "chrome.exe") },
                System.getenv("LOCALAPPDATA")?.let { Path.of(it, "Google", "Chrome", "Application", "chrome.exe") },
                System.getenv("ProgramFiles")?.let { Path.of(it, "BraveSoftware", "Brave-Browser", "Application", "brave.exe") },
                // Linux fallback
                Path.of("/usr/bin/chromium"),
                Path.of("/usr/bin/chromium-browser"),
                Path.of("/usr/bin/google-chrome"),
            )
            return candidates.firstOrNull { it != null && Files.isExecutable(it) }
        }
    }
}
