// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.shorts.ShortItem
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 3-slot Media3 ExoPlayer pool (`prev`, `current`, `next`) enabling zero-latency
 * vertical swiping with per-provider HTTP headers, 2x hold speed, and loop control.
 */
@OptIn(UnstableApi::class)
class ShortsPlayerPool(context: Context) {
    private val appContext = context.applicationContext
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val slots = Array(3) {
        ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(appContext))
            .build()
            .apply {
                playWhenReady = false
                repeatMode = Player.REPEAT_MODE_ONE
            }
    }
    private val boundUrls = arrayOf("", "", "")
    private var activeSlot = 0
    private var activeIndex = -1

    fun playerForPage(pageIndex: Int): ExoPlayer? =
        if (pageIndex == activeIndex) slots[activeSlot] else null

    fun prepareWindow(
        items: List<ShortItem>,
        currentIndex: Int,
        autoLoop: Boolean,
        playCurrent: Boolean,
        muted: Boolean,
        onRewatch: (ShortItem) -> Unit,
    ) {
        if (items.isEmpty() || currentIndex !in items.indices) return
        activeIndex = currentIndex
        val slotOrder = listOf(
            currentIndex to activeSlot,
            (currentIndex + 1) to ((activeSlot + 1) % 3),
            (currentIndex - 1) to ((activeSlot + 2) % 3),
        )
        for ((idx, slot) in slotOrder) {
            val player = slots[slot]
            val item = items.getOrNull(idx)
            val url = item?.hlsUrl?.ifBlank { item.streamUrl }.orEmpty()
            val isCurrent = idx == currentIndex
            if (item == null || !item.isPlayableNatively || url.isBlank()) {
                if (boundUrls[slot].isNotEmpty()) {
                    player.stop()
                    player.clearMediaItems()
                    boundUrls[slot] = ""
                }
                continue
            }
            if (boundUrls[slot] != url) {
                val dsFactory = OkHttpDataSource.Factory(httpClient).apply {
                    if (item.streamHeaders.isNotEmpty()) {
                        setDefaultRequestProperties(item.streamHeaders)
                    }
                }
                val source = DefaultMediaSourceFactory(dsFactory).createMediaSource(MediaItem.fromUri(url))
                player.setMediaSource(source)
                player.prepare()
                boundUrls[slot] = url
            }
            player.repeatMode = if (autoLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            player.volume = if (muted) 0f else 1f
            player.playWhenReady = isCurrent && playCurrent
            if (!isCurrent) player.pause()
        }
    }

    fun setPlaying(playing: Boolean) {
        slots[activeSlot].playWhenReady = playing
    }

    fun setSpeed(speed: Float) {
        slots[activeSlot].setPlaybackSpeed(speed.coerceIn(0.5f, 3.0f))
    }

    fun setMuted(muted: Boolean) {
        val v = if (muted) 0f else 1f
        slots.forEach { it.volume = v }
    }

    fun togglePlayPause(): Boolean {
        val p = slots[activeSlot]
        val next = !p.playWhenReady
        p.playWhenReady = next
        return next
    }

    fun currentPositionMs(): Long = slots[activeSlot].currentPosition.coerceAtLeast(0L)
    fun durationMs(): Long = slots[activeSlot].duration.coerceAtLeast(0L)
    fun seekTo(positionMs: Long) {
        slots[activeSlot].seekTo(positionMs.coerceAtLeast(0L))
    }

    fun pauseAll() {
        slots.forEach { it.playWhenReady = false }
    }

    fun release() {
        slots.forEach { it.release() }
    }
}
