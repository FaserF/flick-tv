// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import de.faserf.ambilight.HaLightSnapshot
import de.faserf.ambilight.RgbColor
import de.faserf.ambilight.SpatialHaLightClient
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfigStore
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Automatic dark-room TV bias light controller using existing Ambilight HA entities:
 * - When TV is on in the dark, Ambilight color sync is off, and all configured room lights are off,
 *   snapshots `ambilightParentEntity` and sets a gentle warm backlight (default 15%, 2700K).
 * - Restores the exact pre-bias snapshot on screen-off, cinema pause, disable, or Ambilight start.
 */
class EyeCareHaBiasController(
    ecosystemStore: EcosystemConfigStore,
    private val tuningStore: TuningConfigStore,
    private val haLiveRepo: HaLiveStateRepository,
) {
    private val lock = Mutex()
    private val lightClient = SpatialHaLightClient(
        authProvider = {
            val cfg = ecosystemStore.current
            val base = cfg.haUrl.trimEnd('/')
            val tok = cfg.haToken.trim()
            if (base.isBlank() || tok.isBlank()) null else base to tok
        },
        http = FaserfHttpPool.client(connectTimeoutMs = 4_000L, readTimeoutMs = 6_000L, writeTimeoutMs = 6_000L),
        onWarn = { msg -> FaserfLogger.w("EyeCareBias", msg) },
    )

    @Volatile
    private var biasActive: Boolean = false
    private var savedSnapshot: HaLightSnapshot? = null
    private var targetBrightnessPct: Int = 0
    private var manualOverrideUntilMs: Long = 0L

    val isBiasActive: Boolean get() = biasActive

    suspend fun evaluateDarkRoomBias(
        isTv: Boolean,
        isInteractive: Boolean,
        cinemaPaused: Boolean,
        isEveningOrNight: Boolean,
    ) = lock.withLock {
        val tuning = tuningStore.current
        val shouldRun = isTv &&
            isInteractive &&
            !cinemaPaused &&
            tuning.eyeCareEnabled &&
            tuning.eyeCareAutoBiasLight &&
            !tuning.ambilightEnabled &&
            tuning.ambilightParentEntity.isNotBlank()

        if (!shouldRun) {
            if (biasActive) restoreInternal("condition_cleared")
            if (!isInteractive || cinemaPaused) manualOverrideUntilMs = 0L
            return@withLock
        }

        val dark = runCatching { lightClient.isDarkOutside() }.getOrDefault(isEveningOrNight)
        if (!dark) {
            manualOverrideUntilMs = 0L
            if (biasActive) restoreInternal("daylight")
            return@withLock
        }

        val nowMs = System.currentTimeMillis()
        if (nowMs < manualOverrideUntilMs) return@withLock

        val roomLights = tuning.wholeEntityList()
        val liveEntities = haLiveRepo.state.value.entities.associateBy { it.entityId.lowercase() }
        val anyRoomLightOn = if (roomLights.isEmpty()) {
            false
        } else {
            roomLights.any { id ->
                val cached = liveEntities[id.lowercase()]
                if (cached != null) cached.state.equals("on", ignoreCase = true)
                else lightClient.getLightState(id, quiet404 = true)?.isOn == true
            }
        }

        if (anyRoomLightOn) {
            if (biasActive) restoreInternal("room_light_on")
            return@withLock
        }

        val parent = tuning.ambilightParentEntity.trim()
        if (biasActive) {
            // Detect manual user intervention (turned off or brightness shifted >15%) and yield.
            val live = lightClient.getLightState(parent, quiet404 = true)
            val currentPct = live?.brightness?.let { (it * 100) / 255 }
            val userTurnedOff = live != null && !live.isOn
            val userChangedBrightness = currentPct != null && targetBrightnessPct > 0 &&
                kotlin.math.abs(currentPct - targetBrightnessPct) > 15
            if (userTurnedOff || userChangedBrightness) {
                manualOverrideUntilMs = nowMs + MANUAL_OVERRIDE_COOLDOWN_MS
                biasActive = false
                savedSnapshot = null
                targetBrightnessPct = 0
                FaserfLogger.i("EyeCareBias", "Yielding to manual override on $parent for 4h")
            }
            return@withLock
        }
        val snapshot = lightClient.getLightState(parent, quiet404 = true) ?: return@withLock
        if (snapshot.isOn) return@withLock // User already turned the backlight on manually.

        savedSnapshot = snapshot
        val rgb = kelvinToBiasRgb(tuning.eyeCareBiasKelvin)
        val clampedPct = tuning.eyeCareBiasBrightnessPct.coerceIn(5, 60)
        val ok = lightClient.setColorAndBrightness(
            entityId = parent,
            rgb = rgb,
            brightnessPct = clampedPct,
            transitionSeconds = 2.0,
        )
        if (ok) {
            biasActive = true
            targetBrightnessPct = clampedPct
            FaserfLogger.i("EyeCareBias", "Dark-room bias light ON ($parent, $clampedPct%, ${tuning.eyeCareBiasKelvin}K)")
        } else {
            savedSnapshot = null
        }
    }

    suspend fun restore(reason: String) = lock.withLock {
        if (reason == "screen_off") manualOverrideUntilMs = 0L
        restoreInternal(reason)
    }

    private suspend fun restoreInternal(reason: String) {
        val snap = savedSnapshot
        biasActive = false
        savedSnapshot = null
        targetBrightnessPct = 0
        if (snap != null) {
            lightClient.restore(snap)
            FaserfLogger.i("EyeCareBias", "Bias light restored (${snap.entityId}) reason=$reason")
        }
    }

    /** Heuristic read over cached HA room climate/window entities for smart "ventilate?" tips. */
    fun haSuggestsVentilation(): Boolean {
        val entities = haLiveRepo.state.value.entities
        if (entities.isEmpty()) return false
        val anyWindowOpen = entities.any { e ->
            e.domain == "binary_sensor" &&
                (e.entityId.contains("window") || e.entityId.contains("fenster")) &&
                e.state.equals("on", ignoreCase = true)
        }
        if (anyWindowOpen) return false
        val highCo2 = entities.any { e ->
            e.domain == "sensor" && e.entityId.contains("co2") && (e.state.toDoubleOrNull() ?: 0.0) > 1000.0
        }
        val highHumidity = entities.any { e ->
            e.domain == "sensor" &&
                (e.entityId.contains("humidity") || e.entityId.contains("feucht")) &&
                (e.state.toDoubleOrNull() ?: 0.0) > 62.0
        }
        return highCo2 || highHumidity
    }

    private fun kelvinToBiasRgb(kelvin: Int): RgbColor = when {
        kelvin <= 2300 -> RgbColor(255, 147, 44)
        kelvin <= 2800 -> RgbColor(255, 169, 87)
        kelvin <= 3400 -> RgbColor(255, 193, 128)
        else -> RgbColor(255, 214, 170)
    }

    private companion object {
        const val MANUAL_OVERRIDE_COOLDOWN_MS = 4L * 3_600_000L
    }
}
