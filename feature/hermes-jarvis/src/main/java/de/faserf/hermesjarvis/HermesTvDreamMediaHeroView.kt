// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperSource
import java.util.Locale

internal data class MediaHeroUiModel(
    val title: String,
    val subtitle: String,
    val sourceBadge: String,
    val statusLabel: String,
    val isPlaying: Boolean,
    val progressFraction: Float,
    val positionLabel: String,
    val durationLabel: String,
    val lyricLine: String,
    val artworkUrl: String,
)

internal fun formatMediaTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

internal fun resolveMediaSourceLabel(snapshot: DreamNowPlayingSnapshot): String {
    val pkg = snapshot.packageName.lowercase(Locale.US)
    return when {
        pkg.contains("jellyfin") -> "Jellyfin"
        pkg.contains("spotify") -> "Spotify"
        pkg.contains("youtube") -> "YouTube"
        pkg.contains("plex") -> "Plex"
        pkg.contains("netflix") -> "Netflix"
        snapshot.source == MediaWallpaperSource.HA_REMOTE_MEDIA -> "Home Assistant"
        snapshot.source == MediaWallpaperSource.INTEGRATED_CINEMA -> "Cinema"
        snapshot.source == MediaWallpaperSource.INTEGRATED_VIDEO -> "Video Hub"
        snapshot.source == MediaWallpaperSource.INTEGRATED_MUSIC -> "Music"
        pkg.isNotBlank() -> pkg.substringAfterLast('.').replaceFirstChar { it.titlecase(Locale.US) }
        else -> "Media"
    }
}

internal fun buildMediaHeroUiModel(
    snapshot: DreamNowPlayingSnapshot?,
    enabled: Boolean,
    showLyrics: Boolean,
): MediaHeroUiModel? {
    if (!enabled || snapshot == null || snapshot.title.isBlank()) return null
    val isPlaying = snapshot.isPlaying || snapshot.playbackStatus == MediaPlaybackStatus.PLAYING
    val isPaused = !isPlaying && snapshot.playbackStatus == MediaPlaybackStatus.PAUSED
    if (!isPlaying && !isPaused) return null

    val subtitleParts = listOf(snapshot.artist, snapshot.album)
        .map { it.trim() }
        .filter { it.isNotBlank() }
    val dur = snapshot.durationMs.coerceAtLeast(0L)
    val pos = snapshot.positionMs.coerceIn(0L, if (dur > 0L) dur else snapshot.positionMs.coerceAtLeast(0L))
    val fraction = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f

    return MediaHeroUiModel(
        title = snapshot.title.trim(),
        subtitle = subtitleParts.joinToString(" • "),
        sourceBadge = resolveMediaSourceLabel(snapshot),
        statusLabel = if (isPlaying) "PLAYING" else "PAUSED",
        isPlaying = isPlaying,
        progressFraction = fraction,
        positionLabel = if (dur > 0L) formatMediaTimeMs(pos) else "",
        durationLabel = if (dur > 0L) formatMediaTimeMs(dur) else "",
        lyricLine = if (showLyrics) snapshot.lyricLine.trim() else "",
        artworkUrl = snapshot.artworkUrl.trim(),
    )
}

/**
 * 1:1 native Cinematic Media-Hero matching `renderMediaHero` from `ambient-render.ts`
 * (cover poster left, source badge e.g. Jellyfin, playing/paused chip, title, subtitle,
 * progress bar + time labels, optional lyrics) for both PLAYING and PAUSED states.
 */
internal class HermesTvDreamMediaHeroView(context: Context) {
    private val ctx = context
    private val artIv: ImageView
    private val sourceBadgeTv: TextView
    private val statusChipTv: TextView
    private val statusDot: View
    private val titleTv: TextView
    private val subtitleTv: TextView
    private val progressWrap: FrameLayout
    private val progressFill: View
    private val timeRow: LinearLayout
    private val posTv: TextView
    private val durTv: TextView
    private val lyricTv: TextView

