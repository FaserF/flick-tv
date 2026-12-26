package de.faserf.mediahub.controller

import kotlinx.coroutines.launch

/**
 * Parity extensions for `FaserfPlaybackController` covering 10-band EQ sliders,
 * AutoEQ import, A-B loop, LUFS target, Pitch/Speed link, Mid-Side vocal suppression,
 * Classic/Immersive look mode, Radio Browser, local audio scan, and Genius song meanings.
 */
fun FaserfPlaybackController.updateAudioLab(transform: (AudioLabDspConfig) -> AudioLabDspConfig) {
    val prevSponsorBlock = _uiState.value.audioLab.sponsorBlockEnabled
    val updated = transform(_uiState.value.audioLab)
    _uiState.value = _uiState.value.copy(
        audioLab = updated,
        softLimiterEnabled = updated.softLimiterEnabled,
    )
    // Unify sponsorBlockEnabled SSoT between configStore and audioLab
    if (updated.sponsorBlockEnabled != prevSponsorBlock ||
        configStore.current.sponsorBlockEnabled != updated.sponsorBlockEnabled
    ) {
        configStore.update { it.copy(sponsorBlockEnabled = updated.sponsorBlockEnabled) }
    }
    MediaHubDspEngine.pauseWhenMutedPolicy.enabled = updated.pauseWhenMuted
    val tenGains = DoubleArray(10) { i -> updated.bands.getOrNull(i)?.gainDb?.toDouble() ?: 0.0 }
    val preset = buildEqPreset("Custom", tenGains)
    setEqPreset(preset)
    val effSpeed = updated.speedRate.coerceIn(0.5f, 2.0f)
    val effPitch = if (updated.linkPitchSpeed) effSpeed else Math.pow(2.0, updated.pitchSemitones / 12.0).toFloat()
    setSpeedAndPitch(effSpeed, effPitch.coerceIn(0.5f, 2.0f))
}

fun FaserfPlaybackController.applyDspScene(sceneId: String) {
    val scene = MediaHubDspEngine.findSceneById(sceneId) ?: return
    val eq = scene.toEqPreset()
    val newBands = eq.bands.mapIndexed { idx, b ->
        EqBandGain(frequencyHz = b.freqHz.toFloat(), gainDb = b.gainDb.toFloat(), q = b.q.toFloat())
    }
    _uiState.value = _uiState.value.copy(
        eqPreset = eq,
        audioLab = _uiState.value.audioLab.copy(
            bands = newBands,
            dspSceneId = scene.id,
            reverbMix = scene.reverb.wetMix,
            stereoWidth = scene.spatial.stereoWidth,
            crossfeed = scene.spatial.crossfeedAmount,
        ),
        statusMessage = "DSP Scene: ${scene.name}",
    )
    configStore.update { it.copy(eqPresetName = eq.name) }
    pushDspState()
}

fun FaserfPlaybackController.applyAutoEqProfile(profileId: String) {
    val profile = MediaHubDspEngine.AUTO_EQ_PROFILES.firstOrNull { it.id.equals(profileId, ignoreCase = true) } ?: return
    val fitted = AutoEqParser.fitToTenBands(
        profile.eqPreset.bands.map { EqBandGain(it.freqHz.toFloat(), it.gainDb.toFloat(), it.q.toFloat()) },
    )
    _uiState.value = _uiState.value.copy(
        eqPreset = profile.eqPreset,
        audioLab = _uiState.value.audioLab.copy(bands = fitted, autoEqProfileId = profile.id),
        statusMessage = "AutoEQ: ${profile.brand} ${profile.modelName}",
    )
    configStore.update { it.copy(eqPresetName = profile.eqPreset.name) }
    pushDspState()
}

fun FaserfPlaybackController.setPureMusicMode(enabled: Boolean) {
    val cur = _uiState.value
    val filteredQueue = if (enabled) capabilitiesHost.filterTracks(cur.queue, pureMusicMode = true) else cur.queue
    val filteredResults = if (enabled) capabilitiesHost.filterTracks(cur.searchResults, pureMusicMode = true) else cur.searchResults
    _uiState.value = cur.copy(
        pureMusicMode = enabled,
        queue = filteredQueue,
        searchResults = filteredResults,
        statusMessage = if (enabled) "Pure Music Mode: ON (hiding video uploads)" else "Pure Music Mode: OFF",
    )
}

fun FaserfPlaybackController.setEndOfTrackSleepTimer(enabled: Boolean) {
    if (enabled) MediaHubDspEngine.sleepTimerEngine.startEndOfTrack()
    else MediaHubDspEngine.sleepTimerEngine.cancel()
    _uiState.value = _uiState.value.copy(
        sleepTimerEndOfTrack = enabled,
        statusMessage = if (enabled) "Sleep at end of track" else "Sleep timer cleared",
    )
}

