package de.faserf.cinema.engine.mpv

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.Surface
import com.edde746.mpv.MpvPlaceholderSurface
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
    private val videoGenCounter = AtomicLong(0L)
    private val osdGenCounter = AtomicLong(0L)
    private val decoderHolds = DecoderHoldGate()
    private val voController = MpvVoController(
        context = appContext,
        userConfig = options.userConfig,
        hdrToSdr = options.hdrToSdr,
        dolbyVisionOutputAllowed = options.dolbyVisionOutput,
        log = log,
    )
    private val frameRateVote = SurfaceFrameRateVote<Surface> { surface, rate ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && surface.isValid) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                    rate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                )
            } else {
                surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    @Volatile private var listener: PlayerEngineListener? = null
    @Volatile private var player: MpvPlayer? = null
    @Volatile private var placeholder: MpvPlaceholderSurface? = null
    @Volatile private var videoSurface: Surface? = null
    @Volatile private var osdSurface: Surface? = null
    @Volatile private var videoView: MpvVideoView? = null
    @Volatile private var currentLoadId: Long = 0L
    @Volatile private var heldForDisplay: Boolean = false
    @Volatile private var wasPausedBeforeHold: Boolean = false
    @Volatile private var steadyBudget: DemuxerBudget? = null
    @Volatile private var appliedBudget: DemuxerBudget? = null

    private var audioState = AudioState()
    private var centerChannelBoostDb: Double = 0.0
    private val engineDecoderOptions = linkedMapOf<String, String>()

    private val observer = MpvPropertyObserver(
        onStateChanged = { state ->
            frameRateVote.onFrameRate((state.video?.fps ?: 0.0).toFloat())
            frameRateVote.onPlaybackSpeed(state.speed.toFloat())
            frameRateVote.onRunning(state.loaded && !state.paused && !heldForDisplay)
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

    fun attach(view: MpvVideoView) {
        videoView = view
        view.setOsdRenderScale(options.osdRenderScale)
        view.applySurfaceHints(voController.surfaceHints())
        view.setHostListener(object : MpvVideoView.HostListener {
            override fun onVideoSurfaceAvailable(surface: Surface, width: Int, height: Int) {
                videoSurface = surface
                frameRateVote.onSurfaceChanged(surface)
                rebindSurfaces()
            }

            override fun onVideoSurfaceChanged(width: Int, height: Int) {
                submit("surface-size") { p -> p.setProperty("android-surface-size", "${width}x$height") }
            }

            override fun onVideoSurfaceDestroyed() {
                videoSurface = null
                frameRateVote.onSurfaceChanged(null)
                rebindSurfaces()
            }

            override fun onOsdSurfaceAvailable(surface: Surface, width: Int, height: Int) {
                osdSurface = surface
                rebindSurfaces()
            }

            override fun onOsdSurfaceDestroyed() {
                osdSurface = null
                rebindSurfaces()
            }
        })
    }

    fun detach(view: MpvVideoView) {
        if (videoView === view) {
            view.setHostListener(null)
            videoView = null
            videoSurface = null
            osdSurface = null
            frameRateVote.onSurfaceChanged(null)
            rebindSurfaces()
        }
    }

    private fun rebindSurfaces() {
        submit("attach-surfaces") { p ->
            val targetVideo = videoSurface?.takeIf(Surface::isValid)
                ?: placeholder?.surface?.takeIf(Surface::isValid)
                ?: return@submit
            val targetOsd = osdSurface?.takeIf(Surface::isValid)
            p.attachSurfaces(
                surface = targetVideo,
                osdSurface = targetOsd,
                videoGeneration = videoGenCounter.incrementAndGet(),
                osdGeneration = osdGenCounter.incrementAndGet(),
                videoOutput = state().currentVo,
            )
        }
    }

    private fun handlePreloadedHook(p: MpvPlayer, hookId: Long) {
        val hold = decoderHolds.take(currentLoadId)
        if (hold != null) {
            val video = observer.state.video
            hold.answer(video)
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
        decoderHolds.onLoad(id)
        options.events?.onLoad()
        submit("load") { p ->
            voController.resetForNewFile()
            p.setProperty("start", if (request.startSeconds > 0.0) request.startSeconds.toString() else "none")
            if (request.headers.isNotEmpty()) {
                p.setProperty("http-header-fields", MpvOptions.formatHeaders(request.headers))
            }
            request.hwdecOverride?.let { p.setProperty("hwdec", it) }
            request.options.forEach { (k, v) -> if (!options.userConfig.overrides(k)) p.setProperty(k, v) }
            p.setProperty("pause", if (request.autoPlay && !heldForDisplay) "no" else "yes")
            options.events?.onLoadfile()
            p.command("loadfile", request.url, "replace")
            voController.applyShaderChain(p)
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

    override fun setSpeed(speed: Double) = submit("speed") { p ->
        val clamped = speed.coerceIn(0.25, 4.0)
        p.setProperty("speed", clamped.toString())
        audioState = audioState.copy(speed = clamped)
        options.events?.onAudioState(audioState)
    }

    override fun setVolume(volume: Double) =
        submit("volume") { it.setProperty("volume", volume.coerceIn(0.0, options.volumeMax).toString()) }

    override fun setMuted(muted: Boolean) = submit("mute") { it.setProperty("mute", if (muted) "yes" else "no") }
    override fun setSubtitleDelay(seconds: Double) = submit("sub-delay") { it.setProperty("sub-delay", seconds.toString()) }
    override fun setAudioDelay(seconds: Double) = submit("audio-delay") { it.setProperty("audio-delay", seconds.toString()) }
    override fun setSubtitleLift(fraction: Double) {
        val pos = ((1.0 - fraction.coerceIn(0.0, 0.5)) * 100.0).toInt().coerceIn(50, 100)
        submit("sub-lift") { it.setProperty("sub-pos", pos.toString()) }
    }

    override fun setSubtitleStyle(style: SubtitleStyle) = submit("sub-style") { p ->
        style.font?.takeIf(String::isNotBlank)?.let { p.setProperty("sub-font", it) }
        p.setProperty("sub-font-size", style.fontSize.toString())
        p.setProperty("sub-color", style.textColor)
        p.setProperty("sub-border-color", style.borderColor)
        p.setProperty("sub-back-color", style.backgroundColor)
        p.setProperty("sub-border-size", style.borderSize.toString())
        p.setProperty("sub-pos", style.pos.toString())
        p.setProperty("sub-margin-y", style.marginY.toString())
        style.marginX?.let { p.setProperty("sub-margin-x", it.toString()) }
        style.alignY?.takeIf(String::isNotBlank)?.let { p.setProperty("sub-align-y", it) }
        style.scale?.let { p.setProperty("sub-scale", it.coerceIn(0.25, 3.0).toString()) }
        p.setProperty("sub-bold", if (style.bold) "yes" else "no")
        val assOverride = style.assOverride?.takeIf(String::isNotBlank)
            ?: if (style.overrideAssStyles) "force" else "no"
        p.setProperty("sub-ass-override", assOverride)
    }

    override fun setVideoLayout(layout: VideoLayout) = submit("video-layout") { p ->
        val view = videoView
        val aspect = if (view != null && view.height > 0) view.width.toDouble() / view.height else null
        layout.properties(aspect).forEach { (k, v) -> p.setProperty(k, v) }
    }

    override fun selectAudioTrack(id: Long) = submit("aid") { it.setProperty("aid", id.toString()) }
    override fun selectSubtitleTrack(id: Long?) = submit("sid") { it.setProperty("sid", id?.toString() ?: "no") }
    fun selectSecondarySubtitleTrack(id: Long?) = submit("secondary-sid") { it.setProperty("secondary-sid", id?.toString() ?: "no") }
    fun setDeinterlace(enabled: Boolean) = submit("deinterlace") { it.setProperty("deinterlace", if (enabled) "yes" else "no") }
    fun droppedFrames(): Long = (player?.getInt("decoder-frame-drop-count") ?: 0).toLong() + (player?.getInt("frame-drop-count") ?: 0).toLong()

    override fun addExternalSubtitle(url: String, title: String?, language: String?, select: Boolean) =
        submit("sub-add") { p ->
            p.command("sub-add", url, if (select) "select" else "auto", title.orEmpty(), language.orEmpty())
        }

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

    override fun setAudioNormalization(enabled: Boolean) = submit("audio-norm") { p ->
        audioState = audioState.copy(normalization = enabled)
        applyAudioFilters(p)
        options.events?.onAudioState(audioState)
    }

    fun setCenterChannelBoost(boostDb: Double) = submit("audio-center-boost") { p ->
        centerChannelBoostDb = boostDb.coerceIn(0.0, 12.0)
        applyAudioFilters(p)
    }

    private fun applyAudioFilters(p: MpvPlayer) {
        val afValue = buildAudioFilterGraph(
            normalization = audioState.normalization,
            centerChannelBoostDb = centerChannelBoostDb,
        )
        p.setProperty("af", afValue)
    }

    override fun setAudioChannels(channels: AudioChannels, downmix: Downmix) = submit("audio-ch") { p ->
        p.setProperty("audio-channels", channels.mpvValue)
        audioState = audioState.copy(channels = channels, downmix = downmix)
        options.events?.onAudioState(audioState)
    }

    override fun setAudioPassthrough(codecs: List<String>) = submit("audio-spdif") { p ->
        val value = codecs.filter(String::isNotBlank).joinToString(",")
        p.setProperty("audio-spdif", value)
        val active = value.isNotEmpty()
        audioState = audioState.copy(passthrough = active, passthroughCodecs = codecs)
        observer.update { it.copy(audioPassthrough = active) }
        options.events?.onAudioState(audioState)
    }

    override fun setAudioDevice(name: String) = submit("audio-device") { it.setProperty("audio-device", name) }

    override fun setHdrOutput(enabled: Boolean) {
        voController.setHdrOutput(enabled)
        videoView?.post { videoView?.applySurfaceHints(voController.surfaceHints()) }
        submit("hdr-output") { p ->
            val gamma = if (observer.state.video?.dynamicRange == DynamicRange.HLG) "hlg" else "pq"
            val isHdr = observer.state.video?.dynamicRange != null && observer.state.video?.dynamicRange != DynamicRange.SDR
            voController.updateToneMappingReason(if (isHdr) gamma else null, observer.state.video?.dolbyVisionProfile != null)
            voController.applyVoTarget(p, observer.state.video?.codec, observer.state.hwdec)
        }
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
            placeholder?.close()
            placeholder = null
            executor.shutdown()
        }
    }

    private fun initializeNativePlayer() {
        voController.initializeCapabilities()
        placeholder = runCatching { MpvPlaceholderSurface.create() }.getOrNull()
        val tlsFile = options.tlsCaFile ?: runCatching {
            TrustedRoots.pemFile(File(appContext.cacheDir, "cinema-tls")).absolutePath
        }.getOrNull()
        val startup = linkedMapOf<String, String>()
        MpvOptions.applyAndroidStartupDefaults(
            options = startup,
            tv = options.tv,
            tlsCaFile = tlsFile,
            shaderCacheDir = File(appContext.cacheDir, "cinema-shaders").apply { mkdirs() }.absolutePath,
        )
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else null
        startup.putAll(osdPlaneOptions(soc, Build.HARDWARE.orEmpty(), Build.MANUFACTURER.orEmpty(), options.tv))
        startup["volume-max"] = options.volumeMax.toString()
        options.subtitleFonts?.let { fonts ->
            startup["sub-fonts-dir"] = fonts.directoryPath
            fonts.fallbackFamily?.let { startup["sub-font"] = it }
        }
        val memInfo = ActivityManager.MemoryInfo()
        appContext.getSystemService(ActivityManager::class.java)?.getMemoryInfo(memInfo)
        steadyBudget = DemuxerBudget.forDeviceMemory(memInfo.totalMem)
        steadyBudget?.let {
            appliedBudget = it
            startup.putAll(MpvOptions.cacheOptions(it))
        }
        startup.putAll(options.userConfig.entries)
        startup.putAll(options.extraOptions)

        val created = MpvPlayer.create(appContext, observer, hookTimeoutMillis = DECODER_HOLD_TIMEOUT_MS) {
            startup.forEach { (key, value) -> setOption(key, value) }
            setLogLevel(options.logLevel ?: "warn")
        }
        observer.registerProperties(created)
        player = created
        rebindSurfaces()
        options.events?.onStarted()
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
            val active = player ?: return@execute
            try {
                action(active)
            } catch (error: Exception) {
                log.w(TAG, "mpv action '$label' failed", error)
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

        fun buildAudioFilterGraph(normalization: Boolean, centerChannelBoostDb: Double): String {
            val filters = buildList {
                if (centerChannelBoostDb > 0.0) {
                    val linear = Math.pow(10.0, centerChannelBoostDb.coerceIn(0.0, 12.0) / 20.0)
                    val gain = "%.3f".format(java.util.Locale.US, linear)
                    add("pan=stereo|FL=0.5*FL+0.5*SL+0.5*BL+${gain}*FC|FR=0.5*FR+0.5*SR+0.5*BR+${gain}*FC")
                }
                if (normalization) {
                    add("dynaudnorm=f=150:g=15")
                }
            }
            return if (filters.isEmpty()) "" else "lavfi=[${filters.joinToString(",")}]"
        }
    }
}
