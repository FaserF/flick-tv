// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.automation

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.flick.tv.BuildConfig
import de.faserf.automation.AutomationPermissionId
import de.faserf.automation.PermissionsHealthInspector
import de.faserf.automation.PermissionsHealthSnapshot
import de.faserf.hamqtt.AutomationDeviceAdminReceiver
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.PrivilegeCommandExecutor

internal fun launcherAccessibilityComponent(context: Context): String =
    "${context.packageName}/${LauncherAccessibilityService::class.java.name}"

internal fun launcherNotificationListenerComponent(context: Context): String =
    "${context.packageName}/${LauncherNotificationListenerService::class.java.name}"

internal fun launcherDeviceAdminComponent(context: Context): String =
    "${context.packageName}/${AutomationDeviceAdminReceiver::class.java.name}"

internal fun inspectLauncherPermissions(context: Context, isTv: Boolean): PermissionsHealthSnapshot =
    PermissionsHealthInspector.inspect(
        context = context,
        isFullFleet = BuildConfig.FULL_FLEET,
        accessibilityComponentName = launcherAccessibilityComponent(context),
        notificationListenerComponentName = launcherNotificationListenerComponent(context),
        deviceAdminComponentName = launcherDeviceAdminComponent(context),
        shizukuAvailable = PrivilegeCommandExecutor.isShizukuAvailable(context),
        rootAvailable = PrivilegeCommandExecutor.isRootAvailable(),
        isTv = isTv,
        apiLevel = Build.VERSION.SDK_INT,
    )

/**
 * Shared Compose permission launcher routing RoleManager prompts, Android runtime dialogs,
 * and direct OS Settings deep links with safe fallbacks for both Mobile and Android TV.
 */
@Composable
internal fun rememberLauncherPermissionRequester(
    onResult: () -> Unit,
): (AutomationPermissionId) -> Unit {
    val context = LocalContext.current
    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        onResult()
    }
    val runtimeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        onResult()
    }

    return remember(context, roleLauncher, runtimeLauncher, onResult) {
        { id ->
            val roleIntent = PermissionsHealthInspector.buildRoleRequestIntent(context, id)
            when {
                roleIntent != null -> {
                    runCatching { roleLauncher.launch(roleIntent) }
                        .onFailure { openSettingsFallback(context, id) }
                }
                id == AutomationPermissionId.POST_NOTIFICATIONS && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                }
                id == AutomationPermissionId.LOCATION_WIFI_SSID -> {
                    runtimeLauncher.launch(
                        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                    )
                }
                id == AutomationPermissionId.BACKGROUND_LOCATION && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    openSettingsFallback(context, id)
                }
                id == AutomationPermissionId.ACTIVITY_RECOGNITION && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION))
                }
                id == AutomationPermissionId.BLUETOOTH_CONNECT && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT))
                }
                id == AutomationPermissionId.BLUETOOTH_SCAN && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN))
                }
                id == AutomationPermissionId.CAMERA_TORCH -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.CAMERA))
                }
                id == AutomationPermissionId.CALENDAR -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR))
                }
                id == AutomationPermissionId.CONTACTS -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS))
                }
                id == AutomationPermissionId.LOCAL_NETWORK && Build.VERSION.SDK_INT >= 36 -> {
                    runtimeLauncher.launch(arrayOf(PermissionsHealthInspector.PERMISSION_ACCESS_LOCAL_NETWORK))
                }
                id == AutomationPermissionId.TELEPHONY_CALL_SMS && BuildConfig.FULL_FLEET -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.READ_PHONE_STATE))
                }
                id == AutomationPermissionId.SMS_RECEIVE_SEND && BuildConfig.FULL_FLEET -> {
                    runtimeLauncher.launch(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.SEND_SMS))
                }
                else -> openSettingsFallback(context, id)
            }
        }
    }
}

private fun openSettingsFallback(context: Context, id: AutomationPermissionId) {
    val intent = PermissionsHealthInspector.buildSettingsIntent(id, context.packageName)
    runCatching { context.startActivity(intent) }
}
