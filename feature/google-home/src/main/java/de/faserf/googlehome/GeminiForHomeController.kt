// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.googlehome

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import de.faserf.common.FaserfLogger
import de.faserf.pixelai.GeminiAppBridge
import de.faserf.pixelai.GeminiLaunchAction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GeminiControllerState(
    val isListening: Boolean = false,
    val lastTranscript: String = "",
    val lastResponseText: String = "",
    val pendingDraft: GoogleHomeAutomationDraft? = null,
    val homeBrief: HomeBriefSummary? = null,
    val matchedEvents: List<CameraEventEntry> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Coordinates Android `SpeechRecognizer` voice input, `GeminiAppBridge` handoffs
 * (VOICE / LIVE / CAMERA_LENS), and [GeminiForHomeEngine] command/automation execution.
 */
class GeminiForHomeController(
    private val driver: GoogleHomeDriver,
    private val engine: GeminiForHomeEngine = GeminiForHomeEngine(
        GeminiLlmClient(onWarn = { msg -> FaserfLogger.w("GeminiForHome", msg) }),
    ),
    private val llmConfigProvider: () -> GeminiLlmConfig = { GeminiLlmConfig() },
) {
    private val _state = MutableStateFlow(GeminiControllerState())
    val state: StateFlow<GeminiControllerState> = _state.asStateFlow()

    private var speechRecognizer: SpeechRecognizer? = null

    suspend fun submitPrompt(prompt: String, autoExecuteCommands: Boolean = true): GeminiHomeResponse {
        val structures = driver.structuresFlow.value
        val events = driver.cameraEventsFlow.value
        val response = engine.process(prompt, structures, events, llmConfigProvider())
        when (response) {
            is GeminiHomeResponse.Answer -> _state.value = _state.value.copy(
                lastTranscript = prompt,
                lastResponseText = response.text,
                matchedEvents = response.matchedEvents,
                pendingDraft = null,
                errorMessage = null,
            )
            is GeminiHomeResponse.Commands -> {
                var executed = 0
                if (autoExecuteCommands) {
                    response.commands.forEach { cmd ->
                        if (driver.executeCommand(cmd).success) executed++
                    }
                }
                val message = if (autoExecuteCommands) "${response.summary} ($executed/${response.commands.size} ok)" else response.summary
                _state.value = _state.value.copy(
                    lastTranscript = prompt,
                    lastResponseText = message,
                    pendingDraft = null,
                    errorMessage = null,
                )
            }
            is GeminiHomeResponse.AutomationDraftResult -> _state.value = _state.value.copy(
                lastTranscript = prompt,
                pendingDraft = response.draft,
                lastResponseText = "Draft ready: ${response.draft.name}",
                errorMessage = null,
            )
        }
        return response
    }

    suspend fun confirmPendingDraft(): Result<GoogleHomeAutomation> {
        val draft = _state.value.pendingDraft
            ?: return Result.failure(IllegalStateException("No pending automation draft"))
        return driver.createAutomation(draft).onSuccess { created ->
            _state.value = _state.value.copy(
                pendingDraft = null,
                lastResponseText = "Saved automation: ${created.name}",
                errorMessage = null,
            )
        }.onFailure { err ->
            FaserfLogger.w("GeminiForHome", "Failed to save automation draft", err)
            _state.value = _state.value.copy(errorMessage = err.message ?: "Save failed")
        }
    }

    fun dismissPendingDraft() {
        _state.value = _state.value.copy(pendingDraft = null)
    }

    fun refreshHomeBrief(locale: String = "en"): HomeBriefSummary {
        val brief = engine.buildHomeBrief(driver.structuresFlow.value, driver.cameraEventsFlow.value, locale)
        _state.value = _state.value.copy(homeBrief = brief)
        return brief
    }

    fun launchGeminiVoice(context: Context): Boolean = GeminiAppBridge.launch(context, GeminiLaunchAction.VOICE)

    fun launchGeminiLive(context: Context): Boolean = GeminiAppBridge.launch(context, GeminiLaunchAction.LIVE)

    fun launchGeminiCameraLens(context: Context): Boolean = GeminiAppBridge.launch(context, GeminiLaunchAction.CAMERA_LENS)

    fun sharePromptToGemini(context: Context, prompt: String): Boolean =
        GeminiAppBridge.launch(context, GeminiLaunchAction.TEXT_PROMPT, prompt)

    fun startVoiceRecognition(
        context: Context,
        languageTag: String = "de-DE",
        onTranscript: (String) -> Unit = {},
    ): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            FaserfLogger.w("GeminiForHome", "SpeechRecognizer unavailable; handing off to Gemini VOICE")
            return launchGeminiVoice(context)
        }
        return runCatching {
            stopVoiceRecognition()
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.value = _state.value.copy(isListening = true, errorMessage = null)
                }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() {
                    _state.value = _state.value.copy(isListening = false)
                }
                override fun onError(error: Int) {
                    FaserfLogger.d("GeminiForHome", "SpeechRecognizer error code=$error")
                    _state.value = _state.value.copy(isListening = false, errorMessage = "Voice input error ($error)")
                }
                override fun onResults(results: Bundle?) {
                    val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    _state.value = _state.value.copy(isListening = false, lastTranscript = best)
                    if (best.isNotBlank()) onTranscript(best)
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer = recognizer
            recognizer.startListening(intent)
            true
        }.getOrElse { err ->
            FaserfLogger.w("GeminiForHome", "Failed to start SpeechRecognizer", err)
            _state.value = _state.value.copy(isListening = false, errorMessage = err.message)
            false
        }
    }

    fun stopVoiceRecognition() {
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.destroy()
        }.onFailure { err ->
            FaserfLogger.d("GeminiForHome", "Ignored error releasing SpeechRecognizer: ${err.message}")
        }
        speechRecognizer = null
        _state.value = _state.value.copy(isListening = false)
    }
}
