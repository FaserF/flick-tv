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
private val PINNED_KPI_FILL = Color.argb(184, 15, 23, 42)
private val PINNED_KPI_BORDER = Color.argb(66, 56, 189, 248)
private val DWD_WARNING_FILL = Color.argb(148, 127, 29, 29) // red-900/58%
private val DWD_WARNING_BORDER = Color.argb(166, 248, 113, 113) // red-400/65%
private val AMBER_DOT_COLOR = Color.parseColor("#F59E0B")
private val RED_DOT_COLOR = Color.parseColor("#F87171")

private const val KPI_PINNED_COUNT = 2
private const val KPI_MAX_VISIBLE = 5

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
    val weatherSection: LinearLayout,
    val weatherMainTv: TextView,
    val weatherCondTv: TextView,
    val weatherSubTv: TextView,
    val hourlyRow: LinearLayout,
    val warningChip: LinearLayout,
    val warningTv: TextView,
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

internal fun splitDreamWeatherMeta(subtitle: String, location: String): Pair<String, String> {
    val parts = subtitle.split("•").map { it.trim() }.filter { it.isNotEmpty() }
    val condition = parts.firstOrNull()?.takeIf { !it.startsWith("H:") && !it.startsWith("T:") && !it.contains("%") }.orEmpty()
    val detailParts = buildList {
        val rest = if (condition.isNotEmpty()) parts.drop(1) else parts
        addAll(rest)
        if (location.isNotBlank()) add(location.trim())
    }
    return condition to detailParts.joinToString(" • ")
}

internal fun dreamKpiPageCount(totalCount: Int): Int {
    if (totalCount <= KPI_MAX_VISIBLE) return 1
    val rotatingCount = (totalCount - KPI_PINNED_COUNT).coerceAtLeast(0)
    val rotatingSlots = (KPI_MAX_VISIBLE - KPI_PINNED_COUNT).coerceAtLeast(1)
    return ((rotatingCount + rotatingSlots - 1) / rotatingSlots).coerceAtLeast(1)
}

internal fun selectDreamKpiPills(kpis: List<String>, kpiPage: Int): List<Pair<String, Boolean>> {
    val cleaned = kpis.map { it.trim() }.filter { it.isNotEmpty() }
    if (cleaned.isEmpty()) return emptyList()
    if (cleaned.size <= KPI_MAX_VISIBLE) {
        return cleaned.mapIndexed { idx, label -> label to (idx < KPI_PINNED_COUNT) }
    }
    val pinned = cleaned.take(KPI_PINNED_COUNT).map { it to true }
    val rotatingSlots = (KPI_MAX_VISIBLE - KPI_PINNED_COUNT).coerceAtLeast(1)
    val pages = cleaned.drop(KPI_PINNED_COUNT).chunked(rotatingSlots)
    val rotating = pages[kpiPage.mod(pages.size)].map { it to false }
    return pinned + rotating
}

