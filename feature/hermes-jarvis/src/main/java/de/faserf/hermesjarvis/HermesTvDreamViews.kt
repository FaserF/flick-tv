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

private val GLASS_FILL = Color.argb(158, 15, 23, 42) // rgba(15, 23, 42, 0.62)
private val GLASS_BORDER = Color.argb(31, 255, 255, 255) // white/12%
private val WARNING_FILL = Color.argb(122, 120, 53, 15)
private val WARNING_BORDER = Color.argb(148, 245, 158, 11) // #F59E0B
private val AMBER_DOT_COLOR = Color.parseColor("#F59E0B")

internal data class TvDreamViews(
    val root: FrameLayout,
    val bgImageA: ImageView,
    val bgImageB: ImageView,
    val vignetteView: View,
    val powerSaveView: View,
    val contentColumn: LinearLayout,
    val clockTv: TextView,
    val secTv: TextView,
    val dateTv: TextView,
    val scenarioBadgeTv: TextView,
    val haOfflinePill: LinearLayout,
    val weatherCard: LinearLayout,
    val weatherMainTv: TextView,
    val weatherLocTv: TextView,
    val weatherSubTv: TextView,
    val hourlyRow: LinearLayout,
    val warningCard: LinearLayout,
    val warningTv: TextView,
    val commuteCard: LinearLayout,
    val commuteTv: TextView,
    val energyCard: LinearLayout,
    val energyTv: TextView,
    val mediaCard: LinearLayout,
    val mediaBodyTv: TextView,
    val chipGridRow: LinearLayout,
    val insightsRow: LinearLayout,
    val kpiStripRow: LinearLayout,
    val wallpaperCreditTv: TextView,
)

internal fun Context.dreamDp(v: Int): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

internal fun Context.dreamRoundedBg(
    fillColor: Int,
    radiusDp: Int,
    strokeWidthDp: Float = 0f,
    strokeColor: Int = Color.TRANSPARENT,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = dreamDp(radiusDp).toFloat()
    setColor(fillColor)
    if (strokeWidthDp > 0f) {
        setStroke((strokeWidthDp * resources.displayMetrics.density).toInt().coerceAtLeast(1), strokeColor)
    }
}

internal fun parseDreamColorSafe(hex: String, fallback: Int = Color.parseColor("#38BDF8")): Int =
    try { Color.parseColor(hex) } catch (_: Exception) { fallback }

