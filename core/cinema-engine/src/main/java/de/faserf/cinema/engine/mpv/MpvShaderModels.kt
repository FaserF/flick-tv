package de.faserf.cinema.engine.mpv

/**
 * Video shaders executed by mpv (`glsl-shaders`): NVScaler, ArtCNN, Anime4K, and custom imported GLSL files.
 */
sealed interface ShaderPreset {
    val id: String

    data object Off : ShaderPreset {
        override val id: String = "none"
    }

    data object NvScaler : ShaderPreset {
        override val id: String = "nvscaler"
    }

    data class ArtCnn(val model: ArtCnnModel, val variant: ArtCnnVariant) : ShaderPreset {
        override val id: String get() = "artcnn_${model.name.lowercase()}_${variant.slug}"
    }

    data class Anime4k(val quality: Anime4kQuality, val mode: Anime4kMode) : ShaderPreset {
        override val id: String get() = "anime4k_${quality.slug}_${mode.slug}"
    }

    data class Custom(val shader: CustomShader) : ShaderPreset {
        override val id: String get() = shader.id
    }

    companion object {
        val builtIn: List<ShaderPreset> = buildList {
            add(Off)
            add(NvScaler)
            for (model in ArtCnnModel.entries) {
                for (variant in ArtCnnVariant.entries) {
                    add(ArtCnn(model, variant))
                }
            }
            for (quality in Anime4kQuality.entries) {
                for (mode in Anime4kMode.entries) {
                    add(Anime4k(quality, mode))
                }
            }
        }

        fun of(id: String, custom: List<CustomShader> = emptyList()): ShaderPreset =
            builtIn.firstOrNull { it.id == id } ?: custom.firstOrNull { it.id == id }?.let(::Custom) ?: Off

        fun available(renderer: ShaderRenderer, custom: List<CustomShader> = emptyList()): List<ShaderPreset> =
            (builtIn + custom.map(::Custom)).filter { it.runsOn(renderer) }

        fun toggled(current: ShaderPreset, saved: ShaderPreset, available: List<ShaderPreset>): ShaderPreset = when {
            current != Off -> Off
            saved != Off -> saved
            else -> available.firstOrNull { it != Off } ?: Off
        }
    }
}

enum class ShaderRenderer {
    LIBPLACEBO,
    OPENGL_ES,
}

fun ShaderPreset.runsOn(renderer: ShaderRenderer): Boolean = when (this) {
    ShaderPreset.Off, is ShaderPreset.Anime4k, is ShaderPreset.Custom -> true
    ShaderPreset.NvScaler, is ShaderPreset.ArtCnn -> renderer == ShaderRenderer.LIBPLACEBO
}

enum class ArtCnnModel(val label: String) { C4F16("C4F16"), C4F32("C4F32") }

enum class ArtCnnVariant(val slug: String, val suffix: String) {
    NEUTRAL("neutral", ""),
    DENOISE("dn", "_DN"),
    DENOISE_SHARPEN("ds", "_DS"),
}

enum class Anime4kQuality(val slug: String, val network: String) {
    FAST("fast", "M"),
    HQ("hq", "VL"),
}

enum class Anime4kMode(val label: String, val slug: String) {
    A("A", "modeA"),
    B("B", "modeB"),
    C("C", "modeC"),
    AA("A+A", "modeAA"),
    BB("B+B", "modeBB"),
    CA("C+A", "modeCA"),
}

data class CustomShader(val id: String, val name: String, val fileName: String)

sealed interface ShaderFile {
    data class Bundled(val path: String) : ShaderFile
    data class Custom(val fileName: String) : ShaderFile
}

fun ShaderPreset.files(dynamicRange: DynamicRange?): List<ShaderFile> = when (this) {
    ShaderPreset.Off -> emptyList()
    ShaderPreset.NvScaler ->
        if (dynamicRange != null && dynamicRange != DynamicRange.SDR) {
            emptyList()
        } else {
            listOf(ShaderFile.Bundled("nvscaler/NVScaler.glsl"))
        }
    is ShaderPreset.ArtCnn -> listOf(ShaderFile.Bundled("artcnn/ArtCNN_${model.label}${variant.suffix}.glsl"))
    is ShaderPreset.Anime4k -> {
        val restore = "anime4k/Anime4K_Restore_CNN_${quality.network}.glsl"
        val upscale = "anime4k/Anime4K_Upscale_CNN_x2_${quality.network}.glsl"
        val downscale = "anime4k/Anime4K_AutoDownscalePre_x2.glsl"
        val steps = when (mode) {
            Anime4kMode.A -> listOf(restore)
            Anime4kMode.B -> listOf(restore, upscale, downscale)
            Anime4kMode.C -> listOf(upscale, downscale)
            Anime4kMode.AA -> listOf(restore, restore)
            Anime4kMode.BB -> listOf(restore, upscale, downscale, restore, upscale, downscale)
            Anime4kMode.CA -> listOf(upscale, downscale, restore)
        }
        (listOf("anime4k/Anime4K_Clamp_Highlights.glsl") + steps).map(ShaderFile::Bundled)
    }
    is ShaderPreset.Custom -> listOf(ShaderFile.Custom(shader.fileName))
}

