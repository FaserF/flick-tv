// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis.assistant

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.hermesjarvis.HermesIntelligenceClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

/**
 * Allows Smart Home Launcher to serve as Android's default Digital Assistant (`Hermes`).
 * Provides a live voice overlay wired to Android SpeechRecognizer, TextToSpeech,
 * [HermesSpeechHelper], [HermesIntelligenceClient], and Assist screen context.
 */
class HermesVoiceInteractionService : VoiceInteractionService()

class HermesVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = HermesVoiceSession(this)
}

private class HermesVoiceSession(context: Context) : VoiceInteractionSession(context), TextToSpeech.OnInitListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var isBusy = false
    private var lastSubmittedQuery = ""
    private var assistSummary = ""

    private var statusView: TextView? = null
    private var transcriptView: TextView? = null
    private var replyView: TextView? = null
    private var contextBadgeView: TextView? = null
    private var micButton: Button? = null

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(context, this)
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            val loc = Locale.getDefault()
            tts?.language = if (loc.language.equals("de", ignoreCase = true)) Locale.GERMAN else Locale.ENGLISH
        }
    }

    override fun onCreateContentView(): View {
        val dp = { v: Int -> (v * context.resources.displayMetrics.density).toInt() }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(Color.argb(136, 2, 6, 23))
            setPadding(dp(16), dp(24), dp(16), dp(28))
            setOnClickListener { hide() }
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(242, 15, 23, 42))
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.argb(72, 125, 211, 252))
            }
            setPadding(dp(20), dp(18), dp(20), dp(18))
            isClickable = true
        }
        val badge = TextView(context).apply {
            text = "HERMES ASSISTANT"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#7DD3FC"))
        }
        val ctxView = TextView(context).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            visibility = View.GONE
            setPadding(0, dp(2), 0, dp(6))
        }.also { contextBadgeView = it }

        val status = TextView(context).apply {
            text = if (Locale.getDefault().language == "de") "Ich höre zu…" else "Listening…"
            textSize = 13f
            setTextColor(Color.parseColor("#BAE6FD"))
            setPadding(0, dp(6), 0, dp(2))
        }.also { statusView = it }

        val transcript = TextView(context).apply {
            text = ""
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(8))
        }.also { transcriptView = it }

        val reply = TextView(context).apply {
            text = ""
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            maxLines = 8
            setPadding(0, dp(2), 0, dp(12))
        }.also { replyView = it }

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val listenBtn = Button(context).apply {
            text = if (Locale.getDefault().language == "de") "Sprechen" else "Speak"
            setTextColor(Color.parseColor("#082F49"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#7DD3FC"))
                cornerRadius = dp(999).toFloat()
            }
            setPadding(dp(18), dp(8), dp(18), dp(8))
            setOnClickListener { startListening() }
        }.also { micButton = it }

        val closeBtn = Button(context).apply {
            text = if (Locale.getDefault().language == "de") "Schließen" else "Close"
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.argb(46, 255, 255, 255))
                cornerRadius = dp(999).toFloat()
            }
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener { hide() }
        }

        actions.addView(closeBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(8) })
        actions.addView(listenBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))

        card.addView(badge)
        card.addView(ctxView)
        card.addView(status)
        card.addView(transcript)
        card.addView(reply)
        card.addView(actions)
        root.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return root
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val prompt = args?.getString("prompt")?.trim().orEmpty()
        if (prompt.isNotBlank()) {
            submitQuery(prompt)
        } else {
            startListening()
        }
    }

    override fun onHandleAssist(
        data: Bundle?,
        structure: AssistStructure?,
        content: AssistContent?,
    ) {
        super.onHandleAssist(data, structure, content)
        val pkg = structure?.activityComponent?.packageName.orEmpty()
        val uri = content?.webUri?.toString().orEmpty()
        val title = content?.intent?.getStringExtra(Intent.EXTRA_TITLE).orEmpty()
        assistSummary = listOf(title, uri, pkg.substringAfterLast('.')).filter { it.isNotBlank() }.joinToString(" · ").take(120)
        if (assistSummary.isNotBlank()) {
            contextBadgeView?.apply {
                text = "Context: $assistSummary"
                visibility = View.VISIBLE
            }
        }
    }

    private fun startListening() {
        val isDe = Locale.getDefault().language.equals("de", ignoreCase = true)
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            statusView?.text = if (isDe) "Spracherkennung nicht verfügbar" else "Speech recognition unavailable"
            return
        }
        tts?.stop()
        runCatching { recognizer?.destroy() }
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                statusView?.text = if (isDe) "Ich höre zu…" else "Listening…"
                micButton?.isEnabled = false
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                statusView?.text = if (isDe) "Verarbeite…" else "Processing…"
            }

            override fun onError(error: Int) {
                micButton?.isEnabled = true
                statusView?.text = if (isDe) "Tippe auf Sprechen ($error)" else "Tap Speak to retry ($error)"
            }

            override fun onResults(results: Bundle?) {
                micButton?.isEnabled = true
                val query = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (query.isNotBlank()) submitQuery(query)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                if (partial.isNotBlank()) transcriptView?.text = partial
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = HermesSpeechHelper.applyLowLatencyExtras(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, if (isDe) "de-DE" else "en-US")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            },
        )
        runCatching { sr.startListening(intent) }.onFailure {
            FaserfLogger.w("HermesVoice", "Failed starting recognizer", it)
            micButton?.isEnabled = true
            statusView?.text = if (isDe) "Mikrofon-Fehler" else "Microphone error"
        }
    }

    private fun submitQuery(rawQuery: String) {
        if (HermesSpeechHelper.shouldIgnoreDuplicateResult(rawQuery, lastSubmittedQuery, isBusy)) return
        isBusy = true
        lastSubmittedQuery = rawQuery
        transcriptView?.text = rawQuery
        val isDe = Locale.getDefault().language.equals("de", ignoreCase = true)
        statusView?.text = if (isDe) "Hermes denkt nach…" else "Hermes is thinking…"

        scope.launch {
            val answer = runCatching {
                withContext(Dispatchers.IO) {
                    val cfg = EcosystemConfigStore.get(context).current
                    val q = rawQuery.lowercase(Locale.ROOT)
                    val insight = when {
                        listOf("light", "licht", "lamp", "lampe", "ambi").any { q.contains(it) } ->
                            HermesIntelligenceClient.fetchLightsInsight(cfg, ambilightEnabled = false)
                        listOf("movie", "film", "cinema", "kino", "watch", "serie").any { q.contains(it) } ->
                            HermesIntelligenceClient.fetchMovieInsight(cfg)
                        else -> HermesIntelligenceClient.fetchAutoBriefing(cfg, JSONObject(), ambilightEnabled = false)
                    }
                    buildString {
                        append(insight.title)
                        if (insight.body.isNotBlank()) {
                            append("\n")
                            append(insight.body.take(420))
                        }
                        if (assistSummary.isNotBlank()) {
                            append("\n(")
                            append(assistSummary)
                            append(")")
                        }
                    }
                }
            }.getOrElse { err ->
                FaserfLogger.w("HermesVoice", "Assistant query failed", err)
                if (isDe) "Verbindung zu Hermes fehlgeschlagen." else "Could not reach Hermes right now."
            }
            isBusy = false
            statusView?.text = "Hermes"
            replyView?.text = answer
            speakReply(answer)
        }
    }

    private fun speakReply(rawText: String) {
        if (!ttsReady) return
        val cleaned = HermesSpeechHelper.cleanSpeechText(rawText)
        val spoken = HermesSpeechHelper.fitSpeechBudget(cleaned, alreadySpoken = 0)
        if (spoken.isNotBlank()) {
            tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, "hermes_voice_reply")
        }
    }

    override fun onHide() {
        runCatching { recognizer?.stopListening() }
        tts?.stop()
        super.onHide()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { recognizer?.destroy() }
        recognizer = null
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        super.onDestroy()
    }
}
