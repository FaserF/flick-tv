package de.faserf.cinema.engine.mpv

import android.content.Context
import android.os.Build
import com.edde746.mpv.GpuVoPolicy
import com.edde746.mpv.MediaCodecQuery
import com.edde746.mpv.MpvPlayer

/**
 * Controls video output (`mediacodec` plane vs `gpu` / `gpu-next`), HDR-to-SDR tone mapping,
 * Dolby Vision Profile 5/7/8 routing, and user/ambient shader chains.
 */
internal class MpvVoController(
    private val context: Context,
    private val userConfig: MpvUserConfig,
    private val hdrToSdr: HdrToSdr,
    private val dolbyVisionOutputAllowed: Boolean,
    private val log: EngineLog,
) {
    private val reasons = linkedSetOf<String>()
    private var hdrOutput: Boolean = true
    private var dolbyVisionConversion: DolbyVisionConversion = DolbyVisionConversion.AUTO
    private var userShaders: List<String> = emptyList()
    private var ambientShader: String? = null
    private var activeVo: String? = null
    private var dvCandidates: List<GpuVoPolicy.DvDecoderCandidate> = emptyList()
    private var bigOceanAv1: Boolean = false

    fun initializeCapabilities() {
        dvCandidates = runCatching { MediaCodecQuery.dvDecoderCandidates }.getOrDefault(emptyList())
        bigOceanAv1 = runCatching { MediaCodecQuery.bigOceanAv1 }.getOrDefault(false)
    }

    fun isHdrOutputEnabled(): Boolean = hdrOutput

    fun setHdrOutput(enabled: Boolean): Boolean {
        val changed = hdrOutput != enabled
        hdrOutput = enabled
        return changed
    }

    fun setDolbyVisionConversion(conversion: DolbyVisionConversion) {
        dolbyVisionConversion = conversion
    }

    fun setUserShaders(paths: List<String>) {
        userShaders = paths.filter(String::isNotBlank)
        updateShaderReason()
    }

    fun setAmbientShader(path: String?) {
        ambientShader = path?.takeIf(String::isNotBlank)
        updateShaderReason()
    }

    fun resetForNewFile() {
        reasons.remove(GpuVoPolicy.REASON_FORMAT_REJECTED)
        reasons.remove(GpuVoPolicy.REASON_SW_DECODE)
        reasons.remove(GpuVoPolicy.REASON_CODEC_SW_DECODE)
        reasons.remove(GpuVoPolicy.REASON_HDR_ASPECTS)
        reasons.remove(GpuVoPolicy.REASON_TONE_MAP)
        reasons.remove(GpuVoPolicy.REASON_DV_RESHAPE)
        updateShaderReason()
    }

    fun markFormatRejected() {
        reasons += GpuVoPolicy.REASON_FORMAT_REJECTED
    }

    fun applyShaderChain(player: MpvPlayer) {
        if (userConfig.overrides("glsl-shaders")) return
        val combined = buildList {
            addAll(userShaders)
            ambientShader?.let(::add)
        }
        player.setProperty("glsl-shaders", combined.joinToString(":"))
        if (ambientShader != null) {
            player.setProperty("keepaspect", "no")
        }
    }

    fun applyDolbyVisionDecoderOptions(
        player: MpvPlayer,
        doviProfile: Int?,
        engineDecoderOptions: MutableMap<String, String>,
    ) {
        val displaySupportsDv = DisplayHdr.supportsDolbyVision(context)
        val routing = GpuVoPolicy.dvRouting(
            conversionMode = dolbyVisionConversion.engineValue,
            displaySupportsDv = displaySupportsDv,
            dvOutputAllowed = dolbyVisionOutputAllowed,
        )
        val nativeP5 = GpuVoPolicy.nativeDvDecoder(dvCandidates, 5) != null
        val dvOptions = GpuVoPolicy.dvDecoderOptions(
            conversionMode = routing.conversionMode,
            displaySupportsDv = routing.displaySupportsDv,
            doviProfile = doviProfile,
            nativeP5Decoder = nativeP5,
        )
        engineDecoderOptions["dolby_vision"] = if (dvOptions.dolbyVision) "1" else "0"
        engineDecoderOptions["dv_p7_mode"] = dvOptions.p7Mode
        player.setProperty(MpvUserConfig.DECODER_OPTIONS, userConfig.decoderOptions(engineDecoderOptions))

        if (GpuVoPolicy.needsDvReshaping(doviProfile, routing.conversionMode, nativeP5, softwareDecode = false)) {
            reasons += GpuVoPolicy.REASON_DV_RESHAPE
        } else {
            reasons.remove(GpuVoPolicy.REASON_DV_RESHAPE)
        }
    }

    fun updateToneMappingReason(gamma: String?, dolbyVisionDecoder: Boolean) {
        val displayTypes = DisplayHdr.hdrTypes(context)
        val needsMap = GpuVoPolicy.needsToneMapping(
            gamma = gamma,
            displayHdrTypes = displayTypes,
            dolbyVisionDecoder = dolbyVisionDecoder,
            hdrOutput = hdrOutput,
            conversionMode = hdrToSdr.mpv,
            sdkInt = Build.VERSION.SDK_INT,
        )
        if (needsMap) reasons += GpuVoPolicy.REASON_TONE_MAP else reasons.remove(GpuVoPolicy.REASON_TONE_MAP)
    }

    fun applyVoTarget(player: MpvPlayer, currentCodec: String?, currentHwdec: String?) {
        if (userConfig.overrides("vo")) return
        val target = GpuVoPolicy.targetFor(reasons) ?: "mediacodec"
        if (target == activeVo) return
        val parked = GpuVoPolicy.needsParkedRebuild(currentCodec, currentHwdec, bigOceanAv1)
        val savedVid = if (parked) player.getString("vid") else null
        if (parked && savedVid != null && savedVid != "no") {
            player.setProperty("vid", "no")
        }
        try {
            player.setProperty("vo", target)
            activeVo = target
            log.i(TAG, "Switched video output to '$target' (reasons=$reasons)")
        } finally {
            if (parked && savedVid != null && savedVid != "no") {
                player.setProperty("vid", savedVid)
            }
        }
    }

    fun surfaceHints(): SurfaceHints = SurfaceHints(sdr = !hdrOutput)

    private fun updateShaderReason() {
        if (userShaders.isNotEmpty() || ambientShader != null || userConfig.shaderPaths().isNotEmpty()) {
            reasons += GpuVoPolicy.REASON_SHADERS
        } else {
            reasons.remove(GpuVoPolicy.REASON_SHADERS)
        }
    }

    private companion object {
        const val TAG = "MpvVoController"
    }
}
