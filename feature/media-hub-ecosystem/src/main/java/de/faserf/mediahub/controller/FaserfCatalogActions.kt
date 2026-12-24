package de.faserf.mediahub.controller

import de.faserf.common.FaserfLogger
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Multi-provider catalog, lyrics, SponsorBlock, extensions, Together, and handoff actions
 * kept separate from [FaserfPlaybackController] to keep each file concise and maintainable.
 */
fun FaserfPlaybackController.refreshHomeAndLibrary() {
    if (!configStore.current.mediaHubConfigured) {
        _uiState.value = _uiState.value.copy(isLoadingCatalog = true, catalogError = "")
        scope.launch {
            val fallbackShelves = loadSmartFallbackShelves(this@refreshHomeAndLibrary)
            _uiState.value = _uiState.value.copy(
                homeShelves = fallbackShelves,
                isLoadingCatalog = false,
                catalogError = if (fallbackShelves.isEmpty()) "Media Hub URL not configured." else "",
                statusMessage = if (fallbackShelves.isNotEmpty()) "Media Hub not configured — showing AI picks." else _uiState.value.statusMessage,
            )
            if (serverMusicRepo.isConfigured) refreshServerMusic()
        }
        return
    }
    _uiState.value = _uiState.value.copy(isLoadingCatalog = true, catalogError = "")
    scope.launch {
        val homeRes = api.home()
        val libRes = api.library()
        val multiShelves = runCatching { multiProviderApi.fetchHomeShelves() }
            .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Multi-provider shelves failed", it) }
            .getOrDefault(emptyList())
        val shelves = if (homeRes.ok) MediaHubCatalogParser.parseHomeShelves(homeRes.body) else emptyList()
        val lib = if (libRes.ok) MediaHubCatalogParser.parseLibraryTracks(libRes.body) else emptyList()
        // Auto-populate AI/time-of-day fallback shelves whenever primary shelves are empty (HTTP error, 401, or empty 200).
        val needsFallback = shelves.isEmpty() && multiShelves.isEmpty()
        val fallbackShelves = if (needsFallback) loadSmartFallbackShelves(this@refreshHomeAndLibrary) else emptyList()
        val finalShelves = shelves.ifEmpty { fallbackShelves }
        val hasFallback = fallbackShelves.isNotEmpty()
        val err = if (!homeRes.ok && !libRes.ok && multiShelves.isEmpty() && !hasFallback) {
            "Could not reach Media Hub (HTTP ${homeRes.code})."
        } else ""
        val notice = if (needsFallback && hasFallback) {
            when {
                homeRes.ok -> "Showing AI picks while Media Hub library is empty."
                homeRes.code == 401 -> "Media Hub auth needed — showing AI picks."
                else -> "Media Hub offline (HTTP ${homeRes.code}) — showing AI picks."
            }
        } else {
            _uiState.value.statusMessage
        }
        _uiState.value = _uiState.value.copy(
            homeShelves = finalShelves,
            providerShelves = multiShelves,
            libraryTracks = lib,
            isLoadingCatalog = false,
            catalogError = err,
            statusMessage = notice,
        )
        if (serverMusicRepo.isConfigured) refreshServerMusic()
    }
}

