package de.faserf.hermesjarvis.assistant

import android.content.Context
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Allows Smart Home Launcher to serve as Android's default Digital Assistant (`Hermes`).
 */
class HermesVoiceInteractionService : VoiceInteractionService()

class HermesVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = HermesVoiceSession(this)
}

private class HermesVoiceSession(context: Context) : VoiceInteractionSession(context) {
    override fun onCreateContentView(): View {
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xDD090A0D.toInt())
            setPadding(48, 36, 48, 36)
        }
        box.addView(
            TextView(context).apply {
                text = "Hermes Assistant Ready"
                textSize = 20f
                setTextColor(0xFFF8FAFC.toInt())
            },
        )
        return box
    }
}
