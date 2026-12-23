package de.faserf.hermesjarvis.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesSpeechHelperTest {
    @Test
    fun cleanSpeechTextStripsThinkBlocksMarkdownAndStrayApostrophes() {
        val raw = "<think>internal reasoning</think> **Hallo!** ```kotlin\nval x = 1\n``` Wie geht's 'heute'?"
        val cleaned = HermesSpeechHelper.cleanSpeechText(raw)
        assertFalse(cleaned.contains("internal reasoning"))
        assertFalse(cleaned.contains("val x"))
        assertFalse(cleaned.contains("'"))
        assertTrue(cleaned.contains("gehts"))
        assertTrue(cleaned.contains("heute"))
    }

    @Test
    fun nextSpeakableChunkSplitsFirstClauseAndSkipsUnclosedCodeFence() {
        val raw = "Alles klar, ich schaue nach. Hier kommt die Antwort."
        val first = HermesSpeechHelper.nextSpeakableChunk(raw, 0, isFirst = true)
        assertNotNull(first)
        assertEquals("Alles klar,", first!!.first)

        val second = HermesSpeechHelper.nextSpeakableChunk(raw, first.second, isFirst = false)
        assertNotNull(second)
        assertEquals("ich schaue nach.", second!!.first)

        val unclosed = "```python\nprint(1)"
        assertNull(HermesSpeechHelper.nextSpeakableChunk(unclosed, 0, isFirst = true))
    }

    @Test
    fun fitSpeechBudgetRespectsMaxLength() {
        val longText = "Erster Satz ist hier fertig. " + "Mehr Text ".repeat(50)
        val trimmed = HermesSpeechHelper.fitSpeechBudget(longText, alreadySpoken = 0)
        assertTrue(trimmed.length <= HermesSpeechHelper.MAX_SPOKEN_CHARS + 1)
        assertEquals("", HermesSpeechHelper.fitSpeechBudget("Noch etwas", HermesSpeechHelper.MAX_SPOKEN_CHARS))
    }

    @Test
    fun shouldIgnoreDuplicateResultOnlyWhenBusyAndMatchingPrefix() {
        assertTrue(
            HermesSpeechHelper.shouldIgnoreDuplicateResult(
                query = "Schalte das Licht im Wohnzimmer ein",
                lastSubmittedQuery = "Schalte das Licht",
                isBusy = true,
            )
        )
        assertFalse(
            HermesSpeechHelper.shouldIgnoreDuplicateResult(
                query = "Schalte das Licht ein",
                lastSubmittedQuery = "Schalte das Licht",
                isBusy = false,
            )
        )
        assertFalse(
            HermesSpeechHelper.shouldIgnoreDuplicateResult(
                query = "Wie ist das Wetter",
                lastSubmittedQuery = "Schalte das Licht",
                isBusy = true,
            )
        )
    }
}
