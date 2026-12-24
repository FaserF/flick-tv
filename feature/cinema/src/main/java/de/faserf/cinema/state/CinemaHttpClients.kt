package de.faserf.cinema.state

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp connection pool & dispatcher across all Cinema networking clients
 * (`CinemaVaultManager`, `CinemaSessionCoordinator`, `CinemaDownloadWorker`,
 * `CinemaMedia3Player`, `SidecarSubtitleFetcher`, `SeerrAdminAndIssuesClient`,
 * and `JellyfinExtendedClient`).
 */
object CinemaHttpClients {
    val base: OkHttpClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
            .dispatcher(Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = 12 })
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun apiClient(connectTimeoutSec: Long = 5, readTimeoutSec: Long = 10): OkHttpClient =
        base.newBuilder()
            .connectTimeout(connectTimeoutSec, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .build()

    fun downloadClient(): OkHttpClient =
        base.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
}