fun FaserfPlaybackController.watchCurrentTrackVideo(): Boolean {
    val ui = _uiState.value
    val track = ui.track ?: return false
    val qIdx = ui.queue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
    val payload = MediaHandoffBridge.buildWatchVideoPayload(track, progressClock.currentPositionMs().coerceAtLeast(ui.positionMs), qIdx)
    val deepLink = MediaHandoffBridge.buildWatchVideoDeepLink(payload)
    val launched = MediaHandoffBridge.launchDeepLink(appContext, deepLink)
    _uiState.value = ui.copy(
        visualMode = PlayerVisualMode.VIDEO,
        statusMessage = if (launched) "Opening video at ${payload.targetPositionForVideo() / 1000}s" else "Video link ready",
    )
    return launched
}

fun FaserfPlaybackController.openArtistCrossLink(artistName: String = _uiState.value.track?.artist.orEmpty()): Boolean {
    if (artistName.isBlank()) return false
    val uri = MediaHandoffBridge.buildArtistCrossLink(artistName)
    return MediaHandoffBridge.launchDeepLink(appContext, uri)
}

fun FaserfPlaybackController.importAutoEqText(text: String): Int {
    val parsed = AutoEqParser.parse(text)
    if (parsed.isEmpty()) return 0
    val ten = AutoEqParser.fitToTenBands(parsed)
    updateAudioLab { it.copy(bands = ten) }
    return parsed.size
}

fun FaserfPlaybackController.setAbLoopPoint(startMs: Long? = null, endMs: Long? = null, clear: Boolean = false) {
    updateAudioLab { cfg ->
        if (clear) cfg.copy(abLoop = AbLoopRange())
        else cfg.copy(abLoop = AbLoopRange(startMs ?: cfg.abLoop.startMs, endMs ?: cfg.abLoop.endMs))
    }
}

fun FaserfPlaybackController.toggleLookMode() {
    val modes = MediaLookMode.entries
    val curIdx = modes.indexOf(_uiState.value.lookMode).coerceAtLeast(0)
    setLookMode(modes[(curIdx + 1) % modes.size])
}

fun FaserfPlaybackController.setLookMode(mode: MediaLookMode) {
    _uiState.value = _uiState.value.copy(
        lookMode = mode,
        amoledBlack = mode == MediaLookMode.OLED_BLACKOUT,
        statusMessage = "Look: ${mode.name.replace('_', ' ')}",
    )
}

fun FaserfPlaybackController.setAmoledBlack(enabled: Boolean) {
    _uiState.value = _uiState.value.copy(amoledBlack = enabled)
}

fun FaserfPlaybackController.setLyricsOptions(
    offsetMs: Long? = null,
    romanization: Boolean? = null,
    translation: Boolean? = null,
) {
    val cur = _uiState.value
    _uiState.value = cur.copy(
        lyricsOffsetMs = offsetMs ?: cur.lyricsOffsetMs,
        showRomanization = romanization ?: cur.showRomanization,
        showTranslation = translation ?: cur.showTranslation,
    )
}

fun FaserfPlaybackController.clearPlaybackQueue() {
    val cur = _uiState.value.track
    _uiState.value = _uiState.value.copy(queue = listOfNotNull(cur))
}

fun FaserfPlaybackController.refreshRadioTop(query: String = "") {
    val repo = RadioAndOfflineRepository(
        context = appContext,
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )
    scope.launch {
        val items = if (query.isBlank()) repo.fetchTopStations() else repo.searchStations(query)
        _uiState.value = _uiState.value.copy(radioStations = items)
    }
}

fun FaserfPlaybackController.refreshLocalAudio() {
    val repo = RadioAndOfflineRepository(
        context = appContext,
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )
    scope.launch {
        val local = repo.scanLocalAudio()
        _uiState.value = _uiState.value.copy(localTracks = local)
    }
}

fun FaserfPlaybackController.loadCurrentSongMeaning() {
    val track = _uiState.value.track ?: return
    val repo = RadioAndOfflineRepository(
        context = appContext,
        baseUrlProvider = { configStore.current.mediaHubUrl },
        tokenProvider = { configStore.current.mediaHubToken },
    )
    scope.launch {
        val summary = repo.fetchSongMeaning(track.title, track.artist)
        _uiState.value = _uiState.value.copy(songMeaning = summary)
    }
}

fun FaserfPlaybackController.recordRecentSearch(term: String) {
    val clean = term.trim()
    if (clean.isBlank()) return
    val updated = (listOf(clean) + _uiState.value.recentSearches.filterNot { it.equals(clean, ignoreCase = true) }).take(12)
    _uiState.value = _uiState.value.copy(recentSearches = updated)
}

fun FaserfPlaybackController.syncLikeToServer(track: de.faserf.mediacore.sync.PlaybackTrack, liked: Boolean) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val conn = (java.net.URL("$base/api/v1/user/like?liked=$liked").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Content-Type", "application/json")
                val tok = configStore.current.mediaHubToken.trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            val body = org.json.JSONObject()
                .put("id", track.id)
                .put("title", track.title)
                .put("artist", track.artist)
                .put("artwork", track.artworkUrl)
                .toString()
            try {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
            } finally {
                conn.disconnect()
            }
        }
    }
}