private fun Context.buildStatusDot(color: Int, sizeDp: Int, marginEndDp: Int): View =
    View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
        layoutParams = LinearLayout.LayoutParams(dreamDp(sizeDp), dreamDp(sizeDp)).apply {
            marginEnd = dreamDp(marginEndDp)
        }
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

    // Gradient scrim matching TV Ambient Card: #020617 35% -> 78%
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

    // Top row: Left = Clock + Date + Scenario badge + conditional HA Offline Pill; Right = Weather + Forecast + DWD Warning
    val topRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.TOP
    }

    val leftTopCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.START
    }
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

    val badgeRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dreamDp(10), 0, 0)
    }
    val scenarioBadgeTv = TextView(this).apply {
        text = "AUTO"
        textSize = 10f
        typeface = Typeface.MONOSPACE
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.09f
        setTextColor(Color.parseColor("#CBD5E1"))
        background = dreamRoundedBg(GLASS_FILL, 99, 1f, GLASS_BORDER)
        setPadding(dreamDp(12), dreamDp(5), dreamDp(12), dreamDp(5))
    }
    val haOfflinePill = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = dreamRoundedBg(GLASS_FILL, 99, 1f, GLASS_BORDER)
        setPadding(dreamDp(11), dreamDp(5), dreamDp(12), dreamDp(5))
        visibility = View.GONE
        addView(buildStatusDot(AMBER_DOT_COLOR, sizeDp = 7, marginEndDp = 7))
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
    badgeRow.addView(scenarioBadgeTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    badgeRow.addView(haOfflinePill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dreamDp(8) })
    leftTopCol.addView(clockRow)
    leftTopCol.addView(dateTv)
    leftTopCol.addView(badgeRow)
    topRow.addView(leftTopCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))

    val weatherSection = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.END
        visibility = View.GONE
    }
    val weatherHeadRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.BOTTOM
    }
    val weatherCondTv = TextView(this).apply {
        textSize = 14f
        setTextColor(Color.parseColor("#E2E8F0"))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = dreamDp(200)
        setPadding(0, 0, dreamDp(10), dreamDp(3))
        visibility = View.GONE
    }
    val weatherMainTv = TextView(this).apply {
        textSize = 32f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.WHITE)
        includeFontPadding = false
        maxLines = 1
    }
    weatherHeadRow.addView(weatherCondTv)
    weatherHeadRow.addView(weatherMainTv)
    val weatherSubTv = TextView(this).apply {
        textSize = 12f
        setTextColor(Color.parseColor("#CBD5E1"))
        gravity = Gravity.END
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dreamDp(3), 0, 0)
        visibility = View.GONE
    }
    val hourlyRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(0, dreamDp(8), 0, 0)
        visibility = View.GONE
    }
    val warningChip = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = dreamRoundedBg(DWD_WARNING_FILL, 99, 1f, DWD_WARNING_BORDER)
        setPadding(dreamDp(11), dreamDp(5), dreamDp(12), dreamDp(5))
        visibility = View.GONE
        addView(buildStatusDot(RED_DOT_COLOR, sizeDp = 7, marginEndDp = 7))
    }
    val warningTv = TextView(this).apply {
        textSize = 11.5f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#FEE2E2"))
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = dreamDp(460)
        setLineSpacing(dreamDp(2).toFloat(), 1.0f)
    }
    warningChip.addView(warningTv)
    weatherSection.addView(weatherHeadRow)
    weatherSection.addView(weatherSubTv)
    weatherSection.addView(hourlyRow)
    weatherSection.addView(
        warningChip,
        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = dreamDp(8)
            gravity = Gravity.END
        },
    )
    topRow.addView(
        weatherSection,
        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            marginStart = dreamDp(24)
        },
    )
    contentColumn.addView(topRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

    contentColumn.addView(Space(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

    // Bottom section: 2-column glass Insight Cards above pinned+rotating KPI pill bar & subtle wallpaper credit
    val insightsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, dreamDp(12))
        visibility = View.GONE
    }
    val bottomBarRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
    }
    val kpiStripRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
    }
    val wallpaperCreditTv = TextView(this).apply {
        textSize = 10f
        setTextColor(Color.argb(175, 203, 213, 225))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        maxWidth = dreamDp(220)
        gravity = Gravity.END
        setPadding(dreamDp(16), 0, 0, dreamDp(4))
        visibility = View.GONE
    }
    bottomBarRow.addView(kpiStripRow, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    bottomBarRow.addView(wallpaperCreditTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

    contentColumn.addView(insightsRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    contentColumn.addView(bottomBarRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    root.addView(contentColumn, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

    return TvDreamViews(
        root, bgImageA, bgImageB, vignetteView, powerSaveView, contentColumn,
        clockTv, secTv, dateTv, scenarioBadgeTv, haOfflinePill,
        weatherSection, weatherMainTv, weatherCondTv, weatherSubTv, hourlyRow,
        warningChip, warningTv, insightsRow, kpiStripRow, wallpaperCreditTv,
    )
}

internal fun Context.renderDreamIntelligence(
    ui: TvDreamViews,
    settings: TvDreamSettings,
    intelligence: TvDreamIntelligence,
    vis: DreamLayerVisibility,
    deckIdx: Int,
    kpiPage: Int,
) {
    val showWeather = settings.showWeather && intelligence.weatherFormatted.isNotBlank()
    ui.weatherSection.visibility = if (showWeather) View.VISIBLE else View.GONE
    ui.weatherMainTv.text = intelligence.weatherFormatted

    val (condLabel, subDetails) = splitDreamWeatherMeta(intelligence.weatherSubtitle, intelligence.location)
    ui.weatherCondTv.text = condLabel
    ui.weatherCondTv.visibility = if (condLabel.isNotBlank()) View.VISIBLE else View.GONE
    ui.weatherSubTv.text = if (vis.showAmbientExtras) subDetails else ""
    ui.weatherSubTv.visibility = if (vis.showAmbientExtras && subDetails.isNotBlank()) View.VISIBLE else View.GONE

    ui.hourlyRow.removeAllViews()
    if (vis.showHourlyForecast) {
        intelligence.hourlyForecast.take(4).forEachIndexed { idx, slot ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = dreamRoundedBg(GLASS_FILL, 8, 1f, GLASS_BORDER)
                setPadding(dreamDp(8), dreamDp(4), dreamDp(8), dreamDp(4))
            }
            chip.addView(TextView(this).apply {
                text = "${slot.time} ${slot.icon} "
                textSize = 10.5f
                setTextColor(Color.parseColor("#CBD5E1"))
            })
            chip.addView(TextView(this).apply {
                text = slot.temp
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
            })
            ui.hourlyRow.addView(
                chip,
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = dreamDp(6)
                },
            )
        }
    }
    ui.hourlyRow.visibility = if (vis.showHourlyForecast && ui.hourlyRow.childCount > 0) View.VISIBLE else View.GONE

    ui.warningTv.text = intelligence.warning.trim()
    ui.warningChip.visibility = if (vis.showAmbientExtras && intelligence.warning.isNotBlank()) View.VISIBLE else View.GONE

    if (vis.showAmbientExtras) {
        renderDreamInsights(ui.insightsRow, intelligence.insights, deckIdx)
        renderDreamKpis(ui.kpiStripRow, intelligence.kpis, kpiPage)
        ui.wallpaperCreditTv.visibility = if (ui.wallpaperCreditTv.text.isNotBlank()) View.VISIBLE else View.GONE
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
    val left = deckIdx.mod(list.size)
    val indices = if (list.size > 1) listOf(left, (left + 1) % list.size) else listOf(left)
    indices.forEachIndexed { pos, idx ->
        val card = list[idx]
        val accent = parseDreamColorSafe(card.accentHex)
        val cv = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = dreamRoundedBg(GLASS_FILL, 14, 1f, GLASS_BORDER)
            setPadding(dreamDp(16), dreamDp(12), dreamDp(16), dreamDp(12))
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
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dreamDp(5), 0, dreamDp(2))
        })
        val isRichDetailCard = card.category.contains("WARN", true) ||
            card.category.contains("TERMIN", true) ||
            card.category.contains("CALENDAR", true) ||
            card.category.contains("ALERT", true)
        cv.addView(TextView(this).apply {
            text = card.subtitle
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = if (isRichDetailCard) 4 else 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dreamDp(2).toFloat(), 1.0f)
        })
        insightsRow.addView(
            cv,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (pos == 0 && indices.size > 1) marginEnd = dreamDp(12)
            },
        )
    }
}

internal fun Context.renderDreamKpis(kpiStripRow: LinearLayout, kpis: List<String>, kpiPage: Int) {
    kpiStripRow.removeAllViews()
    val visiblePills = selectDreamKpiPills(kpis, kpiPage)
    if (visiblePills.isEmpty()) { kpiStripRow.visibility = View.GONE; return }
    kpiStripRow.visibility = View.VISIBLE
    visiblePills.forEach { (item, isPinned) ->
        val tv = TextView(this).apply {
            text = item
            textSize = 11f
            setTextColor(Color.parseColor(if (isPinned) "#F8FAFC" else "#E2E8F0"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dreamDp(220)
            background = dreamRoundedBg(
                fillColor = if (isPinned) PINNED_KPI_FILL else GLASS_FILL,
                radiusDp = 99,
                strokeWidthDp = 1f,
                strokeColor = if (isPinned) PINNED_KPI_BORDER else GLASS_BORDER,
            )
            setPadding(dreamDp(12), dreamDp(5), dreamDp(12), dreamDp(5))
        }
        kpiStripRow.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(8) })
    }
}
