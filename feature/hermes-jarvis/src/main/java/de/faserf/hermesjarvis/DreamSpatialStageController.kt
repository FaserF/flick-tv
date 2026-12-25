// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.tokens.FaserfSpatialTokens
import de.faserf.tokens.SpatialDepthMode

/**
 * Pure-JVM testable decision model for [DreamSpatialStageController].
 */
internal data class DreamSpatialFrameState(
    val mode: SpatialDepthMode,
    val intensity: Float,
    val swayDeg: Float,
    val coverTiltDeg: Float,
    val bgDriftPx: Float,
    val isFlat: Boolean,
)

internal fun resolveDreamSpatialFrame(
    modeRaw: String?,
    scenario: String,
    dimFactor: Float,
    deepPowerSave: Boolean,
    animatorScale: Float,
    isOled: Boolean = false,
): DreamSpatialFrameState {
    val mode = SpatialDepthMode.fromWire(modeRaw)
    val isNightClock = scenario == "night-clock"
    val intensity = FaserfSpatialTokens.resolveEffectiveIntensity(
        mode = mode,
        isOled = isOled,
        reducedMotion = animatorScale <= 0f,
        isNightClock = isNightClock,
        deepPowerSave = deepPowerSave,
        dimFactor = dimFactor,
    )
    if (intensity <= 0f) {
        return DreamSpatialFrameState(
            mode = SpatialDepthMode.OFF,
            intensity = 0f,
            swayDeg = 0f,
            coverTiltDeg = 0f,
            bgDriftPx = 0f,
            isFlat = true,
        )
    }
    val spec = FaserfSpatialTokens.specFor(mode)
    return DreamSpatialFrameState(
        mode = mode,
        intensity = intensity,
        swayDeg = spec.swayDeg * intensity,
        coverTiltDeg = spec.coverTiltDeg * intensity,
        bgDriftPx = spec.parallaxTvBgPx * intensity,
        isFlat = false,
    )
}

/**
 * Builds a layered floating glass card drawable with an ambient outer shadow rim,
 * translucent glass body, hairline border, and crisp top-edge specular highlight.
 */
internal fun Context.dreamSpatialCardBg(
    fillColor: Int,
    radiusDp: Int,
    strokeWidthDp: Float = 1f,
    strokeColor: Int = Color.argb(36, 255, 255, 255),
    spatialActive: Boolean = true,
): Drawable {
    val base = dreamRoundedBg(fillColor, radiusDp, strokeWidthDp, strokeColor)
    if (!spatialActive) return base
    val radiusPx = dreamDp(radiusDp).toFloat()
    val outerShadow = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx + dreamDp(2).toFloat()
        setColor(Color.argb(46, 0, 0, 0))
    }
    val specularTop = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(Color.argb(40, 255, 255, 255), Color.argb(10, 255, 255, 255), Color.TRANSPARENT),
    ).apply { cornerRadius = radiusPx }
    val shadowPad = dreamDp(2)
    return LayerDrawable(arrayOf(outerShadow, base, specularTop)).apply {
        setLayerInset(1, 0, 0, 0, shadowPad)
        setLayerInset(2, 1, 1, 1, shadowPad)
    }
}

/** Subtle specular-rimmed pill background for KPI chips and forecast pills. */
internal fun Context.dreamSpatialPillBg(
    fillColor: Int,
    radiusDp: Int,
    strokeWidthDp: Float = 1f,
    strokeColor: Int = Color.argb(36, 255, 255, 255),
    spatialActive: Boolean = true,
): Drawable = dreamSpatialCardBg(fillColor, radiusDp, strokeWidthDp, strokeColor, spatialActive)

internal fun applyDreamTextDepthShadow(tv: TextView, enabled: Boolean) {
    if (enabled) {
        tv.setShadowLayer(18f, 0f, 6f, Color.argb(165, 0, 0, 0))
    } else {
        tv.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
    }
}

/**
 * View-layer 4-layer 3D spatial depth stage controller for [HermesTvDreamService].
 * Drives Layer 0 opposing background drift, Layer 1 typography shadow, Layer 2 slow 24s
 * insight-card sway, and Layer 3 Media-Hero sway + angled 3D poster.
 * Automatically flattens completely on `off`, `night-clock`, `dimFactor <= 0.55f`,
 * `deepPowerSave`, `animatorScale <= 0f`, or OLED mode.
 */
