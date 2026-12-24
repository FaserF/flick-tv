package de.faserf.mediahub.controller

import kotlinx.coroutines.launch

/**
 * Parity extensions for `FaserfPlaybackController` covering 10-band EQ sliders,
 * AutoEQ import, A-B loop, LUFS target, Pitch/Speed link, Mid-Side vocal suppression,
 * Classic/Immersive look mode, Radio Browser, local audio scan, and Genius song meanings.
 */
fun FaserfPlaybackController.updateAudioLab(transform: (AudioLabDspConfig) -> AudioLabDspConfig) {
    val updated = transform(_uiState.value.audioLab)
    _uiState.value = _uiState.value.copy(audioLab = updated)
    val tenGains = DoubleArray(10) { i -> updated.bands.getOrNull(i)?.gainDb?.toDouble() ?: 0.0 }
    val preset = buildEqPreset("Custom", tenGains)
    setEqPreset(preset)
    val effSpeed = updated.speedRate.coerceIn(0.5f, 2.0f)
    val effPitch = if (updated.linkPitchSpeed) effSpeed else Math.pow(2.0, updated.pitchSemitones / 12.0).toFloat()
    setSpeedAndPitch(effSpeed, effPitch.coerceIn(0.5f, 2.0f))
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
    val next = if (_uiState.value.lookMode == MediaLookMode.IMMERSIVE) MediaLookMode.CLASSIC else MediaLookMode.IMMERSIVE
    _uiState.value = _uiState.value.copy(lookMode = next)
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
