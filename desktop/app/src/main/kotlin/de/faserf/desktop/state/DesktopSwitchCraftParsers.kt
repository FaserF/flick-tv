// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsRegistry
import de.faserf.desktop.windows.WsbConfig
import de.faserf.desktop.windows.WsbMappedFolder
import org.json.JSONArray
import org.json.JSONObject

/** Pure JSON decoders for incoming SwitchCraft `switchcraft_relay` requests. */
internal object DesktopSwitchCraftParsers {
    fun parseDetectionRule(obj: JSONObject): DetectionRule? = when (obj.optString("type").lowercase()) {
        "file" -> DetectionRule.FileDetectionRule(
            path = obj.optString("path"),
            exactVersion = obj.optString("exact_version").ifBlank { null },
            minVersion = obj.optString("min_version").ifBlank { null },
        )
        "registry" -> {
            val root = when (obj.optString("root").uppercase()) {
                "HKCU", "CURRENT_USER" -> WindowsRegistry.Root.CURRENT_USER
                "HKCR", "CLASSES_ROOT" -> WindowsRegistry.Root.CLASSES_ROOT
                else -> WindowsRegistry.Root.LOCAL_MACHINE
            }
            DetectionRule.RegistryDetectionRule(
                root = root,
                keyPath = obj.optString("key_path"),
                valueName = obj.optString("value_name"),
                expectedValue = obj.optString("expected_value").ifBlank { null },
                checkExistsOnly = obj.optBoolean("check_exists_only", false),
            )
        }
        "msi" -> DetectionRule.MsiProductCodeRule(obj.optString("product_code"))
        else -> null
    }

    fun parseWsbConfig(obj: JSONObject): WsbConfig {
        val folders = buildList {
            val arr = obj.optJSONArray("mapped_folders") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                add(
                    WsbMappedFolder(
                        hostFolder = f.optString("host_folder"),
                        sandboxFolder = f.optString("sandbox_folder").ifBlank { null },
                        readOnly = f.optBoolean("read_only", true),
                    ),
                )
            }
        }
        return WsbConfig(
            mappedFolders = folders,
            networking = obj.optBoolean("networking", false),
            vGpu = obj.optBoolean("vgpu", true),
            memoryInMb = if (obj.has("memory_in_mb") && !obj.isNull("memory_in_mb")) obj.optInt("memory_in_mb") else null,
            logonCommand = obj.optString("logon_command").ifBlank { null },
        )
    }

    fun parseSapCommand(obj: JSONObject): SapPackageCommand? = when (obj.optString("command").lowercase()) {
        "single_file", "create" -> {
            val pkgs = obj.optJSONArray("packages")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
            }.orEmpty()
            SapPackageCommand.SingleFileInstaller(
                sourceServerDir = obj.optString("source_server_dir"),
                outputPath = obj.optString("output_path"),
                packages = pkgs,
                silent = obj.optBoolean("silent", false),
            )
        }
        "merge" -> SapPackageCommand.MergeUpdates(
            sourceUpdateDir = obj.optString("source_update_dir"),
            targetServerDir = obj.optString("target_server_dir"),
        )
        "list" -> SapPackageCommand.ListPackages(obj.optString("server_dir"))
        else -> null
    }
}
