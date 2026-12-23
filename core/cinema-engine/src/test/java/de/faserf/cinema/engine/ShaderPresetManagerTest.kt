package de.faserf.cinema.engine

import de.faserf.cinema.engine.mpv.Anime4kMode
import de.faserf.cinema.engine.mpv.Anime4kQuality
import de.faserf.cinema.engine.mpv.ArtCnnModel
import de.faserf.cinema.engine.mpv.ArtCnnVariant
import de.faserf.cinema.engine.mpv.BundledShaders
import de.faserf.cinema.engine.mpv.CustomShader
import de.faserf.cinema.engine.mpv.DynamicRange
import de.faserf.cinema.engine.mpv.EngineLog
import de.faserf.cinema.engine.mpv.ShaderDirectories
import de.faserf.cinema.engine.mpv.ShaderPreset
import de.faserf.cinema.engine.mpv.ShaderRenderer
import de.faserf.cinema.engine.mpv.isCustomShaderFileName
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ShaderPresetManagerTest {
    private val noopLog = EngineLog { _, _, _, _ -> }

    private fun tempManager(renderer: ShaderRenderer): Pair<File, ShaderPresetManager> {
        val root = Files.createTempDirectory("cinema-shader-test").toFile()
        val packaged = BundledShaders.Packaged { path -> "// shader: $path\n".toByteArray(Charsets.UTF_8) }
        val dirs = ShaderDirectories(
            renderer = renderer,
            bundled = packaged,
            cacheDirectory = File(root, "cache"),
            customDirectory = File(root, "custom"),
        )
        return root to ShaderPresetManager(dirs, noopLog)
    }

    @Test
    fun openglEsExcludesComputeShaders() {
        val (_, manager) = tempManager(ShaderRenderer.OPENGL_ES)
        val presets = manager.availablePresets()
        assertFalse(presets.contains(ShaderPreset.NvScaler))
        assertFalse(presets.any { it is ShaderPreset.ArtCnn })
        assertTrue(presets.any { it is ShaderPreset.Anime4k })
    }

    @Test
    fun libplaceboIncludesAllBuiltInShaders() {
        val (_, manager) = tempManager(ShaderRenderer.LIBPLACEBO)
        val presets = manager.availablePresets()
        assertTrue(presets.contains(ShaderPreset.NvScaler))
        assertTrue(presets.contains(ShaderPreset.ArtCnn(ArtCnnModel.C4F32, ArtCnnVariant.DENOISE_SHARPEN)))
        assertTrue(presets.contains(ShaderPreset.Anime4k(Anime4kQuality.HQ, Anime4kMode.CA)))
    }

    @Test
    fun nvScalerSkippedOnHdrVideo() = runTest {
        val (root, manager) = tempManager(ShaderRenderer.LIBPLACEBO)
        try {
            val sdrPaths = manager.resolveShaderChain(ShaderPreset.NvScaler, DynamicRange.SDR)
            assertEquals(1, sdrPaths.size)
            assertTrue(File(sdrPaths.single()).isFile)
            assertTrue(manager.resolveShaderChain(ShaderPreset.NvScaler, DynamicRange.HDR10).isEmpty())
            assertTrue(manager.resolveShaderChain(ShaderPreset.NvScaler, DynamicRange.DOLBY_VISION).isEmpty())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun anime4kChainOrderingMatchesMode() = runTest {
        val (root, manager) = tempManager(ShaderRenderer.OPENGL_ES)
        try {
            val paths = manager.resolveShaderChain(
                ShaderPreset.Anime4k(Anime4kQuality.FAST, Anime4kMode.B),
                DynamicRange.SDR,
            ).map { File(it).name }
            assertEquals(
                listOf(
                    "Anime4K_Clamp_Highlights.glsl",
                    "Anime4K_Restore_CNN_M.glsl",
                    "Anime4K_Upscale_CNN_x2_M.glsl",
                    "Anime4K_AutoDownscalePre_x2.glsl",
                ),
                paths,
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun validatesMpvConfigAndSkipsAppOwnedSettings() {
        val (_, manager) = tempManager(ShaderRenderer.OPENGL_ES)
        val config = manager.validateMpvConfig(
            """
            # user comment
            hdr-enabled=no
            hdr-tone-mapping=bt.2390
            scale=ewa_lanczos
            bad key!=1
            vd-lavc-o=threads=4,strict=unofficial
            """.trimIndent(),
        )
        assertEquals("ewa_lanczos", config["scale"])
        assertEquals(null, config["hdr-enabled"])
        assertEquals(null, config["hdr-tone-mapping"])
        assertEquals(3, config.skipped.size)
        val merged = config.decoderOptions(mapOf("dolby_vision" to "1", "threads" to "2"))
        assertEquals("dolby_vision=1,threads=4,strict=unofficial", merged)
    }

    @Test
    fun customShaderValidationBlocksTraversal() {
        assertTrue(isCustomShaderFileName("550e8400-e29b-41d4-a716-446655440000.glsl"))
        assertFalse(isCustomShaderFileName("../evil.glsl"))
        assertFalse(isCustomShaderFileName("sub/shader.glsl"))
        assertFalse(isCustomShaderFileName("shader.txt"))

        val custom = CustomShader(id = "c1", name = "Test", fileName = "custom-1.glsl")
        assertEquals(ShaderPreset.Custom(custom), ShaderPreset.of("c1", listOf(custom)))
    }
}
