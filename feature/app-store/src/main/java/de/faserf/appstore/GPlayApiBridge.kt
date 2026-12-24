// SPDX-License-Identifier: MIT
package de.faserf.appstore

/**
 * Abstracted bridge over optional `com.auroraoss:gplayapi` dependency so builds remain
 * resilient when compiled with `-Psmarthomelauncher.enableGplayApi=false`.
 */
interface GPlayApiBridge {
    val compiledIn: Boolean
    suspend fun authenticateAnonymous(dispenserUrl: String): Result<GPlayApiSession>
    suspend fun authenticateAccount(email: String, aasToken: String): Result<GPlayApiSession>
    suspend fun search(session: GPlayApiSession, query: String, limit: Int): Result<List<StoreAppListing>>
    suspend fun details(session: GPlayApiSession, packageName: String): Result<StoreAppListing?>
    suspend fun resolveDownloadUrls(
        session: GPlayApiSession,
        packageName: String,
        versionCode: Long,
        offerType: Int,
    ): Result<List<String>>
}

data class GPlayApiSession(
    val email: String,
    val authMode: StoreAuthMode,
    val nativeAuthData: Any?,
    val createdAtMs: Long = System.currentTimeMillis(),
)
