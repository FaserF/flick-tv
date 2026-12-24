// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

import android.content.Context
import de.faserf.common.FaserfLogger
import de.faserf.messaginghub.core.MessagingTransportDriver

/**
 * Disabled-build stub keeping default APKs free of TDLib native `.so` binaries.
 * Enable with `-Psmarthomelauncher.enableTdlib=true`.
 */
object TdlibDriverFactory {
    fun isCompiledIn(): Boolean = false

    fun create(
        context: Context,
        credentials: TdlibCredentials?,
    ): MessagingTransportDriver? {
        if (credentials != null) {
            FaserfLogger.d("MessagingHub", "TDLib standalone requested but not compiled into this build.")
        }
        return null
    }
}
