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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.notify.LauncherNotificationHub
import de.faserf.notify.TriageTier
import de.faserf.notify.feed.AmbientStatusPill
import de.faserf.notify.feed.AmbientSurfaceItem
import de.faserf.notify.feed.ScreensaverStageSelection
import de.faserf.notify.feed.UnifiedSurfaceFeedEngine
import java.util.Calendar

private val SPOTLIGHT_GLASS_FILL = Color.argb(48, 15, 23, 42) // ~19% matching HA airy glass
private val SPOTLIGHT_GLASS_BORDER = Color.argb(31, 255, 255, 255)
private val SPOTLIGHT_URGENT_FILL = Color.argb(96, 69, 10, 10)
private val SPOTLIGHT_URGENT_BORDER = Color.argb(128, 248, 113, 113)

internal fun buildDreamSpotlightStage(
    context: Context,
    intelligence: TvDreamIntelligence,
): ScreensaverStageSelection {
    val cfg = EcosystemConfigStore.get(context).current
    val toggles = LauncherNotificationHub.sourceToggles(cfg)
    val hasCommuteKpi = intelligence.kpis.any { it.contains("🚆") || it.contains("→") }
    val extraItems = intelligence.insights
        .filterNot { hasCommuteKpi && (it.category.contains("COMMUTE", true) || it.category.contains("TRANSIT", true) || it.category.contains("PENDEL", true)) }
        .mapIndexed { idx, card ->
        AmbientSurfaceItem(
            id = "dream_ins_${idx}_${card.category.lowercase()}",
            kind = UnifiedSurfaceFeedEngine.inferKind(card.category),
            triageTier = if (card.category.contains("WARN", true) || card.category.contains("ALERT", true)) {
                TriageTier.URGENT
            } else {
                TriageTier.AMBIENT
            },
            badge = card.category,
            icon = card.icon,
            title = card.title,
            subtitle = card.subtitle,
            accentHex = card.accentHex,
            qrUrl = card.qrUrl,
            qrCaption = card.qrCaption,
        )
    }
    val fleetPill = if (intelligence.activeAgents > 0) "🤖 ${intelligence.activeAgents} active" else ""
    return UnifiedSurfaceFeedEngine.selectScreensaverStage(
        notices = LauncherNotificationHub.inbox.activeForSharedScreen(toggles.livingRoomChatPrivacy),
        extraItems = extraItems,
        statusPills = intelligence.kpis.mapIndexed { idx, lbl -> AmbientStatusPill("kpi_$idx", lbl) },
        fleetPillLabel = fleetPill,
        toggles = toggles,
        rotationIndex = LauncherNotificationHub.rotation.index,
        localHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
    )
}

internal fun Context.renderDreamSpotlightStage(
    insightsRow: LinearLayout,
    stage: ScreensaverStageSelection,
    rotationIndex: Int,
) {
    insightsRow.removeAllViews()
    val primary = stage.primaryCard ?: run { insightsRow.visibility = View.GONE; return }
    // Matches HA ambient-render.ts: single spotlight column (<= 760dp) unless a pinned alert splits 2-col
    val useSplit = primary.isPinnable && stage.secondaryCard != null
    val cards = if (useSplit) listOfNotNull(primary, stage.secondaryCard) else listOf(primary)
    insightsRow.visibility = View.VISIBLE
    cards.forEachIndexed { pos, item ->
        val accent = parseDreamColorSafe(item.accentHex)
        val isUrgent = item.isPinnable
        val cv = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = dreamSpatialCardBg(
                fillColor = if (isUrgent) SPOTLIGHT_URGENT_FILL else SPOTLIGHT_GLASS_FILL,
                radiusDp = 24,
                strokeWidthDp = 1f,
                strokeColor = if (isUrgent) SPOTLIGHT_URGENT_BORDER else SPOTLIGHT_GLASS_BORDER,
            )
            setPadding(dreamDp(18), dreamDp(14), dreamDp(18), dreamDp(12))
            elevation = dreamDp(8).toFloat()
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val etaSuffix = item.liveCard?.etaText?.takeIf(String::isNotBlank)?.let { " · $it" }.orEmpty()
        textCol.addView(TextView(this).apply {
            text = "${item.icon}  ${item.badge}$etaSuffix"
            textSize = 10f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
            setTextColor(accent)
        })
        textCol.addView(TextView(this).apply {
            text = item.title
            textSize = 15.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dreamDp(4), 0, dreamDp(2))
        })
        if (item.subtitle.isNotBlank()) {
            textCol.addView(TextView(this).apply {
                text = item.subtitle
                textSize = 12f
                setTextColor(Color.parseColor("#CBD5E1"))
                maxLines = if (isUrgent) 4 else 3
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dreamDp(2).toFloat(), 1.0f)
            })
        }
        item.liveCard?.progress?.let { pct ->
            val track = FrameLayout(this).apply { setBackgroundColor(Color.argb(38, 255, 255, 255)) }
            track.addView(
                View(this).apply { setBackgroundColor(accent) },
                FrameLayout.LayoutParams(dreamDp((pct.coerceIn(0, 100) * 2.4f).toInt()), dreamDp(3)),
            )
            textCol.addView(track, LinearLayout.LayoutParams(MATCH_PARENT, dreamDp(3)).apply { topMargin = dreamDp(8) })
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        HermesTvDreamQr.buildQrBox(this, item.qrUrl, item.qrCaption)?.let { qrBox ->
            row.addView(qrBox, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dreamDp(10) })
        }
        cv.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (pos == cards.lastIndex && stage.rotatingItems.size > 1) {
            val dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dreamDp(8), 0, 0) }
            val totalDots = stage.rotatingItems.size.coerceAtMost(7)
            val activeDot = rotationIndex.mod(totalDots)
            repeat(totalDots) { idx ->
                dots.addView(
                    View(this).apply { background = dreamRoundedBg(if (idx == activeDot) accent else Color.argb(72, 255, 255, 255), 99) },
                    LinearLayout.LayoutParams(dreamDp(if (idx == activeDot) 14 else 5), dreamDp(3)).apply { if (idx > 0) marginStart = dreamDp(4) },
                )
            }
            cv.addView(dots)
        }
        val lp = LinearLayout.LayoutParams(
            if (cards.size == 1) dreamDp(760) else 0,
            WRAP_CONTENT,
            if (cards.size == 1) 0f else (if (pos == 0) 1.15f else 0.85f),
        ).apply { if (pos < cards.lastIndex) marginEnd = dreamDp(12) }
        insightsRow.addView(cv, lp)
    }
}

internal fun handleDreamKeyEvent(
    event: android.view.KeyEvent,
    visualPhase: DreamVisualPhase,
    activeStage: ScreensaverStageSelection,
    onStep: (Int) -> Unit,
    onRender: () -> Unit,
    onFinish: () -> Unit,
): Boolean {
    if (event.action != android.view.KeyEvent.ACTION_DOWN) return false
    return when (event.keyCode) {
        android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { onStep(-1); true }
        android.view.KeyEvent.KEYCODE_DPAD_RIGHT, android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> { onStep(1); true }
        android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> {
            val primary = activeStage.primaryCard
            if (visualPhase != DreamVisualPhase.HA_WEBVIEW_ACTIVE && primary?.kind == de.faserf.notify.feed.AmbientSurfaceKind.NOTIFICATION) {
                LauncherNotificationHub.dismiss(primary.id)
                onRender()
            } else {
                onFinish()
            }
            true
        }
        else -> { onFinish(); true }
    }
}
