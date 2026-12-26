// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.common.EcosystemConfigStore
import de.faserf.mesh.SharedSessionClient
import de.faserf.mesh.SharedSessionConfig
import de.faserf.mesh.SharedSessionCreateRequest
import de.faserf.mesh.SharedSessionPermissionOverrides
import de.faserf.mesh.SharedSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lightweight Android host manager wrapping [SharedSessionClient] for Universal Shared Sessions
 * (Spotify Jam clone, Watch Party, Collaborative App sessions with expiring server share links).
 */
class AndroidSharedSessionHost(
    private val configStore: EcosystemConfigStore,
    private val client: SharedSessionClient = SharedSessionClient(),
) {
    private val _activeSession = MutableStateFlow<SharedSessionState?>(null)
    val activeSession: StateFlow<SharedSessionState?> = _activeSession.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private fun baseUrl(): String = configStore.current.mediaHubUrl.trim().trimEnd('/')
    private fun token(): String = configStore.current.mediaHubToken

    fun shareUrlFor(session: SharedSessionState): String {
        val base = baseUrl()
        return if (base.isNotBlank()) "$base/s/${session.shareToken}" else "/s/${session.shareToken}"
    }

    suspend fun createSession(
        title: String,
        config: SharedSessionConfig = SharedSessionConfig(),
        password: String? = null,
    ): Result<SharedSessionState> {
        val cfg = configStore.current
        return client.createSession(
            baseUrl = baseUrl(),
            bearerToken = token(),
            request = SharedSessionCreateRequest(
                title = title.ifBlank { "Shared Session" },
                hostDeviceId = cfg.deviceId.ifBlank { "android" },
                hostName = cfg.deviceName.ifBlank { "Android" },
                password = password?.takeIf { it.isNotBlank() },
                config = config,
            ),
        ).onSuccess {
            _activeSession.value = it
            _lastError.value = null
        }.onFailure { _lastError.value = it.message }
    }

    suspend fun rotateLink(sessionId: String): Result<SharedSessionState> =
        client.rotateLink(baseUrl(), sessionId, token()).onSuccess { _activeSession.value = it }

    suspend fun approveGuest(sessionId: String, guestId: String): Result<SharedSessionState> =
        client.approveGuest(baseUrl(), sessionId, guestId, token()).onSuccess { _activeSession.value = it }

    suspend fun kickGuest(sessionId: String, guestId: String): Result<SharedSessionState> =
        client.kickGuest(baseUrl(), sessionId, guestId, token()).onSuccess { _activeSession.value = it }

    suspend fun updateGuestPermissions(
        sessionId: String,
        guestId: String,
        overrides: SharedSessionPermissionOverrides,
    ): Result<SharedSessionState> =
        client.updateGuestPermissions(baseUrl(), sessionId, guestId, overrides, token())
            .onSuccess { _activeSession.value = it }

    suspend fun endSession(sessionId: String): Result<Unit> =
        client.endSession(baseUrl(), sessionId, token()).onSuccess {
            if (_activeSession.value?.sessionId == sessionId) _activeSession.value = null
        }
}
