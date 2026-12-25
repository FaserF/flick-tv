// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView

private val SCENARIO_GLASS_FILL = Color.argb(122, 11, 17, 32)
private val SCENARIO_GLASS_BORDER = Color.argb(36, 255, 255, 255)
private val ENERGY_GREEN_BORDER = Color.argb(115, 52, 211, 153)
private val LIGHTS_AMBER_BORDER = Color.argb(102, 251, 191, 36)

/**
 * Scenario-specific native views matching `ambient-render.ts` for 1:1 parity across
 * `ambient`, `media`, `morning`, `night-clock`, `energy`, and `news`.
 */
internal fun Context.renderDreamEnergyBody(
    container: LinearLayout,
    intelligence: TvDreamIntelligence,
) {
    container.removeAllViews()
    container.orientation = LinearLayout.HORIZONTAL
    container.visibility = View.VISIBLE

    val powerCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = dreamSpatialCardBg(SCENARIO_GLASS_FILL, 18, 1.2f, ENERGY_GREEN_BORDER)
        setPadding(dreamDp(22), dreamDp(18), dreamDp(22), dreamDp(18))
        elevation = dreamDp(8).toFloat()
    }
    powerCard.addView(TextView(this).apply {
        text = "⚡ ENERGY LIVE"
        textSize = 10f
        typeface = Typeface.MONOSPACE
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.08f
        setTextColor(Color.parseColor("#34D399"))
    })
    val wattsLabel = intelligence.powerWatts?.let { "$it W" } ?: "—"
    powerCard.addView(TextView(this).apply {
        text = wattsLabel
        textSize = 44f
        setTypeface(null, Typeface.BOLD)
        setTextColor(Color.parseColor("#34D399"))
        setPadding(0, dreamDp(6), 0, dreamDp(4))
    })
    val lightsCount = intelligence.activeLights.size
    powerCard.addView(TextView(this).apply {
        text = if (lightsCount == 1) "1 active light" else "$lightsCount active lights"
        textSize = 13f
        setTextColor(Color.parseColor("#CBD5E1"))
    })

    val lightsCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = dreamSpatialCardBg(SCENARIO_GLASS_FILL, 18, 1.2f, LIGHTS_AMBER_BORDER)
        setPadding(dreamDp(22), dreamDp(18), dreamDp(22), dreamDp(18))
        elevation = dreamDp(8).toFloat()
    }
    lightsCard.addView(TextView(this).apply {
        text = "💡 ACTIVE LIGHTS & DEVICES"
        textSize = 10f
        typeface = Typeface.MONOSPACE
        setTypeface(typeface, Typeface.BOLD)
        letterSpacing = 0.08f
        setTextColor(Color.parseColor("#FBBF24"))
    })
    val pillsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dreamDp(10), 0, 0)
    }
    val names = intelligence.activeLights.take(6)
    if (names.isEmpty()) {
        lightsCard.addView(TextView(this).apply {
            text = getString(R.string.dream_all_lights_off)
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, dreamDp(10), 0, 0)
        })
    } else {
        names.forEachIndexed { idx, name ->
            pillsRow.addView(
                TextView(this).apply {
                    text = name
                    textSize = 11.5f
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    background = dreamRoundedBg(Color.argb(115, 15, 23, 42), 10, 1f, SCENARIO_GLASS_BORDER)
                    setPadding(dreamDp(10), dreamDp(5), dreamDp(10), dreamDp(5))
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    if (idx > 0) marginStart = dreamDp(6)
                },
            )
        }
        lightsCard.addView(pillsRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    container.addView(powerCard, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.1f).apply { marginEnd = dreamDp(14) })
    container.addView(lightsCard, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1.6f))
}

internal fun Context.renderDreamMorningCommuteBanner(
    container: LinearLayout,
    commuteStatus: String,
    mediaTitle: String = "",
) {
    if (commuteStatus.isBlank() && mediaTitle.isBlank()) {
        container.visibility = View.GONE
        return
    }
    container.removeAllViews()
    container.visibility = View.VISIBLE
    if (commuteStatus.isNotBlank()) {
        container.addView(
            TextView(this).apply {
                text = "🚆 $commuteStatus"
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = dreamRoundedBg(SCENARIO_GLASS_FILL, 14, 1f, Color.argb(97, 56, 189, 248))
                setPadding(dreamDp(16), dreamDp(8), dreamDp(16), dreamDp(8))
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dreamDp(10) },
        )
    }
    if (mediaTitle.isNotBlank()) {
        container.addView(
            TextView(this).apply {
                text = "🎵 $mediaTitle"
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = dreamRoundedBg(SCENARIO_GLASS_FILL, 14, 1f, Color.argb(140, 167, 139, 250))
                setPadding(dreamDp(16), dreamDp(8), dreamDp(16), dreamDp(8))
            },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
    }
}

internal fun applyDreamClockScenarioLayout(
    ui: TvDreamViews,
    scenario: String,
) {
    val isNight = scenario == "night-clock"
    ui.clockTv.textSize = if (isNight) 108f else 68f
    ui.dateTv.gravity = if (isNight) Gravity.CENTER_HORIZONTAL else Gravity.START
    ui.weatherSection.visibility = if (isNight) View.GONE else ui.weatherSection.visibility
    ui.kpiStripRow.visibility = if (isNight) View.GONE else ui.kpiStripRow.visibility
}

internal const val KPI_PINNED_COUNT = 2
internal const val KPI_MAX_VISIBLE = 5

internal fun parseDreamColorSafe(hex: String, fallback: Int = Color.parseColor("#38BDF8")): Int =
    try { Color.parseColor(hex) } catch (_: Exception) { fallback }

internal fun splitDreamWeatherMeta(subtitle: String, location: String): Pair<String, String> {
    val parts = subtitle.split("•").map { it.trim() }.filter { it.isNotEmpty() }
    val condition = parts.firstOrNull()?.takeIf { !it.startsWith("H:") && !it.startsWith("T:") && !it.contains("%") }.orEmpty()
    val detailParts = buildList {
        addAll(if (condition.isNotEmpty()) parts.drop(1) else parts)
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
    if (cleaned.size <= KPI_MAX_VISIBLE) return cleaned.mapIndexed { idx, label -> label to (idx < KPI_PINNED_COUNT) }
    val pinned = cleaned.take(KPI_PINNED_COUNT).map { it to true }
    val rotatingSlots = (KPI_MAX_VISIBLE - KPI_PINNED_COUNT).coerceAtLeast(1)
    val pages = cleaned.drop(KPI_PINNED_COUNT).chunked(rotatingSlots)
    return pinned + pages[kpiPage.mod(pages.size)].map { it to false }
}
