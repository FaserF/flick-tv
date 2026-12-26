// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.mesh.SharedSessionClient
import de.faserf.mesh.SharedSessionConfig
import de.faserf.mesh.SharedSessionCreateRequest
import de.faserf.mesh.SharedSessionPermissionOverrides
import de.faserf.mesh.SharedSessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Desktop host coordinator wrapping [SharedSessionClient] for shareable Music Jam,
 * Cinema Watch Party, and collaborative app sessions.
 */
class DesktopSharedSessionHost(
    private val hostDeviceId: String,
    private val hostName: String,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String = { "" },
    private val client: SharedSessionClient = SharedSessionClient(),
) {
    private val _activeSession = MutableStateFlow<SharedSessionState?>(null)
    val activeSession: StateFlow<SharedSessionState?> = _activeSession.asStateFlow()

    private val _createDialogOpen = MutableStateFlow(false)
    val createDialogOpen: StateFlow<Boolean> = _createDialogOpen.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    fun openCreateDialog() { _createDialogOpen.value = true }
    fun closeCreateDialog() { _createDialogOpen.value = false }

    fun shareUrlFor(session: SharedSessionState): String {
        val base = baseUrlProvider().trim().trimEnd('/')
        return if (base.isNotBlank()) "$base/s/${session.shareToken}" else "/s/${session.shareToken}"
    }

    suspend fun createSession(
        title: String,
        config: SharedSessionConfig = SharedSessionConfig(),
        password: String? = null,
    ): Result<SharedSessionState> = client.createSession(
        baseUrl = baseUrlProvider(),
        bearerToken = tokenProvider(),
        request = SharedSessionCreateRequest(
            title = title.ifBlank { "Shared Session" },
            hostDeviceId = hostDeviceId,
            hostName = hostName,
            password = password?.takeIf { it.isNotBlank() },
            config = config,
        ),
    ).onSuccess {
        _activeSession.value = it
        _createDialogOpen.value = false
        _lastError.value = null
    }.onFailure { _lastError.value = it.message }

    suspend fun rotateLink(sessionId: String): Result<SharedSessionState> =
        client.rotateLink(baseUrlProvider(), sessionId, tokenProvider()).onSuccess { _activeSession.value = it }

    suspend fun approveGuest(sessionId: String, guestId: String): Result<SharedSessionState> =
        client.approveGuest(baseUrlProvider(), sessionId, guestId, tokenProvider()).onSuccess { _activeSession.value = it }

    suspend fun kickGuest(sessionId: String, guestId: String): Result<SharedSessionState> =
        client.kickGuest(baseUrlProvider(), sessionId, guestId, tokenProvider()).onSuccess { _activeSession.value = it }

    suspend fun updateGuestPermissions(
        sessionId: String,
        guestId: String,
        overrides: SharedSessionPermissionOverrides,
    ): Result<SharedSessionState> =
        client.updateGuestPermissions(baseUrlProvider(), sessionId, guestId, overrides, tokenProvider())
            .onSuccess { _activeSession.value = it }

    suspend fun endSession(sessionId: String): Result<Unit> =
        client.endSession(baseUrlProvider(), sessionId, tokenProvider()).onSuccess {
            if (_activeSession.value?.sessionId == sessionId) _activeSession.value = null
        }
}
