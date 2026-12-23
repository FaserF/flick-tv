package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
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

/**
 * Subtle bottom-center frosted glass Now-Playing + synced lyric + progress bar overlay
 * for [HermesTvDreamService], driven by [de.faserf.common.NowPlayingDreamBus].
 */
internal class DreamNowPlayingBar(context: Context) {
    private val ctx = context
    private val artIv: ImageView
    private val titleTv: TextView
    private val artistTv: TextView
    private val lyricTv: TextView
    private val progressTrack: FrameLayout
    private val progressFill: View

    var lastArtworkUrl: String = ""
        private set

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.dreamRoundedBg(
            fillColor = Color.argb(182, 11, 17, 32),
            radiusDp = 18,
            strokeWidthDp = 1.0f,
            strokeColor = Color.argb(72, 255, 255, 255),
        )
        setPadding(context.dreamDp(16), context.dreamDp(10), context.dreamDp(16), context.dreamDp(10))
        visibility = View.GONE
        elevation = context.dreamDp(6).toFloat()
    }

    init {
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        artIv = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = context.dreamRoundedBg(Color.argb(140, 30, 41, 59), 10)
            clipToOutline = true
            visibility = View.GONE
        }
        topRow.addView(
            artIv,
            LinearLayout.LayoutParams(context.dreamDp(42), context.dreamDp(42)).apply {
                marginEnd = context.dreamDp(12)
            },
        )

        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val metaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleTv = TextView(context).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        artistTv = TextView(context).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        metaRow.addView(titleTv)
        metaRow.addView(artistTv)
        lyricTv = TextView(context).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#7DD3FC"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        textCol.addView(metaRow)
        textCol.addView(lyricTv)
        topRow.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        view.addView(topRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        progressTrack = FrameLayout(context).apply {
            background = context.dreamRoundedBg(Color.argb(64, 255, 255, 255), 99)
            visibility = View.GONE
        }
        progressFill = View(context).apply {
            background = context.dreamRoundedBg(Color.parseColor("#38BDF8"), 99)
        }
        progressTrack.addView(progressFill, FrameLayout.LayoutParams(0, MATCH_PARENT))
        view.addView(
            progressTrack,
            LinearLayout.LayoutParams(MATCH_PARENT, context.dreamDp(3)).apply {
                topMargin = context.dreamDp(8)
            },
        )
    }

    fun layoutParams(): FrameLayout.LayoutParams = FrameLayout.LayoutParams(
        ctx.dreamDp(520),
        WRAP_CONTENT,
        Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
    ).apply { bottomMargin = ctx.dreamDp(20) }

    fun bind(snapshot: DreamNowPlayingSnapshot?, enabled: Boolean): String? {
        if (!enabled || snapshot == null || !snapshot.isPlaying || snapshot.title.isBlank()) {
            view.visibility = View.GONE
            return null
        }
        view.visibility = View.VISIBLE
        titleTv.text = snapshot.title
        artistTv.text = if (snapshot.artist.isNotBlank()) "  •  ${snapshot.artist}" else ""
        if (snapshot.lyricLine.isNotBlank()) {
            lyricTv.text = snapshot.lyricLine
            lyricTv.visibility = View.VISIBLE
        } else {
            lyricTv.visibility = View.GONE
        }
        if (snapshot.durationMs > 0L) {
            progressTrack.visibility = View.VISIBLE
            val fraction = (snapshot.positionMs.toFloat() / snapshot.durationMs.toFloat()).coerceIn(0f, 1f)
            progressTrack.post {
                val w = (progressTrack.width * fraction).toInt().coerceAtLeast(if (fraction > 0f) 2 else 0)
                val lp = progressFill.layoutParams
                if (lp.width != w) {
                    lp.width = w
                    progressFill.layoutParams = lp
                }
            }
        } else {
            progressTrack.visibility = View.GONE
        }
        val url = snapshot.artworkUrl.trim()
        if (url.isBlank()) {
            lastArtworkUrl = ""
            artIv.setImageDrawable(null)
            artIv.visibility = View.GONE
            return null
        }
        return if (url != lastArtworkUrl) {
            lastArtworkUrl = url
            url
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
}
