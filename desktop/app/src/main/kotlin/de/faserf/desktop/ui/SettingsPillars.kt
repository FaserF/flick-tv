// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.DesktopAboutInfo
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfTooltipBox
import de.faserf.desktop.shell.SettingsTopPillarSpec
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.desktop.updates.FaserfGithubLinks
import de.faserf.desktop.windows.LauncherWindowsSupport
import java.awt.Desktop
import java.net.URI
import org.json.JSONObject

internal data class WindowsSettingsDeepLink(
    val id: String,
    val label: String,
    val uri: String,
    val description: String,
)

internal object DesktopAboutMetadata {
    const val LAUNCHER_REPO = "FaserF/smarthome-launcher"
    private const val DEFAULT_VERSION = "0.5.0"

    val WINDOWS_DEEP_LINKS: List<WindowsSettingsDeepLink> = listOf(
        WindowsSettingsDeepLink("display", "Display & HDR", "ms-settings:display", "Resolution, scaling, refresh rate & HDR"),
        WindowsSettingsDeepLink("sound", "Sound & Output", "ms-settings:sound", "Output devices, spatial audio & WASAPI"),
        WindowsSettingsDeepLink("network", "Network & Internet", "ms-settings:network", "Wi-Fi, Ethernet, proxy & VPN"),
        WindowsSettingsDeepLink("notifications", "Notifications", "ms-settings:notifications", "Focus Assist & desktop toast rules"),
        WindowsSettingsDeepLink("startup", "Startup Apps", "ms-settings:startupapps", "Windows login autostart apps"),
        WindowsSettingsDeepLink("privacy", "Privacy & Permissions", "ms-settings:privacy", "App permissions & security"),
        WindowsSettingsDeepLink("winupdate", "Windows Update", "ms-settings:windowsupdate", "OS patches & driver updates"),
    )

    fun buildAboutInfo(): DesktopAboutInfo {
        val pkg = DesktopAboutMetadata::class.java.`package`
        val version = pkg?.implementationVersion?.takeIf { it.isNotBlank() } ?: DEFAULT_VERSION
        val manifest = readJarManifestAttributes()
        val releaseDate = manifest["SmartHomeLauncher-Release-Date"]?.takeIf { it.isNotBlank() } ?: "Rolling"
        val channel = manifest["SmartHomeLauncher-Flavor"]?.takeIf { it.isNotBlank() } ?: "SIDELOADED"
        return DesktopAboutInfo(
            appName = LauncherWindowsSupport.APP_LABEL,
            versionName = version,
            releaseDate = releaseDate,
            buildChannel = channel,
            repoUrl = FaserfGithubLinks.repoUrl(LAUNCHER_REPO),
            docsUrl = FaserfGithubLinks.docsUrl(LAUNCHER_REPO, path = "docs/README.md"),
        )
    }

    private fun readJarManifestAttributes(): Map<String, String> = runCatching {
        val res = DesktopAboutMetadata::class.java.protectionDomain?.codeSource?.location ?: return emptyMap()
        if (!res.path.endsWith(".jar", ignoreCase = true)) return emptyMap()
        java.util.jar.JarFile(java.io.File(res.toURI())).use { jar ->
            val attrs = jar.manifest?.mainAttributes ?: return@use emptyMap()
            attrs.entries.associate { (k, v) -> k.toString() to v.toString() }
        }
    }.getOrDefault(emptyMap())

    fun releasesUrl(): String = FaserfGithubLinks.releasesUrl(LAUNCHER_REPO)

    data class BundledCodeStats(
        val files: Int,
        val lines: Int,
        val tests: Int,
        val commitId: String,
    )

    fun loadBundledCodeStats(): BundledCodeStats? = try {
        val stream = DesktopAboutMetadata::class.java.getResourceAsStream("/project_stats.json") ?: return null
        val raw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val root = JSONObject(raw)
        val codeTotal = root.optJSONObject("code")?.optJSONObject("total")
        val testTotal = root.optJSONObject("tests")?.optJSONObject("total")
        BundledCodeStats(
            files = codeTotal?.optInt("files", 0) ?: 0,
            lines = codeTotal?.optInt("lines", 0) ?: 0,
            tests = testTotal?.optInt("cases", testTotal.optInt("tests", 0)) ?: 0,
            commitId = root.optString("commit_id", "unknown").ifBlank { "unknown" },
        )
    } catch (exc: Exception) {
        System.err.println("DesktopAboutMetadata: failed to read project_stats.json (${exc.message})")
        null
    }
}

internal fun openSettingsUri(uri: String): String {
    val clean = uri.trim()
    if (clean.isBlank()) return "Empty link."
    val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
    return runCatching {
        if (clean.startsWith("ms-settings:", ignoreCase = true)) {
            if (!isWindows) return "Windows Settings links are only supported on Windows."
            ProcessBuilder("cmd", "/c", "start", "", clean).start()
            "Opened $clean"
        } else if (clean.startsWith("https://", ignoreCase = true) || clean.startsWith("http://", ignoreCase = true)) {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(clean))
                "Opened $clean"
            } else {
                "Browser launch unsupported on this platform."
            }
        } else {
            "Unsupported URI scheme."
        }
    }.getOrElse { err -> "Failed to open link: ${err.message}" }
}

