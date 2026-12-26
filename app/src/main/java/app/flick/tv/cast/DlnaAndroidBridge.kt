// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.net.wifi.WifiManager
import de.faserf.cast.dlna.DlnaAvTransportClient
import de.faserf.cast.dlna.DlnaDevice
import de.faserf.cast.dlna.DlnaResult
import de.faserf.cast.dlna.SsdpDiscovery
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.common.FaserfLogger
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android bridge over `cast-core` [SsdpDiscovery] and [DlnaAvTransportClient],
 * guarding UDP multicast SSDP discovery with a ref-safe [WifiManager.MulticastLock].
 */
class DlnaAndroidBridge(
    context: Context,
    private val soapClient: DlnaAvTransportClient = DlnaAvTransportClient(),
) {
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val devicesById = ConcurrentHashMap<String, DlnaDevice>()
    private val _targets = MutableStateFlow<List<HandoffTarget>>(emptyList())
    val targets: StateFlow<List<HandoffTarget>> = _targets.asStateFlow()

    suspend fun discover(timeoutMs: Int = 2_500): List<HandoffTarget> = withContext(Dispatchers.IO) {
        val lock = runCatching {
            wifiManager?.createMulticastLock("faserf_dlna_ssdp")?.apply { setReferenceCounted(false) }
        }.getOrNull()
        try {
            runCatching { lock?.acquire() }
                .onFailure { FaserfLogger.d(TAG, "MulticastLock acquire skipped: ${it.message}") }
            val found = try {
                withTimeoutOrNull(timeoutMs.toLong() + 1_500L) {
                    SsdpDiscovery.discover(timeoutMs = timeoutMs.toLong())
                }.orEmpty()
            } catch (e: CancellationException) {
                throw e
            } catch (err: Exception) {
                FaserfLogger.w(TAG, "DLNA SSDP discovery failed: ${err.message}", err)
                emptyList()
            }
            found.forEach { dev ->
                devicesById[dev.toHandoffTarget().id] = dev
            }
            val mapped = devicesById.values
                .map { it.toHandoffTarget() }
                .sortedBy { it.name.lowercase() }
            _targets.value = mapped
            mapped
        } finally {
            runCatching { if (lock?.isHeld == true) lock.release() }
                .onFailure { FaserfLogger.d(TAG, "MulticastLock release skipped: ${it.message}") }
        }
    }

    fun deviceFor(targetId: String): DlnaDevice? = devicesById[targetId]

    suspend fun loadMedia(
        target: HandoffTarget,
        mediaUrl: String,
        contentType: String,
        title: String,
        artist: String = "",
        artworkUrl: String = "",
        positionMs: Long = 0L,
    ): DlnaResult = withContext(Dispatchers.IO) {
        val device = devicesById[target.id]
            ?: return@withContext DlnaResult(false, "DLNA device ${target.name} not found")
        val controlUrl = device.avTransportControlUrl
            ?: return@withContext DlnaResult(false, "Missing AVTransport URL on ${target.name}")
        val setRes = soapClient.setAvTransportUri(
            controlUrl = controlUrl,
            mediaUrl = mediaUrl,
            title = title,
            contentType = contentType,
            artist = artist,
            artworkUrl = artworkUrl,
        )
        if (!setRes.ok) return@withContext setRes
        val playRes = soapClient.play(controlUrl)
        if (!playRes.ok) return@withContext playRes
        if (positionMs > 1_000L) {
            soapClient.seek(controlUrl, positionMs)
        }
        playRes
    }

    suspend fun play(targetId: String): DlnaResult = withControl(targetId) { soapClient.play(it) }
    suspend fun pause(targetId: String): DlnaResult = withControl(targetId) { soapClient.pause(it) }
    suspend fun stop(targetId: String): DlnaResult = withControl(targetId) { soapClient.stop(it) }
    suspend fun seek(targetId: String, positionMs: Long): DlnaResult = withControl(targetId) {
        soapClient.seek(it, positionMs)
    }

    suspend fun setVolume(targetId: String, volumePercent: Int): DlnaResult = withContext(Dispatchers.IO) {
        val url = devicesById[targetId]?.renderingControlUrl
            ?: return@withContext DlnaResult(false, "Missing RenderingControl URL")
        soapClient.setVolume(url, volumePercent)
    }

    private suspend fun withControl(targetId: String, block: (String) -> DlnaResult): DlnaResult =
        withContext(Dispatchers.IO) {
            val url = devicesById[targetId]?.avTransportControlUrl
                ?: return@withContext DlnaResult(false, "Missing AVTransport URL")
            block(url)
        }

    companion object {
        private const val TAG = "DlnaAndroidBridge"
    }
}
