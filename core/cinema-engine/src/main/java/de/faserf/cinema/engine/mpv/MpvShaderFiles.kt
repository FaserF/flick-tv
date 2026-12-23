package de.faserf.cinema.engine.mpv

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** Resolves bundled and user-imported GLSL shader paths on disk for mpv. */
interface ShaderFiles {
    val renderer: ShaderRenderer
    suspend fun paths(files: List<ShaderFile>): List<String>
    suspend fun import(source: String): String
    suspend fun delete(fileName: String)
    suspend fun ambientLighting(): String
}

/** Disk-backed [ShaderFiles] implementation using standard `java.io.File` atomic writes. */
class ShaderDirectories(
    override val renderer: ShaderRenderer,
    private val bundled: BundledShaders,
    private val cacheDirectory: File,
    private val customDirectory: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ShaderFiles {
    private val copying = Mutex()
    private val verified = mutableMapOf<String, File>()

    override suspend fun paths(files: List<ShaderFile>): List<String> = withContext(io) {
        files.map { file ->
            val resolved = when (file) {
                is ShaderFile.Bundled -> resolveBundled(file.path)
                is ShaderFile.Custom -> resolveCustom(file.fileName)
            }
            require(resolved.isFile) { "No shader file at ${resolved.absolutePath}" }
            resolved.absolutePath
        }
    }

    override suspend fun import(source: String): String = withContext(io) {
        customDirectory.mkdirs()
        val fileName = "${UUID.randomUUID()}.glsl"
        val target = resolveCustom(fileName)
        target.writeText(source, Charsets.UTF_8)
        fileName
    }

    override suspend fun delete(fileName: String): Unit = withContext(io) {
        val target = resolveCustom(fileName)
        if (target.exists()) target.delete()
    }

    override suspend fun ambientLighting(): String = withContext(io) {
        cached(AMBIENT_LIGHTING_FILE) { AmbientLightingShader.source.toByteArray(Charsets.UTF_8) }.absolutePath
    }

    private suspend fun resolveBundled(path: String): File {
        require(!path.contains("..") && !path.startsWith("/")) { "Invalid bundled shader path: $path" }
        return when (bundled) {
            is BundledShaders.Directory -> File(bundled.path, path)
            is BundledShaders.Packaged -> cached(path) { bundled.read(path) }
        }
    }

    private suspend fun cached(path: String, bytes: () -> ByteArray): File = copying.withLock {
        verified[path]?.takeIf(File::isFile)?.let { return@withLock it }
        val target = File(cacheDirectory, path)
        val expected = bytes()
        if (!holds(target, expected)) replace(target, expected)
        check(holds(target, expected)) { "Could not copy shader $path to ${target.absolutePath}" }
        verified[path] = target
        target
    }

    private fun replace(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val pending = File(target.parentFile, "${target.name}.pending.${UUID.randomUUID()}")
        try {
            pending.writeBytes(bytes)
            if (!pending.renameTo(target)) {
                if (holds(target, bytes)) return
                if (target.exists() && !target.delete()) {
                    throw IOException("Could not delete outdated shader ${target.absolutePath}")
                }
                if (!pending.renameTo(target)) {
                    pending.copyTo(target, overwrite = true)
                }
            }
        } finally {
            if (pending.exists()) pending.delete()
        }
    }

    private fun holds(file: File, expected: ByteArray): Boolean =
        file.isFile && file.length() == expected.size.toLong() && file.readBytes().contentEquals(expected)

    private fun resolveCustom(fileName: String): File {
        require(isCustomShaderFileName(fileName)) { "Not a valid custom shader file name: $fileName" }
        return File(customDirectory, fileName)
    }

    private companion object {
        const val AMBIENT_LIGHTING_FILE = "ambient_lighting.glsl"
    }
}

private val CUSTOM_SHADER_NAME = Regex("""[A-Za-z0-9-]+\.glsl""", RegexOption.IGNORE_CASE)

/** Validates that [fileName] is a flat `.glsl` identifier without path traversal segments. */
fun isCustomShaderFileName(fileName: String): Boolean = CUSTOM_SHADER_NAME.matches(fileName)
