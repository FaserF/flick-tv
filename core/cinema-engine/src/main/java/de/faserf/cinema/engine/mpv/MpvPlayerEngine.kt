// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import android.content.Context
import android.os.Build
import com.edde746.mpv.MpvPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Android mpv playback engine wrapping `com.edde746.mpv.MpvPlayer` (`libplayer.so`).
 * All native calls execute on a dedicated single-thread executor per instance.
 */
class MpvPlayerEngine(
    context: Context,
    private val options: AndroidEngineOptions = AndroidEngineOptions.DEFAULT,
) : PlayerEngine {

    private val appContext = context.applicationContext
    private val log = options.log
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "cinema-mpv-engine").apply { isDaemon = true }
    }
    private val released = AtomicBoolean(false)
    private val loadIdCounter = AtomicLong(0L)
    private val holdTokenCounter = AtomicLong(0L)
    private val decoderHolds = DecoderHoldGate()
    private val trackAudioOps = MpvTrackAndAudioOps(options.events)
    private val voController = MpvVoController(
        context = appContext,
        userConfig = options.userConfig,
        hdrToSdr = options.hdrToSdr,
        dolbyVisionOutputAllowed = options.dolbyVisionOutput,
        log = log,
    )
    private val surfaceController = MpvSurfaceController(
        osdRenderScale = options.osdRenderScale,
        submit = ::submit,
        currentVoProvider = { state().currentVo },
    )

    @Volatile private var listener: PlayerEngineListener? = null
    @Volatile private var player: MpvPlayer? = null
    @Volatile private var currentLoadId: Long = 0L
    @Volatile private var lastRequestedUrl: String = ""
    @Volatile private var heldForDisplay: Boolean = false
    @Volatile private var wasPausedBeforeHold: Boolean = false
    @Volatile private var steadyBudget: DemuxerBudget? = null
    @Volatile private var appliedBudget: DemuxerBudget? = null
    @Volatile private var activeSubFontsDir: File? = null
    @Volatile private var activeUserConfig: MpvUserConfig = options.userConfig

    private val engineDecoderOptions = linkedMapOf<String, String>()
    val openFailureLog: OpenFailureLog = OpenFailureLog()
    val userSubtitleFontStore: MpvSubtitleFontStore = CinemaSubtitleFontAssets.userFontStore(appContext)

    private val observer = MpvPropertyObserver(
        onStateChanged = { state ->
            surfaceController.onStateChanged(state, heldForDisplay)
            listener?.onState(state)
        },
        onFileOpened = { loadId -> options.events?.onFileOpened(loadId) },
        onFirstFrame = { options.events?.onPlaying() },
        onVideoParamsChanged = { gamma, doviProfile ->
            submit("vo-policy") { p ->
                voController.applyDolbyVisionDecoderOptions(p, doviProfile, engineDecoderOptions)
                voController.updateToneMappingReason(gamma, dolbyVisionDecoder = doviProfile != null)
                voController.applyVoTarget(p, currentCodec = state().video?.codec, currentHwdec = state().hwdec)
            }
        },
        onFormatRejected = {
            submit("format-rejected") { p ->
                voController.markFormatRejected()
                voController.applyVoTarget(p, currentCodec = state().video?.codec, currentHwdec = state().hwdec)
            }
        },
        onPreloadedHook = ::handlePreloadedHook,
        currentLoadId = { currentLoadId },
        onOpenFailure = { errorCode, reason ->
            val current = state()
            openFailureLog.record(
                url = lastRequestedUrl,
                reason = reason,
                vo = current.currentVo.orEmpty(),
                hwdec = current.hwdec.orEmpty(),
                errorCode = errorCode,
                codec = current.video?.codec.orEmpty(),
            )
        },
        onLogMessage = { prefix, level, redactedText ->
            if (level.equals("Error", ignoreCase = true) || level.equals("Fatal", ignoreCase = true)) {
                log.w(TAG, "mpv[$prefix]: $redactedText")
            }
        },
    )

    init {
        liveEngines += this
        voController.setDolbyVisionConversion(options.dolbyVisionConversion)
        voController.setHdrOutput(options.hdrOutput)
        executor.execute(::initializeNativePlayer)
    }

    fun state(): EngineState = observer.state

    override fun setListener(listener: PlayerEngineListener?) {
        this.listener = listener
        listener?.onState(observer.state)
    }

    fun attach(view: MpvVideoView) = surfaceController.attach(view, voController.surfaceHints())
    fun detach(view: MpvVideoView) = surfaceController.detach(view)

    private fun handlePreloadedHook(p: MpvPlayer, hookId: Long) {
        val hold = decoderHolds.take(currentLoadId)
        if (hold != null) {
            hold.answer(observer.state.video)
            try {
                runBlocking { withTimeoutOrNull(DECODER_HOLD_TIMEOUT_MS) { hold.released.await() } }
            } finally {
                decoderHolds.finish(hold)
            }
        }
        p.continueHook(hookId)
    }

    override fun load(request: LoadRequest): Long {
        val id = loadIdCounter.incrementAndGet()
        currentLoadId = id
        lastRequestedUrl = request.url
        decoderHolds.onLoad(id)
        options.events?.onLoad()
        submit("load") { p ->
            trackAudioOps.applyLoadRequest(p, request, activeUserConfig, heldForDisplay, voController)
        }
        return id
    }

    fun holdDecoder(): DecoderHold {
        val token = holdTokenCounter.incrementAndGet()
        val declared = CompletableDeferred<VideoInfo?>()
        decoderHolds.arm(token) { info -> declared.complete(info) }
        return object : DecoderHold {
            override suspend fun awaitVideo(): VideoInfo? = declared.await()
            override fun release() = decoderHolds.release(token)
        }
    }

    fun holdForDisplay(held: Boolean) {
        if (heldForDisplay == held) return
        heldForDisplay = held
        submit("hold-display") { p ->
            if (held) {
                wasPausedBeforeHold = observer.state.paused
                p.setProperty("pause", "yes")
            } else if (!wasPausedBeforeHold) {
                p.setProperty("pause", "no")
            }
        }
    }

    fun refreshDecoder() {
        val position = observer.state.positionSeconds
        submit("refresh-decoder") { p -> p.command("seek", position.toString(), "absolute+keyframes") }
    }

    override fun setPaused(paused: Boolean) {
        wasPausedBeforeHold = paused
        if (!heldForDisplay) submit("pause") { it.setProperty("pause", if (paused) "yes" else "no") }
    }

    override fun seek(seconds: Double, exact: Boolean) {
        val mode = if (exact) "absolute+exact" else "absolute+keyframes"
        submit("seek") { it.command("seek", seconds.coerceAtLeast(0.0).toString(), mode) }
    }

    override fun stop() = submit("stop") { it.command("stop") }
    override fun setSpeed(speed: Double) = submit("speed") { trackAudioOps.setSpeed(it, speed) }
    override fun setVolume(volume: Double) =
        submit("volume") { it.setProperty("volume", volume.coerceIn(0.0, options.volumeMax).toString()) }
    override fun setMuted(muted: Boolean) = submit("mute") { it.setProperty("mute", if (muted) "yes" else "no") }
    override fun setSubtitleDelay(seconds: Double) = submit("sub-delay") { it.setProperty("sub-delay", seconds.toString()) }
    override fun setAudioDelay(seconds: Double) = submit("audio-delay") { it.setProperty("audio-delay", seconds.toString()) }
    override fun setSubtitleLift(fraction: Double) = submit("sub-lift") { trackAudioOps.setSubtitleLift(it, fraction) }
    override fun setSubtitleStyle(style: SubtitleStyle) = submit("sub-style") { trackAudioOps.setSubtitleStyle(it, style) }
    override fun setVideoLayout(layout: VideoLayout) =
        submit("video-layout") { trackAudioOps.setVideoLayout(it, layout, surfaceController.videoView) }
    override fun selectAudioTrack(id: Long) = submit("aid") { trackAudioOps.selectAudioTrack(it, id) }
    override fun selectSubtitleTrack(id: Long?) = submit("sid") { trackAudioOps.selectSubtitleTrack(it, id) }
    fun selectSecondarySubtitleTrack(id: Long?) = submit("secondary-sid") { trackAudioOps.selectSecondarySubtitleTrack(it, id) }
    fun setDeinterlace(enabled: Boolean) = submit("deinterlace") { trackAudioOps.setDeinterlace(it, enabled) }
    fun droppedFrames(): Long =
        (player?.getInt("decoder-frame-drop-count") ?: 0).toLong() + (player?.getInt("frame-drop-count") ?: 0).toLong()

    override fun addExternalSubtitle(url: String, title: String?, language: String?, select: Boolean) =
        submit("sub-add") { trackAudioOps.addExternalSubtitle(it, url, title, language, select) }

    override fun setShaders(paths: List<String>) {
        voController.setUserShaders(paths)
        submit("shaders") { p ->
            voController.applyShaderChain(p)
            voController.applyVoTarget(p, observer.state.video?.codec, observer.state.hwdec)
        }
    }

    override fun setAmbientLighting(shaderPath: String?) {
        voController.setAmbientShader(shaderPath)
        submit("ambient") { p ->
            voController.applyShaderChain(p)
            voController.applyVoTarget(p, observer.state.video?.codec, observer.state.hwdec)
        }
    }

    override fun setAudioNormalization(enabled: Boolean) =
        submit("audio-norm") { trackAudioOps.setAudioNormalization(it, enabled) }

    fun setCenterChannelBoost(boostDb: Double) =
        submit("audio-center-boost") { trackAudioOps.setCenterChannelBoost(it, boostDb) }

    /** Validates and hot-reloads user-provided `mpv.conf` directives onto the live player. */
    fun reloadUserConfig(text: String?): MpvConfigValidationResult {
        val result = MpvConfigValidator.validate(text, log)
        activeUserConfig = result.config
        submit("reload-user-config") { p ->
            result.config.entries.forEach { (key, value) -> p.setProperty(key, value) }
        }
        return result
    }

    /** Imports a user `.ttf`/`.otf` subtitle font into persistent storage and active `sub-fonts-dir`. */
    fun importSubtitleFont(fileName: String, bytes: ByteArray): Result<File> =
        userSubtitleFontStore.importFont(fileName, bytes).onSuccess { syncImportedSubtitleFonts() }

    /** Imports a local `.ttf`/`.otf` font file into persistent storage and active `sub-fonts-dir`. */
    fun importSubtitleFont(source: File): Result<File> =
        userSubtitleFontStore.importFontFile(source).onSuccess { syncImportedSubtitleFonts() }

    private fun syncImportedSubtitleFonts() {
        val targetDir = activeSubFontsDir ?: CinemaSubtitleFontAssets.defaultSubFontsDir(appContext).also {
            activeSubFontsDir = it
        }
        runCatching { userSubtitleFontStore.syncInto(targetDir) }
            .onFailure { log.w(TAG, "Failed syncing imported subtitle font", it) }
        submit("sub-fonts-dir") { p -> p.setProperty("sub-fonts-dir", targetDir.absolutePath) }
    }

    override fun setAudioChannels(channels: AudioChannels, downmix: Downmix) =
        submit("audio-ch") { trackAudioOps.setAudioChannels(it, channels, downmix) }

    override fun setAudioPassthrough(codecs: List<String>) =
        submit("audio-spdif") { trackAudioOps.setAudioPassthrough(it, codecs, observer) }

    override fun setAudioDevice(name: String) = submit("audio-device") { trackAudioOps.setAudioDevice(it, name) }

    override fun setHdrOutput(enabled: Boolean) {
        voController.setHdrOutput(enabled)
        surfaceController.applySurfaceHints(voController.surfaceHints())
        submit("hdr-output") { p -> trackAudioOps.applyHdrState(p, voController, observer.state) }
    }

    override fun setDolbyVisionConversion(conversion: DolbyVisionConversion) {
        voController.setDolbyVisionConversion(conversion)
        submit("dv-conversion") { p ->
            voController.applyDolbyVisionDecoderOptions(p, observer.state.video?.dolbyVisionProfile, engineDecoderOptions)
        }
    }

    override fun getProperty(name: String): String? = player?.getString(name)
    override fun setProperty(name: String, value: String) = submit("set-prop") { it.setProperty(name, value) }

    override fun release() {
        if (!released.compareAndSet(false, true)) return
        liveEngines -= this
        decoderHolds.close()
        options.events?.onReleased()
        executor.execute {
            options.events?.onTerminate()
            player?.close()
            player = null
            surfaceController.closePlaceholder()
            executor.shutdown()
        }
    }

    private fun initializeNativePlayer() {
        try {
            voController.initializeCapabilities()
            surfaceController.initPlaceholder()
            val prepared = MpvTrackAndAudioOps.buildStartupOptions(
                appContext = appContext,
                options = options,
                activeUserConfig = activeUserConfig,
                userSubtitleFontStore = userSubtitleFontStore,
            )
            steadyBudget = prepared.steadyBudget
            appliedBudget = prepared.steadyBudget
            activeSubFontsDir = prepared.subFontsDir

            val created = MpvPlayer.create(appContext, observer, hookTimeoutMillis = DECODER_HOLD_TIMEOUT_MS) {
                prepared.startup.forEach { (key, value) -> setOption(key, value) }
                setLogLevel(options.logLevel ?: "warn")
            }
            observer.registerProperties(created)
            player = created
            surfaceController.rebindSurfaces()
            options.events?.onStarted()
        } catch (error: Exception) {
            val redacted = MpvRedactor.redact(error.message ?: error.javaClass.simpleName)
            log.w(TAG, "mpv native init failed: $redacted", error)
            openFailureLog.record(url = "mpv://init", reason = redacted)
        }
    }

    private fun onTrimMemory(level: Int) {
        submit("trim-memory") { p ->
            val steady = steadyBudget ?: return@submit
            val current = appliedBudget ?: return@submit
            val wanted = DemuxerBudget.forTrimLevel(steady, level) ?: return@submit
            val next = current.narrowedTo(wanted)
            if (next != current) {
                appliedBudget = next
                MpvOptions.cacheOptions(next).forEach { (k, v) -> p.setProperty(k, v) }
            }
        }
    }

    private fun submit(label: String, action: (MpvPlayer) -> Unit) {
        if (released.get()) return
        executor.execute {
            if (released.get()) return@execute
            val active = player ?: return@execute
            try {
                action(active)
            } catch (error: Exception) {
                val redacted = MpvRedactor.redact(error.message.orEmpty())
                log.w(TAG, "mpv action '$label' failed: $redacted", error)
                if (label == "load") {
                    openFailureLog.record(
                        url = lastRequestedUrl,
                        reason = error.message ?: error.javaClass.simpleName,
                        vo = observer.state.currentVo.orEmpty(),
                        hwdec = observer.state.hwdec.orEmpty(),
                        codec = observer.state.video?.codec.orEmpty(),
                    )
                }
            }
        }
    }

    companion object {
        private const val TAG = "MpvPlayerEngine"
        private const val DECODER_HOLD_TIMEOUT_MS = 10_000L
        private val liveEngines = Collections.newSetFromMap(WeakHashMap<MpvPlayerEngine, Boolean>())

        @Synchronized
        fun trimMemory(level: Int) {
            liveEngines.toList().forEach { it.onTrimMemory(level) }
        }

        fun isArm32BitAbi(): Boolean {
            val allAbis = Build.SUPPORTED_ABIS ?: return false
            if (allAbis.isEmpty()) return false
            val supported64 = Build.SUPPORTED_64_BIT_ABIS.orEmpty()
            val primary = allAbis.firstOrNull().orEmpty()
            return supported64.isEmpty() || primary.equals("armeabi-v7a", ignoreCase = true)
        }

        fun buildAudioFilterGraph(normalization: Boolean, centerChannelBoostDb: Double): String =
            MpvTrackAndAudioOps.buildAudioFilterGraph(normalization, centerChannelBoostDb)
    }
}
