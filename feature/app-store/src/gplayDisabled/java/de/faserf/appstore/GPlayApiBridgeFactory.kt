// SPDX-License-Identifier: MIT
package de.faserf.appstore

/**
 * Fallback factory used when built with `-Psmarthomelauncher.enableGplayApi=false`.
 */
object GPlayApiBridgeFactory {
    fun create(): GPlayApiBridge = DisabledGPlayApiBridge()
}

private class DisabledGPlayApiBridge : GPlayApiBridge {
    override val compiledIn: Boolean = false

    override suspend fun authenticateAnonymous(dispenserUrl: String): Result<GPlayApiSession> =
        Result.failure(UnsupportedOperationException("gplayapi backend was disabled at build time"))

    override suspend fun authenticateAccount(email: String, aasToken: String): Result<GPlayApiSession> =
        Result.failure(UnsupportedOperationException("gplayapi backend was disabled at build time"))

    override suspend fun search(session: GPlayApiSession, query: String, limit: Int): Result<List<StoreAppListing>> =
        Result.failure(UnsupportedOperationException("gplayapi backend was disabled at build time"))

    override suspend fun details(session: GPlayApiSession, packageName: String): Result<StoreAppListing?> =
        Result.failure(UnsupportedOperationException("gplayapi backend was disabled at build time"))

    override suspend fun resolveDownloadUrls(
        session: GPlayApiSession,
        packageName: String,
        versionCode: Long,
        offerType: Int,
    ): Result<List<String>> =
        Result.failure(UnsupportedOperationException("gplayapi backend was disabled at build time"))
}
