package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView

internal data class TvDreamViews(
    val root: FrameLayout,
    val bgImageA: ImageView,
    val bgImageB: ImageView,
    val vignetteView: View,
    val powerSaveView: View,
    val contentColumn: LinearLayout,
    val weatherSection: LinearLayout,
    val weatherMainTv: TextView,
    val weatherLocTv: TextView,
    val weatherSubTv: TextView,
    val hourlyRow: LinearLayout,
    val warningTv: TextView,
    val commuteTv: TextView,
    val mediaCard: LinearLayout,
    val mediaBodyTv: TextView,
    val clockTv: TextView,
    val secTv: TextView,
    val dateTv: TextView,
    val insightsRow: LinearLayout,
    val kpiStripRow: LinearLayout,
    val wallpaperCreditTv: TextView,
)

internal fun Context.dreamDp(v: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

internal fun Context.dreamRoundedBg(fillColor: Int, radiusDp: Int, strokeWidthDp: Float = 0f, strokeColor: Int = Color.TRANSPARENT): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dreamDp(radiusDp).toFloat()
        setColor(fillColor)
        if (strokeWidthDp > 0f) setStroke((strokeWidthDp * resources.displayMetrics.density).toInt(), strokeColor)
    }

internal fun parseDreamColorSafe(hex: String, fallback: Int = Color.parseColor("#38BDF8")): Int =
    try { Color.parseColor(hex) } catch (_: Exception) { fallback }