private suspend fun loadSmartFallbackShelves(controller: FaserfPlaybackController): List<MediaShelf> =
    runCatching { SmartMusicRecommendationEngine.fetchRecommendations(controller.configStore.current) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Smart recommendation fallback failed", it) }
        .getOrNull()
        ?.shelves
        ?.mapNotNull { recShelf ->
            val tracks = recShelf.items.map { item ->
                PlaybackTrack(
                    id = item.id,
                    uri = item.streamUrl,
                    title = item.title,
                    artist = item.artist,
                    album = item.album,
                    artworkUrl = item.artworkUrl,
                    durationMs = 0L,
                    source = item.source,
                )
            }
            if (tracks.isEmpty()) null else MediaShelf(id = recShelf.id, title = recShelf.title, items = tracks)
        }
        .orEmpty()

fun FaserfPlaybackController.refreshServerMusic() {
    scope.launch {
        val snapshot = serverMusicRepo.loadOverview()
        _uiState.value = _uiState.value.copy(serverMusic = snapshot)
    }
}

fun FaserfPlaybackController.playServerInstantMix(seedItemId: String, label: String = "Instant Mix") {
    scope.launch {
        val mix = serverMusicRepo.getInstantMix(seedItemId)
        val first = mix.firstOrNull()
        if (first != null) {
            playTrack(first, mix)
            _uiState.value = _uiState.value.copy(statusMessage = "$label (${mix.size} tracks)")
        } else {
            _uiState.value = _uiState.value.copy(statusMessage = "No tracks returned for $label.")
        }
    }
}

fun FaserfPlaybackController.playServerAlbum(albumId: String) {
    scope.launch {
        val tracks = serverMusicRepo.getAlbumTracks(albumId)
        tracks.firstOrNull()?.let { playTrack(it, tracks) }
    }
}

fun FaserfPlaybackController.playServerArtist(artistId: String) {
    scope.launch {
        val tracks = serverMusicRepo.getArtistTracks(artistId)
        tracks.firstOrNull()?.let { playTrack(it, tracks) }
    }
}

fun FaserfPlaybackController.searchCatalog(
    query: String,
    providerFilter: MusicProviderFilter = _uiState.value.activeProviderFilter,
) {
    if (query.isBlank()) {
        _uiState.value = _uiState.value.copy(searchResults = emptyList())
        return
    }
    scope.launch {
        _uiState.value = _uiState.value.copy(isLoadingCatalog = true, catalogError = "")
        val results = when {
            providerFilter == MusicProviderFilter.JELLYFIN_EMBY -> {
                val needle = query.trim().lowercase()
                _uiState.value.serverMusic.tracks.filter {
                    it.title.lowercase().contains(needle) ||
                        it.artist.lowercase().contains(needle) ||
                        it.album.lowercase().contains(needle)
                }
            }
            configStore.current.mediaHubConfigured -> {
                val multi = multiProviderApi.searchFiltered(
                    query = query,
                    limit = 30,
                    source = providerFilter.apiProvider,
                )
                if (multi.items.isNotEmpty()) {
                    multi.items.map { it.toPlaybackTrack() }
                } else {
                    val res = api.search(query)
                    if (res.ok) MediaHubCatalogParser.parseSearchTracks(res.body) else emptyList()
                }
            }
            else -> emptyList()
        }
        val serverExtras = if (providerFilter == MusicProviderFilter.ALL) {
            val needle = query.trim().lowercase()
            _uiState.value.serverMusic.tracks.filter {
                it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle)
            }
        } else emptyList()
        _uiState.value = _uiState.value.copy(
            searchResults = (results + serverExtras).distinctBy { "${it.source}:${it.id}" },
            isLoadingCatalog = false,
            catalogError = "",
        )
    }
}

internal suspend fun FaserfPlaybackController.loadLyricsForTrack(track: PlaybackTrack) {
    val provider = MusicSourceProvider.fromRaw(track.source)
    val lines = when {
        provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY ->
            serverMusicRepo.fetchLyrics(track.id)
        configStore.current.mediaHubConfigured ->
            MusicQueueOperations.toDesignSystemLyrics(
                multiProviderApi.fetchLyrics(track.title, track.artist, track.durationMs, track.id),
            )
        else -> emptyList()
    }
    if (_uiState.value.track?.id == track.id && lines.isNotEmpty()) {
        _uiState.value = _uiState.value.copy(lyrics = lines)
    }
}

internal suspend fun FaserfPlaybackController.loadSponsorSegmentsForTrack(track: PlaybackTrack) {
    if (!configStore.current.sponsorBlockEnabled) return
    val provider = MusicSourceProvider.fromRaw(track.source)
    if (provider != MusicSourceProvider.YOUTUBE_MUSIC) return
    val videoId = track.id.trim().takeIf { it.matches(Regex("^[A-Za-z0-9_-]{11}$")) } ?: return
    val segs = multiProviderApi.fetchSponsorSegments(videoId).map { it.toCoreSegment() }
    if (_uiState.value.track?.id == track.id && segs.isNotEmpty()) {
        _uiState.value = _uiState.value.copy(sponsorSegments = segs)
    }
}

fun FaserfPlaybackController.refreshExtensions() {
    scope.launch {
        val res = api.extensions()
        if (res.ok) _uiState.value = _uiState.value.copy(extensions = MediaHubCatalogParser.parseExtensions(res.body), catalogError = "")
        else _uiState.value = _uiState.value.copy(catalogError = "Plugins require Media Hub admin token (HTTP ${res.code}).")
    }
}

