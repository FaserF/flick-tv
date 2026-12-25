// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Shared Device-Credential / Biometric gate used by Locked Folders, the Drawer
 * Locked Vault, and optional Hidden Apps protection.
 */
object PhoneBiometricVaultGate {
    fun isDeviceSecure(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isDeviceSecure
    }

    @Suppress("DEPRECATION")
    fun buildConfirmIntent(context: Context, title: String, description: String): Intent? {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return null
        if (!km.isDeviceSecure) return null
        return km.createConfirmDeviceCredentialIntent(title, description)
    }
}

class VaultAuthRequester(
    private val context: Context,
    private val onLaunch: (Intent) -> Unit,
    private val setPendingCallback: ((Boolean) -> Unit) -> Unit,
) {
    /**
     * Prompts device biometric / PIN confirmation if the device has a lock screen.
     * Falls back immediately to `onResult(true)` when no device lock is configured.
     */
    fun verify(title: String, description: String, onResult: (Boolean) -> Unit) {
        val intent = PhoneBiometricVaultGate.buildConfirmIntent(context, title, description)
        if (intent == null) {
            onResult(true)
            return
        }
        setPendingCallback(onResult)
        runCatching { onLaunch(intent) }.onFailure { onResult(false) }
    }
}

@Composable
fun rememberVaultAuthRequester(): VaultAuthRequester {
    val context = LocalContext.current
    val callbackHolder = remember { arrayOf<((Boolean) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val cb = callbackHolder[0]
        callbackHolder[0] = null
        cb?.invoke(result.resultCode == Activity.RESULT_OK)
    }
    return remember(context, launcher) {
        VaultAuthRequester(
            context = context,
            onLaunch = { launcher.launch(it) },
            setPendingCallback = { callbackHolder[0] = it },
        )
    }
}
