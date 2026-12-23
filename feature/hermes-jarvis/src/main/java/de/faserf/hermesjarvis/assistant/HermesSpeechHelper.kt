package de.faserf.hermesjarvis.assistant

import android.content.Intent
import android.speech.RecognizerIntent

/**
 * Low-latency STT/VAD configuration and safe TTS text chunking ported from Jarvis.
 */
object HermesSpeechHelper {
    const val COMPLETE_SILENCE_MS: Long = 600L
    const val POSSIBLY_COMPLETE_SILENCE_MS: Long = 600L
    const val MIN_SPEECH_LENGTH_MS: Long = 500L

    /** Live voice speaks only a short summary; the full answer stays visible as text. */
    const val MAX_SPOKEN_CHARS: Int = 320

    private val THINK_BLOCK = Regex("(?i)<think>[\\s\\S]*?</think>")
    private val THOUGHT_BLOCK = Regex("(?i)<thought>[\\s\\S]*?</thought>")
    private val CODE_FENCE_BLOCK = Regex("```[\\s\\S]*?```")
    private val CODE_FENCE_MARKER = Regex("```")
    private val INLINE_CODE = Regex("`([^`]*)`")
    private val MARKDOWN_LINK = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val MARKDOWN_SYMBOLS = Regex("[*#_>~•|§=\\[\\]{}()\"«»„“”/\\\\]")
    private val WORD_APOSTROPHE = Regex("(?<=\\p{L})['’](?=\\p{L})")
    private val STRAY_APOSTROPHE = Regex("['’‘`´]")
    private val PUNCTUATION_WORDS = Regex(
        "(?i)\\b(anf(?:ü|ue)hrungszeichen|gaensefuesschen|gänsefüßchen|quotation mark|quote|unquote|komma|punkt|doppelpunkt|ausrufezeichen|fragezeichen|semikolon|klammer auf|klammer zu|bindestrich|unterstrich)\\b"
    )
    private val MULTI_SPACE = Regex("\\s+")
    private val LEADING_PUNCT = Regex("^[.,!?:;\\-\\s]+")
    private val FIRST_CLAUSE = Regex("^([\\s\\S]{6,}?[,.!?:;…\\n]+)(\\s+|$)")
    private val NEXT_SENTENCE = Regex("^([\\s\\S]{14,}?[.!?…\\n]+)(\\s+|$)")

    /**
     * Applies low-latency silence timeout extras (600 ms complete / possibly-complete silence,
     * 500 ms minimum speech length) to an Android speech recognition [intent].
     */
    fun applyLowLatencyExtras(intent: Intent): Intent = intent
        .putExtra("android.speech.extras.SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS", COMPLETE_SILENCE_MS)
        .putExtra("android.speech.extras.SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS", POSSIBLY_COMPLETE_SILENCE_MS)
        .putExtra("android.speech.extras.SPEECH_INPUT_MINIMUM_LENGTH_MILLIS", MIN_SPEECH_LENGTH_MS)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, COMPLETE_SILENCE_MS)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, POSSIBLY_COMPLETE_SILENCE_MS)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, MIN_SPEECH_LENGTH_MS)

    /** Cleans LLM output for natural TTS playback without reading markdown or stray punctuation. */
    fun cleanSpeechText(text: String): String {
        val cleaned = text
            .replace(THINK_BLOCK, " ")
            .replace(THOUGHT_BLOCK, " ")
            .replace(CODE_FENCE_BLOCK, " ")
            .replace(INLINE_CODE, "$1")
            .replace(MARKDOWN_LINK, "$1")
            .replace(MARKDOWN_SYMBOLS, " ")
            // Keep contractions ("geht's"), drop stray apostrophes/backticks TTS reads literally.
            .replace(WORD_APOSTROPHE, "")
            .replace(STRAY_APOSTROPHE, " ")
            .replace(PUNCTUATION_WORDS, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
        return cleaned.replace(LEADING_PUNCT, "").trim()
    }

    /**
     * Returns the next complete, speakable chunk of a growing RAW stream starting at [rawIndex],
     * paired with the updated raw index. Works on raw text so cleaning cannot shift indices.
     * Returns null while inside an unclosed code fence or when no boundary is available yet.
     */
    fun nextSpeakableChunk(raw: String, rawIndex: Int, isFirst: Boolean): Pair<String, Int>? {
        if (rawIndex >= raw.length) return null
        val candidate = raw.substring(rawIndex)
        if (CODE_FENCE_MARKER.findAll(candidate).count() % 2 == 1) {
            val fenceStart = candidate.indexOf("```")
            if (fenceStart <= 0) return null
            return nextSpeakableChunk(raw.substring(0, rawIndex + fenceStart), rawIndex, isFirst)
        }
        val match = (if (isFirst) FIRST_CLAUSE else NEXT_SENTENCE).find(candidate) ?: return null
        val consumed = match.groupValues[1].length + match.groupValues[2].length
        return cleanSpeechText(match.groupValues[1]) to (rawIndex + consumed)
    }

    /** Trims [text] so total spoken length stays within [MAX_SPOKEN_CHARS]; empty when exhausted. */
    fun fitSpeechBudget(text: String, alreadySpoken: Int): String {
        val budget = MAX_SPOKEN_CHARS - alreadySpoken
        if (budget <= 0 || text.isBlank()) return ""
        if (text.length <= budget) return text
        val cut = text.substring(0, budget)
        val sentenceEnd = cut.lastIndexOfAny(charArrayOf('.', '!', '?', '…'))
        if (sentenceEnd >= 40) return cut.substring(0, sentenceEnd + 1)
        val lastSpace = cut.lastIndexOf(' ')
        return if (lastSpace > 0) cut.substring(0, lastSpace) + "…" else "$cut…"
    }

    /**
     * Suppresses duplicate late recognizer results for a query already in flight so playback
     * or an active request is not interrupted.
     */
    fun shouldIgnoreDuplicateResult(
        query: String,
        lastSubmittedQuery: String,
        isBusy: Boolean,
    ): Boolean {
        val trimmed = query.trim()
        val previous = lastSubmittedQuery.trim()
        if (!isBusy || trimmed.isBlank() || previous.isBlank()) return false
        return trimmed.startsWith(previous.take(12), ignoreCase = true)
    }
}