@Composable
internal fun WindowsSettingsDeepLinksCard() {
    var status by remember { mutableStateOf("") }
    GlassCard(modifier = Modifier.fillMaxWidth().testTag("settings/windows_deeplinks")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Windows System Settings", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
            Text(
                "Jump directly to native Windows 11 settings pages via ms-settings: deep links.",
                color = DesktopColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            for (link in DesktopAboutMetadata.WINDOWS_DEEP_LINKS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(link.label, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                        Text(link.description, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    FaserfContextMenuArea(
                        items = {
                            desktopContextMenuItems(
                                copyLabel = "Copy URI",
                                copyText = link.uri,
                                openLabel = "Open",
                                onOpen = { status = openSettingsUri(link.uri) },
                            )
                        },
                    ) {
                        FaserfTooltipBox(text = "Open ${link.uri}") {
                            OutlinedButton(
                                modifier = Modifier.testTag("deeplink/${link.id}").faserfPointerHand(),
                                onClick = { status = openSettingsUri(link.uri) },
                            ) {
                                Text("Open")
                            }
                        }
                    }
                }
            }
            if (status.isNotBlank()) {
                Text(status, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InAppModulesSummaryCard() {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Connected In-App Modules", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
            Text(
                "Shared module configuration synced with the canonical FaserF settings specification.",
                color = DesktopColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (moduleId in SettingsTopPillarSpec.inAppModuleIds) {
                    ProviderPill(label = moduleId.replace('_', ' ').replaceFirstChar { it.uppercase() }, selected = true) {}
                }
            }
        }
    }
}

@Composable
internal fun AboutPillarCard() {
    val info = remember { DesktopAboutMetadata.buildAboutInfo() }
    val stats = remember { DesktopAboutMetadata.loadBundledCodeStats() }
    var linkStatus by remember { mutableStateOf("") }
    GlassCard(modifier = Modifier.fillMaxWidth().testTag("settings/about_card")) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(info.appName, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = DesktopColors.TextPrimary)
            Text(
                "Version ${info.versionName} · Release Date: ${info.releaseDate.orEmpty().ifBlank { "Rolling" }}",
                style = MaterialTheme.typography.bodyMedium,
                color = DesktopColors.TextPrimary,
            )
            Text(
                "Channel: ${info.buildChannel} · Repository: ${DesktopAboutMetadata.LAUNCHER_REPO}",
                style = MaterialTheme.typography.bodySmall,
                color = DesktopColors.TextMuted,
            )
            stats?.let { s ->
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("about/codebase_stats"),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    DesktopStatKpi("Files", s.files.toString())
                    DesktopStatKpi("Lines", s.lines.toString())
                    DesktopStatKpi("Tests", s.tests.toString())
                    DesktopStatKpi("Commit", s.commitId)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                info.repoUrl?.let { url ->
                    FaserfContextMenuArea(
                        items = { desktopContextMenuItems(copyLabel = "Copy Repo URL", copyText = url, openLabel = "Open", onOpen = { linkStatus = openSettingsUri(url) }) },
                    ) {
                        Button(
                            modifier = Modifier.testTag("about/repo").faserfPointerHand(),
                            onClick = { linkStatus = openSettingsUri(url) },
                        ) { Text("GitHub Repo") }
                    }
                }
                info.docsUrl?.let { url ->
                    FaserfContextMenuArea(
                        items = { desktopContextMenuItems(copyLabel = "Copy Docs URL", copyText = url, openLabel = "Open", onOpen = { linkStatus = openSettingsUri(url) }) },
                    ) {
                        OutlinedButton(
                            modifier = Modifier.testTag("about/docs").faserfPointerHand(),
                            onClick = { linkStatus = openSettingsUri(url) },
                        ) { Text("Documentation") }
                    }
                }
                val relUrl = DesktopAboutMetadata.releasesUrl()
                FaserfContextMenuArea(
                    items = { desktopContextMenuItems(copyLabel = "Copy Releases URL", copyText = relUrl, openLabel = "Open", onOpen = { linkStatus = openSettingsUri(relUrl) }) },
                ) {
                    OutlinedButton(
                        modifier = Modifier.testTag("about/releases").faserfPointerHand(),
                        onClick = { linkStatus = openSettingsUri(relUrl) },
                    ) { Text("Releases") }
                }
            }
            if (linkStatus.isNotBlank()) {
                Text(linkStatus, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Text(tr("desk_credits_line"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DesktopStatKpi(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
        Text(label, style = MaterialTheme.typography.labelSmall, color = DesktopColors.TextMuted)
    }
}
