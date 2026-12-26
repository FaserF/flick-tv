// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.configbackup.ConfigDiffSummary
import de.faserf.configbackup.ConfigPlatform
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.LauncherConfigBundle
import de.faserf.configbackup.LauncherConfigCodec
import de.faserf.configbackup.LauncherConfigDiff
import de.faserf.configbackup.LauncherConfigDocument
import de.faserf.configbackup.SecretCrypto
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress

/**
 * Full v2 config export/import adapter for Windows Desktop (`de.faserf.configbackup`).
 * Supports selective section restore, AES-256-GCM secrets, JSON & ZIP, and legacy JSON import.
 */
object DesktopConfigBackupAdapter {
    fun deviceId(): String = runCatching {
        LauncherConfigCodec.sanitizeDeviceId(InetAddress.getLocalHost().hostName)
    }.getOrDefault("windows-desktop")

    fun exportDocument(
        preferences: DesktopPreferences,
        appVersion: String = "0.5.0",
        passphrase: String? = null,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
        vaultHostsJson: JSONObject = JSONObject(),
    ): LauncherConfigDocument {
        val prefsObj = JSONObject(preferences.exportJson())
        val desktopObj = JSONObject()
            .put("preferences", prefsObj)
            .put("vaultHosts", vaultHostsJson)
        val sections = JSONObject().put("desktop", desktopObj)
        val initial = LauncherConfigCodec.create(
            platform = ConfigPlatform.WINDOWS_DESKTOP,
            deviceId = deviceId(),
            deviceName = preferences.receiverName.ifBlank { "Windows Desktop" },
            appVersion = appVersion,
            sections = sections,
            includePlaintextSecrets = true,
            includedSections = selectedSections,
        )
        val filtered = LauncherConfigCodec.filterSections(initial, selectedSections)
        return LauncherConfigCodec.create(
            platform = ConfigPlatform.WINDOWS_DESKTOP,
            deviceId = initial.meta.deviceId,
            deviceName = initial.meta.deviceName,
            appVersion = appVersion,
            sections = filtered,
            secretsPassphrase = passphrase,
            includedSections = selectedSections,
        )
    }

    fun exportBytes(
        preferences: DesktopPreferences,
        asZip: Boolean,
        appVersion: String = "0.5.0",
        passphrase: String? = null,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
    ): Pair<LauncherConfigDocument, ByteArray> {
        val doc = exportDocument(preferences, appVersion, passphrase, selectedSections)
        val out = ByteArrayOutputStream()
        if (asZip) LauncherConfigBundle.writeZip(out, doc, emptyMap())
        else LauncherConfigBundle.writeJson(out, doc, pretty = true)
        return doc to out.toByteArray()
    }

    fun parseBytes(bytes: ByteArray): LauncherConfigDocument {
        val text = String(bytes, Charsets.UTF_8)
        return runCatching { LauncherConfigBundle.read(bytes).document }.getOrElse {
            // Backward compatibility for legacy raw desktop-settings.json exports
            val legacyPrefs = DesktopPreferences.importJson(text)
            exportDocument(legacyPrefs)
        }
    }

    fun previewDiff(incoming: LauncherConfigDocument, current: DesktopPreferences): ConfigDiffSummary =
        LauncherConfigDiff.summarize(incoming, exportDocument(current))

    fun applyDocument(
        current: DesktopPreferences,
        doc: LauncherConfigDocument,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
        passphrase: String? = null,
    ): Pair<DesktopPreferences, JSONObject?> {
        val filtered = LauncherConfigCodec.filterSections(doc, selectedSections)
        val prefsObj = filtered.optJSONObject("desktop")?.optJSONObject("preferences")
        val nextPrefs = if (prefsObj != null) DesktopPreferences.importJson(prefsObj.toString()) else current
        val decrypted = if (doc.secretsEnc != null && !passphrase.isNullOrBlank()) {
            runCatching { SecretCrypto.decryptSecrets(doc.secretsEnc!!, passphrase) }.getOrNull()
        } else {
            null
        }
        return nextPrefs to decrypted
    }
}
