// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import de.faserf.common.FaserfLogger

/**
 * Disabled-SDK factory used for default builds (`smarthomelauncher.enableGoogleHomeSdk=false`).
 * Keeps Matter commissioning intents and Google Home AppWidget shortcuts available with zero missing SDK zip failures.
 */
object GoogleHomeSdkDriverFactory {
    const val IS_SDK_ENABLED = false

    fun create(context: Context, oauthClientId: String = ""): AndroidGoogleHomeSdkDriver {
        FaserfLogger.d("GoogleHomeSdk", "Home SDK bindings disabled at build time; using app-bridge & intent mode")
        return AndroidGoogleHomeSdkDriver(
            context = context,
            oauthClientId = oauthClientId,
            sdkAdapter = null,
        )
    }
}
