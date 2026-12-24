// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.messaginghub

/**
 * Runtime credentials supplied from plugin secrets vault when standalone TDLib mode is enabled.
 */
data class TdlibCredentials(
    val apiId: Int,
    val apiHash: String,
    val databaseDir: String,
) {
    val isValid: Boolean
        get() = apiId > 0 && apiHash.isNotBlank() && databaseDir.isNotBlank()
}
