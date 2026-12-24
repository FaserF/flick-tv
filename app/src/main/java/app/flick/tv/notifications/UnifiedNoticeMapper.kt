package app.flick.tv.notifications

import android.content.Context
import android.view.WindowManager
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import de.faserf.notify.TriageTier
import de.faserf.notify.android.OverlayRenderModel
import de.faserf.notify.android.UnifiedOverlayRenderer

/**
 * Adapter unifying `NoticeOverlay` / `TvNotice` with the shared `de.faserf:notify-android`
 * `NotificationEnvelope` and `UnifiedOverlayRenderer` contract.
 */
internal object UnifiedNoticeMapper {

    fun toEnvelope(notice: TvNotice, topic: String = "smarthome", triageTier: TriageTier = TriageTier.NORMAL): NotificationEnvelope =
        NotificationEnvelope(
            id = notice.id,
            topic = topic,
            title = notice.title,
            message = notice.message,
            triageTier = triageTier,
            silent = !notice.interactive && triageTier == TriageTier.SILENT,
            durationSeconds = ((notice.timeoutMillis / 1000L).toInt()).coerceIn(2, 120),
            actions = notice.actions.map { NotifyAction(id = it.actionId, label = it.label) },
        )

    fun buildRenderModel(notice: TvNotice): OverlayRenderModel =
        UnifiedOverlayRenderer.buildModel(toEnvelope(notice), maxActions = UnifiedOverlayRenderer.MAX_ACTION_BUTTONS)

    fun createWindowLayoutParams(context: Context, notice: TvNotice): WindowManager.LayoutParams {
        val model = buildRenderModel(notice).copy(interactive = notice.interactive)
        return UnifiedOverlayRenderer.createWindowLayoutParams(context, model)
    }
}