/** Source of bundled GLSL shader files shipped with the module or host app. */
sealed interface BundledShaders {
    data class Directory(val path: String) : BundledShaders
    fun interface Packaged : BundledShaders {
        fun read(path: String): ByteArray
    }
}

/**
 * Generated GLSL shader producing dimmed blurred ambient lighting bars around letterboxed video.
 */
object AmbientLightingShader {
    private const val BRIGHTNESS = "0.50"

    val source: String = buildString {
        pass("ORIGINAL", "Save", bind = "HOOKED", body = "    return HOOKED_tex(HOOKED_pos);")
        pass(
            "SMALL",
            "Downscale",
            bind = "ORIGINAL",
            size = "ORIGINAL" to "8 /",
            body = "    vec2 uv = ORIGINAL_pos * 0.6 + 0.2;\n    return ORIGINAL_tex(uv);",
        )
        kawase("SMALL", "BLUR8A", "2.0", "Blur1")
        kawase("BLUR8A", "BLUR8B", "6.0", "Blur2")
        kawase("BLUR8B", "BLUR8C", "12.0", "Blur3")
        pass("TINY", "Downscale2", bind = "BLUR8C", size = "BLUR8C" to "8 /", body = "    return BLUR8C_tex(BLUR8C_pos);")
        kawase("TINY", "GLOW1", "3.0", "Blur4")
        kawase("GLOW1", "GLOW", "6.0", "Blur5")
        append(
            """
            //!HOOK MAIN
            //!BIND ORIGINAL
            //!BIND GLOW
            //!DESC Ambient Lighting Composite
            vec4 hook() {
                float vid_aspect = input_size.x / input_size.y;
                float out_aspect = target_size.x / target_size.y;

                vec2 scale, off;
                if (vid_aspect > out_aspect) {
                    float s = out_aspect / vid_aspect;
                    scale = vec2(1.0, s);
                    off = vec2(0.0, (1.0 - s) * 0.5);
                } else {
                    float s = vid_aspect / out_aspect;
                    scale = vec2(s, 1.0);
                    off = vec2((1.0 - s) * 0.5, 0.0);
                }

                vec2 vid_pos = (ORIGINAL_pos - off) / scale;
                if (all(greaterThanEqual(vid_pos, vec2(0.0))) &&
                    all(lessThanEqual(vid_pos, vec2(1.0)))) {
                    return ORIGINAL_tex(vid_pos);
                }
                return GLOW_tex(ORIGINAL_pos) * $BRIGHTNESS;
            }
            """.trimIndent(),
        )
        appendLine()
    }

    private fun StringBuilder.pass(
        save: String,
        desc: String,
        bind: String,
        size: Pair<String, String>? = null,
        body: String,
    ) {
        appendLine("//!HOOK MAIN")
        appendLine("//!BIND $bind")
        appendLine("//!SAVE $save")
        size?.let { (texture, divide) ->
            appendLine("//!WIDTH $texture.w $divide")
            appendLine("//!HEIGHT $texture.h $divide")
        }
        appendLine("//!DESC Ambient Lighting $desc")
        appendLine("vec4 hook() {")
        appendLine(body)
        appendLine("}")
        appendLine()
    }

    private fun StringBuilder.kawase(input: String, output: String, offset: String, desc: String) {
        appendLine("//!HOOK MAIN")
        appendLine("//!BIND $input")
        appendLine("//!SAVE $output")
        appendLine("//!WIDTH $input.w")
        appendLine("//!HEIGHT $input.h")
        appendLine("//!DESC Ambient Lighting $desc")
        appendLine("vec4 hook() {")
        appendLine("    vec2 ps = ${input}_pt;")
        appendLine("    vec4 s = ${input}_tex(${input}_pos + vec2( $offset,  $offset) * ps)")
        appendLine("           + ${input}_tex(${input}_pos + vec2( $offset, -$offset) * ps)")
        appendLine("           + ${input}_tex(${input}_pos + vec2(-$offset,  $offset) * ps)")
        appendLine("           + ${input}_tex(${input}_pos + vec2(-$offset, -$offset) * ps);")
        appendLine("    return s * 0.25;")
        appendLine("}")
        appendLine()
    }
}
