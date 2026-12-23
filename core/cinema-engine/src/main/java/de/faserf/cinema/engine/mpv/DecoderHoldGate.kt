package de.faserf.cinema.engine.mpv

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates holding a file's video decoder before opening until an HDMI display mode switch completes.
 * Thread-safe.
 */
internal class DecoderHoldGate {
    class Hold(val token: Long, private val onVideo: (VideoInfo?) -> Unit) {
        private val answered = AtomicBoolean(false)
        val released: CompletableDeferred<Unit> = CompletableDeferred()
        var loadId: Long? = null

        fun answer(video: VideoInfo?) {
            if (answered.compareAndSet(false, true)) onVideo(video)
        }
    }

    private val lock = Any()
    private var armed: Hold? = null
    private var active: Hold? = null
    private var closed = false

    fun arm(token: Long, onVideo: (VideoInfo?) -> Unit) {
        val hold = Hold(token, onVideo)
        val unanswered = synchronized(lock) { if (closed) hold else armed.also { armed = hold } }
        unanswered?.answer(null)
    }

    fun onLoad(id: Long) {
        val superseded = synchronized(lock) {
            val hold = armed ?: return
            when (hold.loadId) {
                null -> {
                    hold.loadId = id
                    null
                }
                id -> null
                else -> hold.also { armed = null }
            }
        }
        superseded?.answer(null)
    }

    fun onLoadRefused(id: Long) {
        val refused = synchronized(lock) { armed?.takeIf { it.loadId == id }?.also { armed = null } }
        refused?.answer(null)
    }

    fun onFileEnded(loadId: Long?, redirect: Boolean) {
        if (loadId == null || redirect) return
        val cancelled = synchronized(lock) { armed?.takeIf { it.loadId == loadId }?.also { armed = null } }
        cancelled?.answer(null)
    }

    fun take(loadId: Long?): Hold? = synchronized(lock) {
        if (loadId == null) return null
        armed?.takeIf { it.loadId == loadId }?.also {
            armed = null
            active = it
        }
    }

    fun finish(hold: Hold) {
        synchronized(lock) { if (active === hold) active = null }
    }

    fun release(token: Long) {
        val (cancelled, held) = synchronized(lock) {
            val c = armed?.takeIf { it.token == token }?.also { armed = null }
            c to active?.takeIf { it.token == token }
        }
        cancelled?.answer(null)
        held?.released?.complete(Unit)
    }

    fun close() {
        val (cancelled, held) = synchronized(lock) {
            closed = true
            (armed to active).also {
                armed = null
                active = null
            }
        }
        cancelled?.answer(null)
        held?.released?.complete(Unit)
    }
}
