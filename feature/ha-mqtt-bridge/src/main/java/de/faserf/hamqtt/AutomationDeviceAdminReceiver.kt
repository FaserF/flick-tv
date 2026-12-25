// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.UserHandle
import de.faserf.common.FaserfLogger

/**
 * DeviceAdminReceiver enabling instant screen-lock (`lockNow()`) and failed-unlock security triggers
 * for 1:1 Automation parity.
 */
class AutomationDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        FaserfLogger.i("DeviceAdmin", "SmartHome Launcher device admin enabled")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        FaserfLogger.i("DeviceAdmin", "SmartHome Launcher device admin disabled")
    }

    override fun onPasswordFailed(context: Context, intent: Intent, user: UserHandle) {
        super.onPasswordFailed(context, intent, user)
        AutomationRuntimeBridge.dispatchCustomBroadcast("faserf.automation.PASSWORD_FAILED")
    }
}
