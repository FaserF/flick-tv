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

private val GLASS_FILL = Color.argb(46, 15, 23, 42) // rgba(15, 23, 42, 0.18) matching HA airy glass
private val GLASS_BORDER = Color.argb(31, 255, 255, 255) // white/12%
private val PINNED_KPI_FILL = Color.argb(51, 11, 17, 32) // rgba(11, 17, 32, 0.20)
private val PINNED_KPI_BORDER = Color.argb(66, 56, 189, 248)
private val DWD_WARNING_FILL = Color.argb(194, 185, 28, 28) // rgba(185, 28, 28, 0.76)
private val DWD_WARNING_BORDER = Color.argb(199, 248, 113, 113) // rgba(248, 113, 113, 0.78)
private val OFFLINE_PILL_FILL = Color.argb(189, 15, 23, 42) // rgba(15, 23, 42, 0.74)
private val OFFLINE_PILL_BORDER = Color.argb(115, 251, 191, 36) // rgba(251, 191, 36, 0.45)
private val AMBER_DOT_COLOR = Color.parseColor("#FBBF24")
private val RED_DOT_COLOR = Color.parseColor("#F87171")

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

    // Gradient scrim matching HA ambient-styles.ts: 0.44 top -> 0.14 clear center -> 0.66 bottom
    val dimDelta = ((settings.dimPercent.coerceIn(10, 85) - 35) / 100f) * 0.45f
    val topAlpha = ((0.44f + dimDelta).coerceIn(0.24f, 0.74f) * 255).toInt()
    val midAlpha = ((0.14f + dimDelta * 0.5f).coerceIn(0.06f, 0.48f) * 255).toInt()
    val botAlpha = ((0.66f + dimDelta).coerceIn(0.50f, 0.90f) * 255).toInt()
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
        // Matches HA ambient-styles.ts padding: 2.6rem 3.4rem 1.8rem (~42dp top, 54dp horiz, 29dp bottom)
        setPadding(dreamDp(54), dreamDp(42), dreamDp(54), dreamDp(29))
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
        textSize = 72f
        setTextColor(Color.WHITE)
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = -0.04f
        fontFeatureSettings = "tnum"
        setShadowLayer(dreamDp(18).toFloat(), 0f, dreamDp(4).toFloat(), Color.argb(145, 0, 0, 0))
        includeFontPadding = false
    }
    val secTv = TextView(this).apply {
        textSize = 24f
        typeface = Typeface.SANS_SERIF
        setTextColor(Color.argb(217, 203, 213, 225))
        fontFeatureSettings = "tnum"
        setPadding(dreamDp(6), 0, 0, dreamDp(10))
        visibility = View.GONE
    }
    clockRow.addView(clockTv)
    clockRow.addView(secTv)
    val dateTv = TextView(this).apply {
        textSize = 17f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        setTextColor(Color.argb(235, 226, 232, 240))
        setShadowLayer(dreamDp(10).toFloat(), 0f, dreamDp(2).toFloat(), Color.argb(128, 0, 0, 0))
        setPadding(dreamDp(2), dreamDp(6), 0, 0)
    }

    // Matches HA ambient-render.ts top-left order: badge-row ABOVE clock-wrap ABOVE date
    val badgeRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dreamDp(8))
    }
    val scenarioBadgeTv = TextView(this).apply {
        text = getString(R.string.dream_badge_auto)
        textSize = 10.5f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        letterSpacing = 0.10f
        setTextColor(Color.argb(217, 226, 232, 240))
        background = dreamRoundedBg(GLASS_FILL, 99, 1f, GLASS_BORDER)
        setPadding(dreamDp(12), dreamDp(4), dreamDp(12), dreamDp(4))
    }
    val haOfflinePill = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = dreamRoundedBg(OFFLINE_PILL_FILL, 99, 1f, OFFLINE_PILL_BORDER)
        setPadding(dreamDp(11), dreamDp(4), dreamDp(12), dreamDp(4))
        visibility = View.GONE
        addView(buildStatusDot(AMBER_DOT_COLOR, sizeDp = 7, marginEndDp = 7))
        addView(
            TextView(this@buildTvDreamViews).apply {
                text = getString(R.string.dream_ha_offline_fallback)
                textSize = 10.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setTextColor(AMBER_DOT_COLOR)
                maxLines = 1
            },
        )
    }
    badgeRow.addView(scenarioBadgeTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
    badgeRow.addView(haOfflinePill, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dreamDp(8) })
    leftTopCol.addView(badgeRow)
    leftTopCol.addView(clockRow)
    leftTopCol.addView(dateTv)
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
        setTextColor(Color.WHITE)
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
    stage: de.faserf.notify.feed.ScreensaverStageSelection,
    rotationIndex: Int,
    scenario: String = "ambient",
) {
    val showWeather = settings.showWeather && intelligence.weatherFormatted.isNotBlank()
    ui.weatherSection.visibility = if (showWeather) View.VISIBLE else View.GONE
    ui.weatherMainTv.text = intelligence.weatherFormatted

    val (condLabel, subDetails) = splitDreamWeatherMeta(intelligence.weatherSubtitle, intelligence.location)
    ui.weatherCondTv.visibility = View.GONE
    val combinedSub = listOf(condLabel, subDetails).filter(String::isNotBlank).joinToString(" · ")
    ui.weatherSubTv.text = if (vis.showAmbientExtras) combinedSub else ""
    ui.weatherSubTv.visibility = if (vis.showAmbientExtras && combinedSub.isNotBlank()) View.VISIBLE else View.GONE

    ui.hourlyRow.removeAllViews()
    if (vis.showHourlyForecast) {
        intelligence.hourlyForecast.take(4).forEachIndexed { idx, slot ->
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = dreamRoundedBg(GLASS_FILL, 10, 1f, GLASS_BORDER)
                setPadding(dreamDp(10), dreamDp(5), dreamDp(10), dreamDp(5))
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
        val statusLabels = stage.statusPills.map { it.label }.ifEmpty { intelligence.kpis.take(3) }
        when (scenario) {
            "night-clock" -> {
                ui.insightsRow.visibility = View.GONE
                ui.kpiStripRow.visibility = View.GONE
            }
            "media" -> {
                ui.insightsRow.visibility = View.GONE
                renderDreamKpis(ui.kpiStripRow, statusLabels, 0)
            }
            "energy" -> {
                renderDreamEnergyBody(ui.insightsRow, intelligence)
                renderDreamKpis(ui.kpiStripRow, statusLabels, 0)
            }
            else -> {
                renderDreamSpotlightStage(ui.insightsRow, stage, rotationIndex)
                renderDreamKpis(ui.kpiStripRow, statusLabels, 0)
            }
        }
        ui.wallpaperCreditTv.visibility = if (ui.wallpaperCreditTv.text.isNotBlank()) View.VISIBLE else View.GONE
    } else {
        ui.insightsRow.visibility = View.GONE
        ui.kpiStripRow.visibility = View.GONE
        ui.wallpaperCreditTv.visibility = View.GONE
    }
    applyDreamClockScenarioLayout(ui, scenario)
}

internal fun Context.renderDreamInsights(
    insightsRow: LinearLayout,
    list: List<TvDreamInsightCard>,
    deckIdx: Int,
    maxVisible: Int = 2,
) {
    insightsRow.removeAllViews()
    if (list.isEmpty()) { insightsRow.visibility = View.GONE; return }
    insightsRow.visibility = View.VISIBLE
    val left = deckIdx.mod(list.size)
    val count = maxVisible.coerceIn(1, list.size)
    val indices = List(count) { offset -> (left + offset) % list.size }
    indices.forEachIndexed { pos, idx ->
        val card = list[idx]
        val accent = parseDreamColorSafe(card.accentHex)
        val cv = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = dreamSpatialCardBg(GLASS_FILL, 14, 1f, GLASS_BORDER)
            setPadding(dreamDp(16), dreamDp(12), dreamDp(16), dreamDp(12))
            elevation = dreamDp(8).toFloat()
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        textCol.addView(TextView(this).apply {
            text = "${card.icon}  ${card.category}"
            textSize = 9.5f
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(accent)
        })
        textCol.addView(TextView(this).apply {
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
        textCol.addView(TextView(this).apply {
            text = card.subtitle
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            maxLines = if (isRichDetailCard) 4 else 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dreamDp(2).toFloat(), 1.0f)
        })
        val qrBox = HermesTvDreamQr.buildQrBox(this, card.qrUrl, card.qrCaption)
        if (qrBox != null) {
            cv.orientation = LinearLayout.HORIZONTAL
            cv.gravity = Gravity.CENTER_VERTICAL
            cv.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dreamDp(10) })
            cv.addView(qrBox, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        } else {
            cv.addView(textCol, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        insightsRow.addView(
            cv,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (pos < indices.lastIndex) marginEnd = dreamDp(12)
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
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.parseColor(if (isPinned) "#F8FAFC" else "#E2E8F0"))
            setShadowLayer(dreamDp(6).toFloat(), 0f, dreamDp(1).toFloat(), Color.argb(140, 0, 0, 0))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dreamDp(260)
            background = dreamSpatialPillBg(
                fillColor = if (isPinned) PINNED_KPI_FILL else GLASS_FILL,
                radiusDp = 11,
                strokeWidthDp = 1f,
                strokeColor = if (isPinned) PINNED_KPI_BORDER else GLASS_BORDER,
            )
            setPadding(dreamDp(14), dreamDp(6), dreamDp(14), dreamDp(6))
        }
        kpiStripRow.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(8) })
    }
}
