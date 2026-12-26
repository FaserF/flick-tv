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
 * `NotificationEnvelope` v2 and `UnifiedOverlayRenderer` contract.
 */
internal object UnifiedNoticeMapper {

    fun toEnvelope(notice: TvNotice, topic: String = "smarthome", triageTier: TriageTier = TriageTier.NORMAL, imageUrl: String? = null): NotificationEnvelope {
        val camEntity = notice.actions.firstNotNullOfOrNull { it.camera?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
        val effectiveTier = if (camEntity.isNotBlank() && triageTier == TriageTier.NORMAL) TriageTier.URGENT else triageTier
        return NotificationEnvelope(
            id = notice.id,
            dismissId = notice.dismissId,
            clearNotification = notice.clearNotification,
            topic = topic,
            title = notice.title,
            message = notice.message,
            triageTier = effectiveTier,
            silent = !notice.interactive && effectiveTier == TriageTier.SILENT,
            mediaUrl = imageUrl.orEmpty(),
            cameraEntityId = camEntity,
            snapshotUrl = imageUrl.orEmpty(),
            durationSeconds = ((notice.timeoutMillis / 1000L).toInt()).coerceIn(2, 120),
            actions = notice.actions.map { NotifyAction(id = it.actionId, label = it.label) },
            source = notice.source,
            escalation = notice.escalation,
            androidExtras = notice.androidExtras,
            tvExtras = notice.tvExtras,
            aiDraftReply = notice.aiDraftReply,
            aiReflexPrompt = notice.aiReflexPrompt,
        )
    }

    fun fromEnvelope(envelope: NotificationEnvelope): TvNotice = TvNotice(
        id = envelope.effectiveId,
        title = envelope.title,
        message = envelope.message,
        actions = envelope.actions.map { NoticeAction(actionId = it.id, label = it.label, noticeId = envelope.effectiveId) },
        persistent = envelope.androidExtras?.persistent == true || envelope.escalation?.requireAck == true,
        timeoutMillis = envelope.durationSeconds.coerceIn(2, 120) * 1000L,
        interactive = envelope.actions.isNotEmpty() || envelope.escalation?.requireAck == true,
        source = envelope.source,
        escalation = envelope.escalation,
        androidExtras = envelope.androidExtras,
        tvExtras = envelope.tvExtras,
        aiDraftReply = envelope.aiDraftReply,
        aiReflexPrompt = envelope.aiReflexPrompt,
        dismissId = envelope.dismissId,
        clearNotification = envelope.clearNotification,
    )

    fun buildRenderModel(notice: TvNotice): OverlayRenderModel =
        UnifiedOverlayRenderer.buildModel(toEnvelope(notice), maxActions = UnifiedOverlayRenderer.MAX_ACTION_BUTTONS)

    fun createWindowLayoutParams(context: Context, notice: TvNotice): WindowManager.LayoutParams {
        val model = buildRenderModel(notice).copy(interactive = notice.interactive)
        return UnifiedOverlayRenderer.createWindowLayoutParams(context, model)
    }
}
