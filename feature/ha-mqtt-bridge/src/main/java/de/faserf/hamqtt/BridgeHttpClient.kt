// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp base pool for `feature:ha-mqtt-bridge` so update orchestrators
 * and REST helpers share one `ConnectionPool` and `Dispatcher`.
 */
object BridgeHttpClient {
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .dispatcher(Dispatcher().apply {
                maxRequests = 16
                maxRequestsPerHost = 6
            })
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun newBuilder(): OkHttpClient.Builder = shared.newBuilder()
}