fun FaserfPlaybackController.toggleExtension(extId: String, enabled: Boolean) {
    scope.launch {
        val res = api.toggleExtension(extId, enabled)
        if (res.ok) refreshExtensions()
        else _uiState.value = _uiState.value.copy(statusMessage = "Plugin toggle failed (HTTP ${res.code}).")
    }
}

fun FaserfPlaybackController.updateAllExtensions() {
    scope.launch {
        val res = api.updateAllExtensions()
        _uiState.value = _uiState.value.copy(statusMessage = if (res.ok) "All plugins updated." else "Plugin update failed.")
        if (res.ok) refreshExtensions()
    }
}

fun FaserfPlaybackController.refreshTogetherRooms() {
    scope.launch {
        val res = api.togetherRooms()
        if (res.ok) _uiState.value = _uiState.value.copy(togetherRooms = MediaHubCatalogParser.parseTogetherRooms(res.body))
    }
}

fun FaserfPlaybackController.createTogetherRoom(name: String) {
    scope.launch {
        val res = api.createTogetherRoom(name.ifBlank { "Living Room" })
        if (res.ok) {
            val code = runCatching {
                val root = JSONObject(res.body)
                root.optString("code").ifBlank { root.optJSONObject("room")?.optString("room_id").orEmpty() }
            }.onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed to parse room code", it) }
                .getOrNull().orEmpty()
            _uiState.value = _uiState.value.copy(togetherRoomCode = code, statusMessage = "Room created: $code")
            if (code.isNotBlank()) togetherClient.connect(code)
            refreshTogetherRooms()
        }
    }
}

fun FaserfPlaybackController.joinTogetherRoom(roomId: String) {
    val cleanId = roomId.trim().uppercase()
    if (cleanId.isBlank()) return
    scope.launch {
        val res = api.joinTogetherRoom(cleanId)
        if (res.ok) {
            _uiState.value = _uiState.value.copy(togetherRoomCode = cleanId, statusMessage = "Joined room $cleanId")
            togetherClient.connect(cleanId)
        } else {
            _uiState.value = _uiState.value.copy(statusMessage = "Room $cleanId not found (HTTP ${res.code}).")
        }
    }
}

fun FaserfPlaybackController.leaveTogetherRoom() {
    togetherClient.disconnect()
    _uiState.value = _uiState.value.copy(togetherRoomCode = "", togetherConnected = false, statusMessage = "Left Together room.")
}

fun FaserfPlaybackController.refreshCastDevices() {
    scope.launch {
        val res = api.castDevices()
        if (res.ok) _uiState.value = _uiState.value.copy(castDevices = MediaHubCatalogParser.parseCastDevices(res.body))
    }
}

fun FaserfPlaybackController.castToDevice(deviceId: String) {
    val trackId = _uiState.value.track?.id ?: return
    scope.launch {
        val res = api.castPlay(JSONObject().put("device_id", deviceId).put("track_id", trackId))
        if (res.ok) setOutputMode(PlaybackOutputMode.SERVER_REMOTE)
    }
}

fun FaserfPlaybackController.sendHandoff(targetDevice: String, onResult: ((Boolean) -> Unit)? = null) {
    val snap = _uiState.value
    val pos = progressClock.currentPositionMs().coerceAtLeast(snap.positionMs)
    scope.launch {
        val res = MediaHubHandoffClient.postHandoff(
            configStore.current.mediaHubUrl,
            configStore.current.mediaHubToken,
            targetDevice,
            snap.track,
            pos,
            snap.durationMs,
            snap.isPlaying,
        )
        _uiState.value = _uiState.value.copy(statusMessage = res.message)
        onResult?.invoke(res.ok)
    }
}

fun FaserfPlaybackController.flushOutboxAsync() {
    if (outbox.size() == 0) return
    scope.launch {
        val res = api.syncOutbox(outbox.toBatchRequestJson())
        if (res.ok) {
            val ids = runCatching { JSONObject(res.body).optJSONArray("applied") }
                .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed to parse outbox ack", it) }
                .getOrNull()
                ?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } } }.orEmpty()
            if (ids.isNotEmpty()) outbox.acknowledge(ids)
        }
    }
}
