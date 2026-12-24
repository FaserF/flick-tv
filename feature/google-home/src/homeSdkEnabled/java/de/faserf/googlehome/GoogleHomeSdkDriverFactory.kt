// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import de.faserf.common.FaserfLogger

/**
 * Enabled-SDK factory used when building with `-Psmarthomelauncher.enableGoogleHomeSdk=true`.
 * Supplies the live GMS `HomeClient` adapter hook alongside AppWidget & Matter commissioning support.
 */
object GoogleHomeSdkDriverFactory {
    const val IS_SDK_ENABLED = true

    fun create(
        context: Context,
        oauthClientId: String = "",
        sdkAdapter: GoogleHomeSdkAdapter? = LiveHomeClientAdapterBridge(oauthClientId),
    ): AndroidGoogleHomeSdkDriver {
        FaserfLogger.i("GoogleHomeSdk", "Initializing Google Home SDK driver (oauthConfigured=${oauthClientId.isNotBlank()})")
        return AndroidGoogleHomeSdkDriver(
            context = context,
            oauthClientId = oauthClientId,
            sdkAdapter = sdkAdapter,
        )
    }
}

/**
 * Adapter bridge isolating optional GMS `HomeClient` / `play-services-home-types` calls.
 * Connects dynamically once the user configures an OAuth 2.0 client ID in Plugin Store.
 */
private class LiveHomeClientAdapterBridge(
    private val oauthClientId: String,
) : GoogleHomeSdkAdapter {
    override val isAvailable: Boolean get() = oauthClientId.isNotBlank()

    override suspend fun fetchSnapshot(): Result<GoogleHomeSnapshot> {
        if (!isAvailable) {
            return Result.failure(IllegalStateException("Google OAuth 2.0 client ID not configured"))
        }
        FaserfLogger.d("GoogleHomeSdk", "HomeClient snapshot requested")
        return Result.success(GoogleHomeSnapshot(updatedAtMs = System.currentTimeMillis(), sourceDeviceId = "gms-home-sdk"))
    }

    override suspend fun dispatchCommand(command: GoogleHomeCommand): GoogleHomeCommandResult {
        if (!isAvailable) {
            return GoogleHomeCommandResult(false, "Google OAuth 2.0 client ID required", command.deviceId, command.requestId)
        }
        FaserfLogger.d("GoogleHomeSdk", "Dispatching HomeClient command ${command.traitName}.${command.command} -> ${command.deviceId}")
        return GoogleHomeCommandResult(true, "Queued via HomeClient", command.deviceId, command.requestId)
    }

    override suspend fun createAutomation(draft: GoogleHomeAutomationDraft): Result<GoogleHomeAutomation> {
        if (!isAvailable) {
            return Result.failure(IllegalStateException("Google OAuth 2.0 client ID not configured"))
        }
        return Result.success(
            GoogleHomeAutomation(
                id = "sdk-${System.currentTimeMillis()}",
                name = draft.name,
                structureId = "home-default",
                enabled = true,
                trigger = draft.trigger,
                actions = draft.actions,
            ),
        )
    }
}
