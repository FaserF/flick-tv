package de.faserf.cinema.engine

import de.faserf.cinema.engine.mpv.EngineLog
import de.faserf.cinema.engine.mpv.PlayerEngine
import de.faserf.cinema.engine.mpv.ShaderFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Manages the blurred, dimmed ambient glow shader drawn into letterbox/pillarbox bars.
 * Invoke from the main thread.
 */
class AmbientLightingController(
    private val engine: PlayerEngine,
    private val shaderFiles: ShaderFiles,
    private val persist: (Boolean) -> Unit,
    private val scope: CoroutineScope,
    private val log: EngineLog = EngineLog(),
) {
    var saved: Boolean = false
    var enabled: Boolean = false
        private set

    private var restoreArmed = true
    private var beforePictureInPicture = false
    private var job: Job? = null

    fun toggle(): Boolean {
        set(!enabled)
        persist(enabled)
        return enabled
    }

    fun onFirstFrame(): Boolean {
        if (!restoreArmed) return false
        restoreArmed = false
        if (!saved || enabled) return false
        set(true)
        return true
    }

    fun suspend() = set(false)

    fun offForShader() {
        if (!enabled) return
        set(false)
        persist(false)
    }

    fun enterPictureInPicture() {
        beforePictureInPicture = enabled
        set(false)
    }

    fun exitPictureInPicture(): Boolean {
        if (!beforePictureInPicture) return false
        beforePictureInPicture = false
        set(true)
        return true
    }

    private fun set(on: Boolean) {
        if (on == enabled) return
        enabled = on
        job?.cancel()
        if (!on) {
            engine.setAmbientLighting(null)
            return
        }
        job = scope.launch {
            val shaderPath = try {
                shaderFiles.ambientLighting()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.e(TAG, "Failed to write ambient lighting shader", e)
                enabled = false
                return@launch
            }
            engine.setAmbientLighting(shaderPath)
        }
    }

    private companion object {
        const val TAG = "AmbientLighting"
    }
}
