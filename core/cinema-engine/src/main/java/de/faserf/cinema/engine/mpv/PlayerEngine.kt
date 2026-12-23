package de.faserf.cinema.engine.mpv

/** Listener receiving ordered playback state snapshots from a [PlayerEngine]. */
fun interface PlayerEngineListener {
    fun onState(state: EngineState)
}

/** Platform-agnostic playback engine contract implemented by [MpvPlayerEngine]. */
interface PlayerEngine {
    fun setListener(listener: PlayerEngineListener?)
    fun load(request: LoadRequest): Long
    fun setPaused(paused: Boolean)
    fun seek(seconds: Double, exact: Boolean = false)
    fun stop()
    fun setSpeed(speed: Double)
    fun setVolume(volume: Double)
    fun setMuted(muted: Boolean)
    fun setSubtitleDelay(seconds: Double)
    fun setAudioDelay(seconds: Double)
    fun setSubtitleLift(fraction: Double)
    fun setSubtitleStyle(style: SubtitleStyle)
    fun setVideoLayout(layout: VideoLayout)
    fun selectAudioTrack(id: Long)
    fun selectSubtitleTrack(id: Long?)
    fun addExternalSubtitle(url: String, title: String? = null, language: String? = null, select: Boolean = true)
    fun setShaders(paths: List<String>)
    fun setAmbientLighting(shaderPath: String?)
    fun setAudioNormalization(enabled: Boolean)
    fun setAudioChannels(channels: AudioChannels, downmix: Downmix = Downmix.DEFAULT)
    fun setAudioPassthrough(codecs: List<String>)
    fun setAudioDevice(name: String)
    fun setHdrOutput(enabled: Boolean)
    fun setDolbyVisionConversion(conversion: DolbyVisionConversion)
    fun getProperty(name: String): String?
    fun setProperty(name: String, value: String)
    fun release()
}
