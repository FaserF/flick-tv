// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.android.GoogleTv16OverlayViews
import de.faserf.notify.android.OverlayCallbacks
import de.faserf.notify.android.RichNotificationDispatcher
import de.faserf.notify.android.UnifiedOverlayRenderer
import de.faserf.notify.snooze.SnoozePreset
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine

/**
 * Presents Google TV 16 / Android 16 Pixel break notifications without tearing down
 * an already-visible overlay (preventing video stream flashes) and routes `Done` /
 * `5 min` / Hold-to-Dismiss callbacks back to the coordinator.
 */
internal class EyeCareBreakOverlayPresenter(
    private val appContext: Context,
    private val windowManager: WindowManager,
    private val isTvProvider: () -> Boolean,
    private val onAcknowledge: (NotificationEnvelope, WellbeingKind?, Boolean, Int) -> Unit,
    private val onSnoozeTopic: (NotificationEnvelope, SnoozePreset) -> Unit,
    private val onQuickDismissInsight: (NotificationEnvelope) -> Unit,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var activeEnvelopeId: String? = null
    private var activeEnvelope: NotificationEnvelope? = null
    private var autoDismiss: Runnable? = null

    val hasActiveOverlay: Boolean get() = activeView != null

    fun show(envelope: NotificationEnvelope) {
        val isTv = isTvProvider()
        val envId = envelope.effectiveId
        if (!isTv) {
            runCatching {
                RichNotificationDispatcher.publish(
                    appContext,
                    RichNotificationDispatcher.toRequest(
                        envelope,
                        actionReceiverPackage = appContext.packageName,
                    ),
                )
            }
            if (!RichNotificationDispatcher.shouldEscalateToPhoneOverlay(envelope)) return
        }
        if (!Settings.canDrawOverlays(appContext)) return
        mainHandler.post {
            if (activeView != null && activeEnvelopeId == envId) return@post
            dismiss(immediate = true, cancelNotification = false)
            val kindFor: (NotificationEnvelope) -> WellbeingKind? = { env ->
                if (env.id.startsWith("wellbeing_")) {
                    WellbeingKind.fromWire(env.id.removePrefix("wellbeing_"))
                } else {
                    null
                }
            }
            val holdCooldownFor: (NotificationEnvelope) -> Int = { env ->
                if ((env.escalation?.holdToDismissMs ?: 0L) > 0L) HOLD_DISMISS_MIN_COOLDOWN_MIN else 0
            }
            val callbacks = OverlayCallbacks(
                onAction = { env, action ->
                    val parsed = WellbeingReminderEngine.parseAction(action.id)
                    cancelSystemNotification(env)
                    if (parsed != null) {
                        val isSnooze = parsed.first == "snooze"
                        dismiss(cancelNotification = false)
                        onAcknowledge(env, parsed.second, isSnooze, if (isSnooze) 0 else holdCooldownFor(env))
                    } else {
                        val isSnooze = action.semanticAction.equals("snooze", ignoreCase = true)
                        dismiss(cancelNotification = false)
                        onAcknowledge(env, kindFor(env), isSnooze, if (isSnooze) 0 else holdCooldownFor(env))
                    }
                    onQuickDismissInsight(env)
                },
                onDismiss = { env ->
                    cancelSystemNotification(env)
                    dismiss(cancelNotification = false)
                    onAcknowledge(env, kindFor(env), false, holdCooldownFor(env))
                },
                onSnooze = { env, preset ->
                    cancelSystemNotification(env)
                    dismiss(cancelNotification = false)
                    onAcknowledge(env, kindFor(env), true, 0)
                    onSnoozeTopic(env, preset)
                },
            )
            val model = UnifiedOverlayRenderer.buildModel(envelope)
            val view = UnifiedOverlayRenderer.buildView(appContext, envelope, callbacks)
            val params = UnifiedOverlayRenderer.createWindowLayoutParams(appContext, model)
            runCatching {
                windowManager.addView(view, params)
                activeView = view
                activeEnvelopeId = envId
                activeEnvelope = envelope
                GoogleTv16OverlayViews.animateEnter(view, isPhone = !isTv)
                val auto = Runnable { dismiss(cancelNotification = false) }
                autoDismiss = auto
                mainHandler.postDelayed(auto, model.durationMs)
            }
        }
    }

    fun dismiss(immediate: Boolean = false, cancelNotification: Boolean = false) {
        autoDismiss?.let { mainHandler.removeCallbacks(it) }
        autoDismiss = null
        val env = activeEnvelope
        if (cancelNotification && env != null) cancelSystemNotification(env)
        val v = activeView ?: return
        activeView = null
        activeEnvelopeId = null
        activeEnvelope = null
        if (immediate) {
            runCatching { windowManager.removeViewImmediate(v) }
        } else {
            GoogleTv16OverlayViews.animateExit(v, isPhone = !isTvProvider()) {
                runCatching { windowManager.removeViewImmediate(v) }
            }
        }
    }

    private fun cancelSystemNotification(envelope: NotificationEnvelope) {
        if (isTvProvider()) return
        runCatching {
            RichNotificationDispatcher.cancel(
                appContext,
                envelope.effectiveId.hashCode(),
                envelope.replaceTag.ifBlank { null },
            )
        }
    }

    companion object {
        const val HOLD_DISMISS_MIN_COOLDOWN_MIN = 30
    }
}
