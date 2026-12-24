// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import android.content.Context
import de.faserf.common.FaserfLogger
import de.faserf.messaginghub.core.MessagingTransportDriver

/**
 * Factory instantiated when `-Psmarthomelauncher.enableTdlib=true` is passed at build time.
 */
object TdlibDriverFactory {
    fun isCompiledIn(): Boolean = true

    fun create(
        context: Context,
        credentials: TdlibCredentials?,
    ): MessagingTransportDriver? {
        if (credentials == null || !credentials.isValid) {
            FaserfLogger.w("MessagingHub", "TDLib standalone enabled but API credentials are missing or invalid.")
            return null
        }
        return runCatching {
            TdlibMessagingDriver(context.applicationContext, credentials)
        }.onFailure { err ->
            FaserfLogger.w("MessagingHub", "Failed to initialize TDLib driver", err)
        }.getOrNull()
    }
}
