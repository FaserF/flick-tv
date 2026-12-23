package de.faserf.cinema.engine

import android.content.Context
import de.faserf.cinema.engine.mpv.BundledShaders
import de.faserf.cinema.engine.mpv.CustomShader
import de.faserf.cinema.engine.mpv.DynamicRange
import de.faserf.cinema.engine.mpv.EngineLog
import de.faserf.cinema.engine.mpv.MpvUserConfig
import de.faserf.cinema.engine.mpv.PlayerEngine
import de.faserf.cinema.engine.mpv.ShaderDirectories
import de.faserf.cinema.engine.mpv.ShaderFiles
import de.faserf.cinema.engine.mpv.ShaderPreset
import de.faserf.cinema.engine.mpv.ShaderRenderer
import de.faserf.cinema.engine.mpv.files
import java.io.File

/**
 * Coordinates bundled GLSL shader chains (`anime4k`, `artcnn`, `nvscaler`), user-imported
 * shaders, and validated custom `mpv.conf` entries.
 */
class ShaderPresetManager(
    val shaderFiles: ShaderFiles,
    private val log: EngineLog = EngineLog(),
) {
    /** Returns presets supported by the active renderer (`OPENGL_ES` or `LIBPLACEBO`). */
    fun availablePresets(custom: List<CustomShader> = emptyList()): List<ShaderPreset> =
        ShaderPreset.available(shaderFiles.renderer, custom)

    /** Resolves ordered on-disk GLSL shader file paths for [preset] and [dynamicRange]. */
    suspend fun resolveShaderChain(
        preset: ShaderPreset,
        dynamicRange: DynamicRange? = DynamicRange.SDR,
    ): List<String> {
        val entries = preset.files(dynamicRange)
        if (entries.isEmpty()) return emptyList()
        return shaderFiles.paths(entries)
    }

    /** Applies [preset] directly to [engine]. */
    suspend fun applyPreset(
        engine: PlayerEngine,
        preset: ShaderPreset,
        dynamicRange: DynamicRange? = DynamicRange.SDR,
    ) {
        val paths = resolveShaderChain(preset, dynamicRange)
        engine.setShaders(paths)
        log.i(TAG, "Applied shader preset '${preset.id}' (${paths.size} pass(es))")
    }

    /** Parses and validates raw `mpv.conf` text, returning structured warnings for skipped lines. */
    fun validateMpvConfig(rawText: String?): MpvUserConfig =
        MpvUserConfig.of(rawText, CinemaMpvStartup.APP_OWNED_SETTINGS, log)

    companion object {
        private const val TAG = "ShaderPresetManager"
        private const val ASSET_SHADERS_ROOT = "shaders"

        /** Bundled GLSL shader paths expected inside `src/main/assets/shaders/`. */
        val BUNDLED_SHADER_PATHS: List<String> = listOf(
            "nvscaler/NVScaler.glsl",
            "artcnn/ArtCNN_C4F16.glsl",
            "artcnn/ArtCNN_C4F16_DN.glsl",
            "artcnn/ArtCNN_C4F16_DS.glsl",
            "artcnn/ArtCNN_C4F32.glsl",
            "artcnn/ArtCNN_C4F32_DN.glsl",
            "artcnn/ArtCNN_C4F32_DS.glsl",
            "anime4k/Anime4K_Clamp_Highlights.glsl",
            "anime4k/Anime4K_Restore_CNN_M.glsl",
            "anime4k/Anime4K_Restore_CNN_VL.glsl",
            "anime4k/Anime4K_Upscale_CNN_x2_M.glsl",
            "anime4k/Anime4K_Upscale_CNN_x2_VL.glsl",
            "anime4k/Anime4K_AutoDownscalePre_x2.glsl",
        )

        /** Creates an Android asset-backed [ShaderPresetManager] extracting shaders on demand. */
        fun forAndroid(
            context: Context,
            renderer: ShaderRenderer = ShaderRenderer.OPENGL_ES,
            log: EngineLog = EngineLog(),
        ): ShaderPresetManager {
            val appContext = context.applicationContext
            val packaged = BundledShaders.Packaged { relPath ->
                appContext.assets.open("$ASSET_SHADERS_ROOT/$relPath").use { it.readBytes() }
            }
            val directories = ShaderDirectories(
                renderer = renderer,
                bundled = packaged,
                cacheDirectory = File(appContext.cacheDir, "cinema-shaders"),
                customDirectory = File(appContext.filesDir, "cinema-custom-shaders"),
            )
            return ShaderPresetManager(directories, log)
        }
    }
}