    var lastArtworkUrl: String = ""
        private set

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = context.dreamSpatialCardBg(
            fillColor = Color.argb(128, 11, 17, 32),
            radiusDp = 24,
            strokeWidthDp = 1.2f,
            strokeColor = Color.argb(115, 167, 139, 250),
        )
        setPadding(context.dreamDp(32), context.dreamDp(26), context.dreamDp(34), context.dreamDp(26))
        visibility = View.GONE
        elevation = context.dreamDp(14).toFloat()
    }

    init {
        artIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = context.dreamRoundedBg(Color.argb(140, 30, 41, 59), 16)
            clipToOutline = true
            elevation = context.dreamDp(10).toFloat()
            visibility = View.GONE
        }
        view.addView(
            artIv,
            LinearLayout.LayoutParams(context.dreamDp(196), context.dreamDp(196)).apply {
                marginEnd = context.dreamDp(32)
            },
        )

        val metaCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        val topMetaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sourceBadgeTv = TextView(context).apply {
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.09f
            setTextColor(Color.parseColor("#C4B5FD"))
        }
        val statusChip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = context.dreamRoundedBg(
                fillColor = Color.argb(120, 15, 23, 42),
                radiusDp = 99,
                strokeWidthDp = 1f,
                strokeColor = Color.argb(64, 255, 255, 255),
            )
            setPadding(context.dreamDp(10), context.dreamDp(3), context.dreamDp(10), context.dreamDp(3))
        }
        statusDot = View(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#34D399")) }
        }
        statusChipTv = TextView(context).apply {
            textSize = 10f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(Color.parseColor("#E2E8F0"))
        }
        statusChip.addView(
            statusDot,
            LinearLayout.LayoutParams(context.dreamDp(6), context.dreamDp(6)).apply {
                marginEnd = context.dreamDp(6)
            },
        )
        statusChip.addView(statusChipTv)
        topMetaRow.addView(sourceBadgeTv)
        topMetaRow.addView(
            statusChip,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = context.dreamDp(12) },
        )
        metaCol.addView(topMetaRow)

        titleTv = TextView(context).apply {
            textSize = 30f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(context.dreamDp(2).toFloat(), 1.0f)
            setPadding(0, context.dreamDp(8), 0, 0)
        }
        metaCol.addView(titleTv)

        subtitleTv = TextView(context).apply {
            textSize = 16.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, context.dreamDp(6), 0, 0)
            visibility = View.GONE
        }
        metaCol.addView(subtitleTv)

        lyricTv = TextView(context).apply {
            textSize = 13.5f
            setTextColor(Color.parseColor("#7DD3FC"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, context.dreamDp(10), 0, 0)
            visibility = View.GONE
        }
        metaCol.addView(lyricTv)

        progressWrap = FrameLayout(context).apply {
            background = context.dreamRoundedBg(Color.argb(46, 255, 255, 255), 99)
            visibility = View.GONE
        }
        progressFill = View(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#38BDF8"), Color.parseColor("#A78BFA")),
            ).apply { cornerRadius = context.dreamDp(99).toFloat() }
        }
        progressWrap.addView(progressFill, FrameLayout.LayoutParams(0, MATCH_PARENT))
        metaCol.addView(
            progressWrap,
            LinearLayout.LayoutParams(MATCH_PARENT, context.dreamDp(6)).apply {
                topMargin = context.dreamDp(16)
            },
        )

        timeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, context.dreamDp(6), 0, 0)
            visibility = View.GONE
        }
        posTv = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#CBD5E1"))
        }
        durTv = TextView(context).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.END
        }
        timeRow.addView(posTv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        timeRow.addView(durTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        metaCol.addView(timeRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        view.addView(metaCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    fun layoutParams(): FrameLayout.LayoutParams = FrameLayout.LayoutParams(
        ctx.dreamDp(740),
        WRAP_CONTENT,
        Gravity.START or Gravity.CENTER_VERTICAL,
    ).apply { marginStart = ctx.dreamDp(48) }

    fun bind(model: MediaHeroUiModel?): String? {
        if (model == null) {
            view.visibility = View.GONE
            return null
        }
        view.visibility = View.VISIBLE
        sourceBadgeTv.text = "🎬 ${model.sourceBadge.uppercase(Locale.US)}"
        statusChipTv.text = model.statusLabel
        (statusDot.background as? GradientDrawable)?.setColor(
            Color.parseColor(if (model.isPlaying) "#34D399" else "#FBBF24"),
        )
        titleTv.text = model.title
        subtitleTv.text = model.subtitle
        subtitleTv.visibility = if (model.subtitle.isNotBlank()) View.VISIBLE else View.GONE
        lyricTv.text = model.lyricLine
        lyricTv.visibility = if (model.lyricLine.isNotBlank()) View.VISIBLE else View.GONE

        if (model.durationLabel.isNotBlank()) {
            progressWrap.visibility = View.VISIBLE
            timeRow.visibility = View.VISIBLE
            posTv.text = model.positionLabel
            durTv.text = model.durationLabel
            progressWrap.post {
                val w = (progressWrap.width * model.progressFraction).toInt()
                    .coerceAtLeast(if (model.progressFraction > 0f) 4 else 0)
                val lp = progressFill.layoutParams
                if (lp.width != w) {
                    lp.width = w
                    progressFill.layoutParams = lp
                }
            }
        } else {
            progressWrap.visibility = View.GONE
            timeRow.visibility = View.GONE
        }

        if (model.artworkUrl.isBlank()) {
            lastArtworkUrl = ""
            artIv.setImageDrawable(null)
            artIv.visibility = View.GONE
            return null
        }
        return if (model.artworkUrl != lastArtworkUrl) {
            lastArtworkUrl = model.artworkUrl
            model.artworkUrl
        } else null
    }

    fun setArtworkBitmap(url: String, bitmap: Bitmap?) {
        if (url != lastArtworkUrl) return
        if (bitmap != null && !bitmap.isRecycled) {
            artIv.setImageBitmap(bitmap)
            artIv.visibility = View.VISIBLE
        } else {
            artIv.setImageDrawable(null)
            artIv.visibility = View.GONE
        }
    }

    fun applySpatialTilt(coverTiltDeg: Float) {
        val density = ctx.resources.displayMetrics.density
        // Android View.cameraDistance is in pixels (unlike Compose GraphicsLayerScope), so keep a neutral distance.
        artIv.cameraDistance = 8000f * density
        artIv.rotationX = 0f
        artIv.rotationY = 0f
        artIv.translationZ = if (coverTiltDeg > 0.05f) ctx.dreamDp(8).toFloat() else 0f
    }
}