private fun Context.buildGlassCard(label: String, labelColor: Int, isWarning: Boolean = false): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = dreamRoundedBg(
            fillColor = if (isWarning) WARNING_FILL else GLASS_FILL,
            radiusDp = 12,
            strokeWidthDp = 1f,
            strokeColor = if (isWarning) WARNING_BORDER else GLASS_BORDER,
        )
        setPadding(dreamDp(14), dreamDp(10), dreamDp(14), dreamDp(10))
        addView(
            TextView(this@buildGlassCard).apply {
                text = label
                textSize = 9.5f
                typeface = Typeface.MONOSPACE
                setTypeface(typeface, Typeface.BOLD)
                letterSpacing = 0.08f
                setTextColor(labelColor)
                setPadding(0, 0, 0, dreamDp(3))
            },
        )
    }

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

    // Gradient scrim matching smarthome-launcher-ambient-card: #020617 35% -> 78%
    val dimDelta = ((settings.dimPercent.coerceIn(10, 85) - 35) / 100f) * 0.45f
    val topAlpha = ((0.35f + dimDelta).coerceIn(0.20f, 0.72f) * 255).toInt()
    val midAlpha = ((0.54f + dimDelta).coerceIn(0.32f, 0.82f) * 255).toInt()
    val botAlpha = ((0.78f + dimDelta).coerceIn(0.62f, 0.94f) * 255).toInt()
    val vignetteView = View(this).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(topAlpha, 2, 6, 23),
                Color.argb(midAlpha, 2, 6, 23),
                Color.argb(botAlpha, 2, 6, 23),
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

    // Top row: Left = Clock + localized Date; Right = Scenario badge + conditional HA Offline Pill
    val topRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
    }
    val clockCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val clockRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
    }
    val clockTv = TextView(this).apply {
        textSize = 68f
        setTextColor(Color.WHITE)
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        includeFontPadding = false
    }
    val secTv = TextView(this).apply {
        textSize = 22f
        setTextColor(Color.parseColor("#94A3B8"))
        setPadding(dreamDp(4), 0, 0, dreamDp(8))
        visibility = View.GONE
    }
    clockRow.addView(clockTv)
    clockRow.addView(secTv)
    val dateTv = TextView(this).apply {
        textSize = 15.5f
        setTextColor(Color.parseColor("#E2E8F0"))
        setPadding(dreamDp(2), dreamDp(4), 0, 0)
    }
    clockCol.addView(clockRow)
    clockCol.addView(dateTv)
    topRow.addView(clockCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

    val rightTopCol = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }
    val haOfflinePill = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = dreamRoundedBg(GLASS_FILL, 99, 1f, GLASS_BORDER)
        setPadding(dreamDp(11), dreamDp(6), dreamDp(12), dreamDp(6))
        visibility = View.GONE
        addView(
            View(this@buildTvDreamViews).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(AMBER_DOT_COLOR)
                }
            },
            LinearLayout.LayoutParams(dreamDp(7), dreamDp(7)).apply { marginEnd = dreamDp(7) },
        )
        addView(
            TextView(this@buildTvDreamViews).apply {
                text = "HA offline · Fallback aktiv"
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#E2E8F0"))
                maxLines = 1
            },
        )
    }
    val scenarioBadgeTv = TextView(this).apply {
        text = "AUTO"
        textSize = 10f
        typeface = Typeface.MONOSPACE
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.09f
        setTextColor(Color.parseColor("#CBD5E1"))
        background = dreamRoundedBg(GLASS_FILL, 99, 1f, GLASS_BORDER)
        setPadding(dreamDp(12), dreamDp(6), dreamDp(12), dreamDp(6))
    }
    rightTopCol.addView(haOfflinePill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(8) })
    rightTopCol.addView(scenarioBadgeTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    topRow.addView(rightTopCol, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    contentColumn.addView(topRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    contentColumn.addView(Space(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

    val wallpaperCreditTv = TextView(this).apply {
        textSize = 10f
        setTextColor(Color.argb(175, 203, 213, 225))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.END
        setPadding(0, 0, 0, dreamDp(8))
        visibility = View.GONE
    }
    contentColumn.addView(wallpaperCreditTv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    // Bottom chip grid: Weather+Rain, Warning, Commute/S6, Energy, Now Playing
    val chipGridRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        setPadding(0, 0, 0, dreamDp(10))
    }

    val weatherCard = buildGlassCard("WEATHER", Color.parseColor("#38BDF8")).apply { visibility = View.GONE }
    val wHead = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val weatherMainTv = TextView(this).apply { textSize = 18f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE) }
    val weatherLocTv = TextView(this).apply { textSize = 11f; setTextColor(Color.parseColor("#94A3B8")); maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    wHead.addView(weatherMainTv); wHead.addView(weatherLocTv)
    val weatherSubTv = TextView(this).apply { textSize = 11f; setTextColor(Color.parseColor("#CBD5E1")); maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dreamDp(2), 0, dreamDp(4)) }
    val hourlyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
    weatherCard.addView(wHead); weatherCard.addView(weatherSubTv); weatherCard.addView(hourlyRow)

    val warningCard = buildGlassCard("WARNING", AMBER_DOT_COLOR, isWarning = true).apply { visibility = View.GONE }
    val warningTv = TextView(this).apply { textSize = 11.5f; setTypeface(null, Typeface.BOLD); setTextColor(Color.parseColor("#FDE68A")); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    warningCard.addView(warningTv)

    val commuteCard = buildGlassCard("COMMUTE / S6", Color.parseColor("#34D399")).apply { visibility = View.GONE }
    val commuteTv = TextView(this).apply { textSize = 12f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    commuteCard.addView(commuteTv)

    val energyCard = buildGlassCard("ENERGY", Color.parseColor("#FBBF24")).apply { visibility = View.GONE }
    val energyTv = TextView(this).apply { textSize = 12f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    energyCard.addView(energyTv)

    val mediaCard = buildGlassCard("NOW PLAYING", Color.parseColor("#38BDF8")).apply { visibility = View.GONE }
    val mediaBodyTv = TextView(this).apply { textSize = 12f; setTextColor(Color.WHITE); maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    mediaCard.addView(mediaBodyTv)

    fun addChip(view: View, weight: Float, marginEndDp: Int = 10) {
        chipGridRow.addView(
            view,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, weight).apply {
                if (marginEndDp > 0) marginEnd = dreamDp(marginEndDp)
            },
        )
    }
    addChip(weatherCard, 1.35f)
    addChip(warningCard, 1.1f)
    addChip(commuteCard, 1.0f)
    addChip(energyCard, 0.95f)
    addChip(mediaCard, 1.1f, marginEndDp = 0)
    contentColumn.addView(chipGridRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    val insightsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, dreamDp(10))
        visibility = View.GONE
    }
    val kpiStripRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        visibility = View.GONE
    }
    contentColumn.addView(insightsRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    contentColumn.addView(kpiStripRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    root.addView(contentColumn, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

    return TvDreamViews(
        root, bgImageA, bgImageB, vignetteView, powerSaveView, contentColumn,
        clockTv, secTv, dateTv, scenarioBadgeTv, haOfflinePill,
        weatherCard, weatherMainTv, weatherLocTv, weatherSubTv, hourlyRow,
        warningCard, warningTv, commuteCard, commuteTv, energyCard, energyTv,
        mediaCard, mediaBodyTv, chipGridRow, insightsRow, kpiStripRow, wallpaperCreditTv,
    )
}

internal fun extractDreamEnergySummary(intelligence: TvDreamIntelligence): String {
    val keywords = listOf("solar", "pv", "energy", "strom", "watt", "kw", "kwh", "akku", "battery")
    val kpiMatch = intelligence.kpis.firstOrNull { item ->
        val lower = item.lowercase()
        keywords.any { lower.contains(it) }
    }
    if (!kpiMatch.isNullOrBlank()) return kpiMatch
    val insightMatch = intelligence.insights.firstOrNull { card ->
        val combined = "${card.category} ${card.title}".lowercase()
        keywords.any { combined.contains(it) }
    }
    return insightMatch?.title.orEmpty()
}

internal fun Context.renderDreamIntelligence(
    ui: TvDreamViews,
    settings: TvDreamSettings,
    intelligence: TvDreamIntelligence,
    vis: DreamLayerVisibility,
    deckIdx: Int,
    kpiPage: Int,
) {
    ui.weatherCard.visibility = if (settings.showWeather && intelligence.weatherFormatted.isNotBlank()) View.VISIBLE else View.GONE
    ui.weatherMainTv.text = intelligence.weatherFormatted
    ui.weatherLocTv.text = if (intelligence.location.isNotBlank()) "  •  ${intelligence.location}" else ""
    ui.weatherSubTv.text = if (vis.showAmbientExtras) intelligence.weatherSubtitle else ""
    ui.weatherSubTv.visibility = if (vis.showAmbientExtras && intelligence.weatherSubtitle.isNotBlank()) View.VISIBLE else View.GONE
    ui.hourlyRow.removeAllViews()
    if (vis.showHourlyForecast) {
        intelligence.hourlyForecast.take(4).forEach { slot ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = dreamRoundedBg(Color.argb(102, 30, 41, 59), 8)
                setPadding(dreamDp(7), dreamDp(3), dreamDp(7), dreamDp(3))
            }
            chip.addView(TextView(this).apply { text = "${slot.time} ${slot.icon} "; textSize = 10f; setTextColor(Color.parseColor("#CBD5E1")) })
            chip.addView(TextView(this).apply { text = slot.temp; textSize = 10f; setTypeface(null, Typeface.BOLD); setTextColor(Color.WHITE) })
            ui.hourlyRow.addView(chip, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(6) })
        }
    }
    ui.hourlyRow.visibility = if (vis.showHourlyForecast && ui.hourlyRow.childCount > 0) View.VISIBLE else View.GONE
    ui.warningTv.text = intelligence.warning
    ui.warningCard.visibility = if (vis.showAmbientExtras && intelligence.warning.isNotBlank()) View.VISIBLE else View.GONE
    ui.commuteTv.text = intelligence.commuteStatus
    ui.commuteCard.visibility = if (vis.showAmbientExtras && intelligence.commuteStatus.isNotBlank()) View.VISIBLE else View.GONE
    val energy = extractDreamEnergySummary(intelligence)
    ui.energyTv.text = energy
    ui.energyCard.visibility = if (vis.showAmbientExtras && energy.isNotBlank()) View.VISIBLE else View.GONE
    ui.mediaCard.visibility = if (vis.showAmbientExtras && settings.showMedia && intelligence.mediaPlaying.isNotEmpty()) View.VISIBLE else View.GONE
    ui.mediaBodyTv.text = intelligence.mediaPlaying.firstOrNull().orEmpty()
    val anyChipVisible = ui.weatherCard.visibility == View.VISIBLE || ui.warningCard.visibility == View.VISIBLE ||
        ui.commuteCard.visibility == View.VISIBLE || ui.energyCard.visibility == View.VISIBLE || ui.mediaCard.visibility == View.VISIBLE
    ui.chipGridRow.visibility = if (anyChipVisible) View.VISIBLE else View.GONE
    if (vis.showAmbientExtras) {
        renderDreamInsights(ui.insightsRow, intelligence.insights, deckIdx)
        renderDreamKpis(ui.kpiStripRow, intelligence.kpis, kpiPage)
    } else {
        ui.insightsRow.visibility = View.GONE
        ui.kpiStripRow.visibility = View.GONE
        ui.wallpaperCreditTv.visibility = View.GONE
    }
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
        val cv = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = dreamRoundedBg(GLASS_FILL, 12, 1f, GLASS_BORDER)
            setPadding(dreamDp(14), dreamDp(11), dreamDp(14), dreamDp(11))
        }
        cv.addView(TextView(this).apply {
            text = "${card.icon}  ${card.category}"
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(accent)
        })
        cv.addView(TextView(this).apply {
            text = card.title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dreamDp(4), 0, dreamDp(2))
        })
        cv.addView(TextView(this).apply {
            text = card.subtitle
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        insightsRow.addView(
            cv,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (pos == 0 && indices.size > 1) marginEnd = dreamDp(10)
            },
        )
    }
}

internal fun Context.renderDreamKpis(kpiStripRow: LinearLayout, kpis: List<String>, kpiPage: Int) {
    kpiStripRow.removeAllViews()
    if (kpis.isEmpty()) { kpiStripRow.visibility = View.GONE; return }
    kpiStripRow.visibility = View.VISIBLE
    val pages = kpis.chunked(5)
    pages[kpiPage % pages.size].forEach { item ->
        val tv = TextView(this).apply {
            text = item
            textSize = 11f
            setTextColor(Color.parseColor("#E2E8F0"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = dreamRoundedBg(GLASS_FILL, 12, 1f, GLASS_BORDER)
            setPadding(dreamDp(12), dreamDp(6), dreamDp(12), dreamDp(6))
        }
        kpiStripRow.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(8) })
    }
}
