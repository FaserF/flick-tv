// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Space

internal const val DREAM_SKELETON_CROSSFADE_MS = 500L
internal const val DREAM_SKELETON_INSIGHT_COUNT = 2
internal const val DREAM_SKELETON_KPI_COUNT = 5

internal fun shouldShowDreamSkeleton(phase: DreamVisualPhase): Boolean =
    phase == DreamVisualPhase.HA_LOADING_SHELL

/**
 * 1:1 Standby Skeleton matching `ambient-styles.ts` geometry (48dp/36dp padding,
 * 2-column insight skeleton cards, 5 KPI skeleton pills, weather skeleton)
 * with a subtle shimmer pulse that respects system `animatorScale`.
 */
internal class HermesTvDreamSkeleton(context: Context) {
    private val shimmerViews = mutableListOf<View>()
    private var shimmerAnim: AnimatorSet? = null

    val view: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dreamDp(48), context.dreamDp(36), context.dreamDp(48), context.dreamDp(36))
        visibility = View.GONE
    }

    init {
        // Top row mirrors clock slot on left + weather skeleton on right.
        // Real clock/date/badge are rendered directly by TvDreamViews above the scrim.
        val topSpacerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        topSpacerRow.addView(Space(context), LinearLayout.LayoutParams(0, context.dreamDp(112), 1f))

        val weatherSkeletonCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        weatherSkeletonCol.addView(
            context.skeletonBar(widthDp = 148, heightDp = 38, radiusDp = 10, strong = true),
            LinearLayout.LayoutParams(context.dreamDp(148), context.dreamDp(38)),
        )
        weatherSkeletonCol.addView(
            context.skeletonBar(widthDp = 210, heightDp = 14, radiusDp = 7),
            LinearLayout.LayoutParams(context.dreamDp(210), context.dreamDp(14)).apply {
                topMargin = context.dreamDp(8)
            },
        )
        val chipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        repeat(3) { idx ->
            chipRow.addView(
                context.skeletonBar(widthDp = 64, heightDp = 24, radiusDp = 8),
                LinearLayout.LayoutParams(context.dreamDp(64), context.dreamDp(24)).apply {
                    if (idx > 0) marginStart = context.dreamDp(6)
                },
            )
        }
        weatherSkeletonCol.addView(
            chipRow,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                topMargin = context.dreamDp(10)
            },
        )
        topSpacerRow.addView(weatherSkeletonCol, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        view.addView(topSpacerRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        view.addView(Space(context), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        // 2-column insight skeleton cards
        val insightsSkeletonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, context.dreamDp(12))
        }
        repeat(DREAM_SKELETON_INSIGHT_COUNT) { idx ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = context.dreamRoundedBg(
                    fillColor = Color.argb(112, 11, 17, 32),
                    radiusDp = 18,
                    strokeWidthDp = 1.2f,
                    strokeColor = Color.argb(38, 255, 255, 255),
                )
                setPadding(context.dreamDp(20), context.dreamDp(16), context.dreamDp(20), context.dreamDp(16))
            }
            card.addView(
                context.skeletonBar(widthDp = 96, heightDp = 10, radiusDp = 5, strong = true),
                LinearLayout.LayoutParams(context.dreamDp(96), context.dreamDp(10)),
            )
            card.addView(
                context.skeletonBar(widthDp = 240, heightDp = 18, radiusDp = 6, strong = true),
                LinearLayout.LayoutParams(MATCH_PARENT, context.dreamDp(18)).apply {
                    topMargin = context.dreamDp(10)
                    marginEnd = context.dreamDp(48)
                },
            )
            card.addView(
                context.skeletonBar(widthDp = 180, heightDp = 13, radiusDp = 6),
                LinearLayout.LayoutParams(MATCH_PARENT, context.dreamDp(13)).apply {
                    topMargin = context.dreamDp(8)
                    marginEnd = context.dreamDp(96)
                },
            )
            insightsSkeletonRow.addView(
                card,
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (idx == 0) marginEnd = context.dreamDp(14)
                },
            )
        }
        view.addView(insightsSkeletonRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        // 5 KPI skeleton pills
        val kpiRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val widths = listOf(96, 110, 128, 102, 116)
        repeat(DREAM_SKELETON_KPI_COUNT) { idx ->
            val w = widths[idx % widths.size]
            kpiRow.addView(
                context.skeletonBar(widthDp = w, heightDp = 28, radiusDp = 11, strong = idx < 2),
                LinearLayout.LayoutParams(context.dreamDp(w), context.dreamDp(28)).apply {
                    marginEnd = context.dreamDp(8)
                },
            )
        }
        view.addView(kpiRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun layoutParams(): FrameLayout.LayoutParams = FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)

    fun show(animatorScale: Float) {
        view.animate().cancel()
        view.visibility = View.VISIBLE
        view.alpha = 1f
        if (animatorScale > 0f) startShimmer() else stopShimmer()
    }

    fun crossfadeOut(animatorScale: Float, onComplete: () -> Unit = {}) {
        stopShimmer()
        view.animate().cancel()
        if (animatorScale <= 0f || view.visibility != View.VISIBLE) {
            view.alpha = 0f
            view.visibility = View.GONE
            onComplete()
            return
        }
        view.animate()
            .alpha(0f)
            .setDuration(DREAM_SKELETON_CROSSFADE_MS)
            .withEndAction {
                view.visibility = View.GONE
                onComplete()
            }
            .start()
    }

    fun release() {
        stopShimmer()
        view.animate().cancel()
    }

    private fun startShimmer() {
        if (shimmerAnim?.isRunning == true || shimmerViews.isEmpty()) return
        val anims = shimmerViews.map { bar ->
            ObjectAnimator.ofFloat(bar, View.ALPHA, 0.35f, 0.85f).apply {
                duration = 1_100L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
            }
        }
        shimmerAnim = AnimatorSet().apply {
            playTogether(anims)
            start()
        }
    }

    private fun stopShimmer() {
        shimmerAnim?.cancel()
        shimmerAnim = null
        shimmerViews.forEach { it.alpha = 0.6f }
    }

    private fun Context.skeletonBar(
        widthDp: Int,
        heightDp: Int,
        radiusDp: Int,
        strong: Boolean = false,
    ): View = View(this).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dreamDp(radiusDp).toFloat()
            setColor(
                if (strong) Color.argb(72, 226, 232, 240)
                else Color.argb(46, 148, 163, 184),
            )
        }
        minimumWidth = dreamDp(widthDp)
        minimumHeight = dreamDp(heightDp)
        alpha = 0.6f
        shimmerViews.add(this)
    }
}