internal class DreamSpatialStageController(
    private val ui: TvDreamViews,
    private val mediaHero: HermesTvDreamMediaHeroView?,
) {
    private var bgDriftAnim: AnimatorSet? = null
    private var cardSwayAnim: AnimatorSet? = null
    private var heroSwayAnim: AnimatorSet? = null
    private var lastState: DreamSpatialFrameState? = null

    private fun applyPerspective(view: View) {
        val density = view.resources.displayMetrics.density
        view.cameraDistance = (FaserfSpatialTokens.PerspectivePx / 90f).coerceAtLeast(12f) * density
    }

    fun applyEffectiveState(
        modeRaw: String?,
        scenario: String,
        dimFactor: Float,
        deepPowerSave: Boolean,
        animatorScale: Float,
        isOled: Boolean = false,
    ): DreamSpatialFrameState {
        val frame = resolveDreamSpatialFrame(modeRaw, scenario, dimFactor, deepPowerSave, animatorScale, isOled)
        val changed = lastState == null ||
            lastState?.isFlat != frame.isFlat ||
            lastState?.mode != frame.mode ||
            kotlin.math.abs((lastState?.intensity ?: 0f) - frame.intensity) > 0.08f
        lastState = frame

        applyDreamTextDepthShadow(ui.clockTv, !frame.isFlat)
        applyDreamTextDepthShadow(ui.weatherMainTv, !frame.isFlat)

        if (frame.isFlat) {
            flattenAll()
            return frame
        }

        mediaHero?.applySpatialTilt(frame.coverTiltDeg)
        if (changed) {
            restartBgDrift(frame.bgDriftPx)
            restartCardSway(frame.swayDeg)
            restartHeroSway(frame.swayDeg)
        }
        return frame
    }

    /** Re-attaches slow sway animators after [ui.insightsRow] children are re-rendered. */
    fun refreshInsightCards() {
        val frame = lastState ?: return
        if (frame.isFlat) {
            cardSwayAnim?.cancel()
            cardSwayAnim = null
            resetRowChildren(ui.insightsRow)
        } else {
            restartCardSway(frame.swayDeg)
        }
    }

    private fun restartBgDrift(driftPx: Float) {
        bgDriftAnim?.cancel()
        if (driftPx <= 0.1f) {
            ui.bgImageA.translationX = 0f; ui.bgImageB.translationX = 0f
            ui.bgImageA.translationY = 0f; ui.bgImageB.translationY = 0f
            return
        }
        val interp = AccelerateDecelerateInterpolator()
        val dur = FaserfSpatialTokens.DriftDurationMs
        val animators = listOf(ui.bgImageA, ui.bgImageB).flatMap { bg ->
            listOf(
                ObjectAnimator.ofFloat(bg, View.TRANSLATION_X, -driftPx, driftPx).apply {
                    duration = dur; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = interp
                },
                ObjectAnimator.ofFloat(bg, View.TRANSLATION_Y, -driftPx * 0.45f, driftPx * 0.35f).apply {
                    duration = dur + 4000L; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = interp
                },
            )
        }
        bgDriftAnim = AnimatorSet().apply { playTogether(animators); start() }
    }

    private fun restartCardSway(swayDeg: Float) {
        cardSwayAnim?.cancel()
        val count = ui.insightsRow.childCount
        if (count == 0 || swayDeg <= 0.05f) return
        val interp = AccelerateDecelerateInterpolator()
        val dur = FaserfSpatialTokens.SwayDurationMs
        val animators = (0 until count).flatMap { idx ->
            val card = ui.insightsRow.getChildAt(idx)
            applyPerspective(card)
            val sign = if (idx % 2 == 0) 1f else -1f
            listOf(
                ObjectAnimator.ofFloat(card, View.ROTATION_X, swayDeg * 0.45f * sign, -swayDeg * 0.45f * sign).apply {
                    duration = dur; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = interp
                },
                ObjectAnimator.ofFloat(card, View.ROTATION_Y, -swayDeg * 0.75f * sign, swayDeg * 0.75f * sign).apply {
                    duration = dur; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = interp
                },
            )
        }
        cardSwayAnim = AnimatorSet().apply { playTogether(animators); start() }
    }

    private fun restartHeroSway(swayDeg: Float) {
        heroSwayAnim?.cancel()
        val heroView = mediaHero?.view ?: return
        if (swayDeg <= 0.05f) return
        applyPerspective(heroView)
        val interp = AccelerateDecelerateInterpolator()
        val dur = FaserfSpatialTokens.SwayDurationMs
        heroSwayAnim = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(heroView, View.ROTATION_X, swayDeg * 0.5f, -swayDeg * 0.4f).apply {
                    duration = dur; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = interp
                },
                ObjectAnimator.ofFloat(heroView, View.ROTATION_Y, -swayDeg * 0.85f, swayDeg * 0.85f).apply {
                    duration = dur; repeatCount = ObjectAnimator.INFINITE; repeatMode = ObjectAnimator.REVERSE; interpolator = interp
                },
            )
            start()
        }
    }

    private fun resetRowChildren(row: LinearLayout) {
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            child.rotationX = 0f; child.rotationY = 0f
            child.translationX = 0f; child.translationY = 0f
        }
    }

    private fun flattenAll() {
        bgDriftAnim?.cancel(); bgDriftAnim = null
        cardSwayAnim?.cancel(); cardSwayAnim = null
        heroSwayAnim?.cancel(); heroSwayAnim = null
        ui.bgImageA.translationX = 0f; ui.bgImageA.translationY = 0f
        ui.bgImageB.translationX = 0f; ui.bgImageB.translationY = 0f
        resetRowChildren(ui.insightsRow)
        mediaHero?.view?.let { v -> v.rotationX = 0f; v.rotationY = 0f }
        mediaHero?.applySpatialTilt(0f)
    }

    fun release() {
        flattenAll()
        lastState = null
    }
}