internal fun Context.buildTvDreamViews(settings: TvDreamSettings): TvDreamViews {
    val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#020617")) }
    val bgImageA = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        alpha = 1f
        setImageResource(R.drawable.dream_default_backdrop)
    }
    val bgImageB = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    root.addView(bgImageA, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    root.addView(bgImageB, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

    val dimAlpha = (settings.dimPercent.coerceIn(10, 85) / 100f)
    val vignetteView = View(this).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(((dimAlpha + 0.16f).coerceAtMost(0.85f) * 255).toInt(), 2, 6, 23),
                Color.argb(((dimAlpha * 0.40f).coerceAtMost(0.55f) * 255).toInt(), 2, 6, 23),
                Color.argb(((dimAlpha + 0.42f).coerceAtMost(0.93f) * 255).toInt(), 2, 6, 23),
            ),
        )
    }
    root.addView(vignetteView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

    val powerSaveView = View(this).apply { setBackgroundColor(Color.BLACK); alpha = 0f }
    root.addView(powerSaveView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

    val contentColumn = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dreamDp(48), dreamDp(36), dreamDp(48), dreamDp(36))
    }

    val topRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
    val weatherSection = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    val wHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val weatherMainTv = TextView(this).apply { textSize = 24f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE) }
    val weatherLocTv = TextView(this).apply { textSize = 12f; setTextColor(Color.parseColor("#94A3B8")) }
    wHead.addView(weatherMainTv); wHead.addView(weatherLocTv); weatherSection.addView(wHead)

    val weatherSubTv = TextView(this).apply { textSize = 12f; setTextColor(Color.parseColor("#CBD5E1")); setPadding(0, dreamDp(2), 0, dreamDp(6)) }
    val hourlyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dreamDp(6)); visibility = View.GONE }
    val warningTv = TextView(this).apply { textSize = 11f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#FBBF24")); visibility = View.GONE }
    val commuteTv = TextView(this).apply { textSize = 12f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#34D399")); setPadding(0, dreamDp(2), 0, 0); visibility = View.GONE }
    weatherSection.addView(weatherSubTv); weatherSection.addView(hourlyRow); weatherSection.addView(warningTv); weatherSection.addView(commuteTv)
    topRow.addView(weatherSection, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

    val mediaCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = dreamRoundedBg(Color.argb(145, 11, 17, 32), 14, 1.2f, Color.argb(120, 56, 189, 248))
        setPadding(dreamDp(14), dreamDp(10), dreamDp(14), dreamDp(10))
        visibility = View.GONE
    }
    mediaCard.addView(TextView(this).apply { text = "NOW PLAYING"; textSize = 10f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#38BDF8")) })
    val mediaBodyTv = TextView(this).apply { textSize = 13f; setTextColor(Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    mediaCard.addView(mediaBodyTv)
    topRow.addView(mediaCard, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

    contentColumn.addView(topRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    contentColumn.addView(Space(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

    val clockRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
    val clockTv = TextView(this).apply { textSize = 64f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-light", Typeface.NORMAL) }
    val secTv = TextView(this).apply { textSize = 22f; setTextColor(Color.parseColor("#94A3B8")); setPadding(dreamDp(4), 0, 0, dreamDp(10)); visibility = View.GONE }
    val wallpaperCreditTv = TextView(this).apply {
        textSize = 10f; setTextColor(Color.argb(170, 203, 213, 225)); maxLines = 1
        ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.END; setPadding(dreamDp(16), 0, 0, dreamDp(12)); visibility = View.GONE
    }
    clockRow.addView(clockTv); clockRow.addView(secTv); clockRow.addView(Space(this), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)); clockRow.addView(wallpaperCreditTv)
    contentColumn.addView(clockRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    val dateTv = TextView(this).apply { textSize = 16f; setTextColor(Color.parseColor("#E2E8F0")); setPadding(0, 0, 0, dreamDp(10)) }
    val insightsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dreamDp(10)); visibility = View.GONE }
    val kpiStripRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
    contentColumn.addView(dateTv)
    contentColumn.addView(Space(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
    contentColumn.addView(insightsRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    contentColumn.addView(kpiStripRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    root.addView(contentColumn, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

    return TvDreamViews(root, bgImageA, bgImageB, vignetteView, powerSaveView, contentColumn, weatherSection, weatherMainTv, weatherLocTv, weatherSubTv, hourlyRow, warningTv, commuteTv, mediaCard, mediaBodyTv, clockTv, secTv, dateTv, insightsRow, kpiStripRow, wallpaperCreditTv)
}

internal fun Context.renderDreamInsights(insightsRow: LinearLayout, list: List<TvDreamInsightCard>, deckIdx: Int) {
    insightsRow.removeAllViews()
    if (list.isEmpty()) { insightsRow.visibility = View.GONE; return }
    insightsRow.visibility = View.VISIBLE
    val left = deckIdx % list.size
    val indices = if (list.size > 1) listOf(left, (left + 1) % list.size) else listOf(left)
    indices.forEachIndexed { pos, idx ->
        val card = list[idx]
        val accent = parseDreamColorSafe(card.accentHex)
        val border = Color.argb(140, Color.red(accent), Color.green(accent), Color.blue(accent))
        val cv = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = dreamRoundedBg(Color.argb(138, 11, 17, 32), 18, 1.3f, border)
            setPadding(dreamDp(18), dreamDp(14), dreamDp(18), dreamDp(14))
        }
        cv.addView(TextView(this).apply { text = "${card.icon}  ${card.category}"; textSize = 10f; typeface = Typeface.MONOSPACE; setTypeface(typeface, Typeface.BOLD); setTextColor(accent) })
        cv.addView(TextView(this).apply { text = card.title; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dreamDp(6), 0, dreamDp(4)) })
        cv.addView(TextView(this).apply { text = card.subtitle; textSize = 12f; setTextColor(Color.parseColor("#CBD5E1")); maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        insightsRow.addView(cv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (pos == 0 && indices.size > 1) marginEnd = dreamDp(16) })
    }
}

internal fun Context.renderDreamKpis(kpiStripRow: LinearLayout, kpis: List<String>, kpiPage: Int) {
    kpiStripRow.removeAllViews()
    if (kpis.isEmpty()) { kpiStripRow.visibility = View.GONE; return }
    kpiStripRow.visibility = View.VISIBLE
    val pages = kpis.chunked(5)
    pages[kpiPage % pages.size].forEach { item ->
        val tv = TextView(this).apply {
            text = item; textSize = 11f; setTextColor(Color.parseColor("#E2E8F0")); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            background = dreamRoundedBg(Color.argb(108, 11, 17, 32), 10, 1f, Color.argb(24, 255, 255, 255))
            setPadding(dreamDp(11), dreamDp(5), dreamDp(11), dreamDp(5))
        }
        kpiStripRow.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(8) })
    }
}
