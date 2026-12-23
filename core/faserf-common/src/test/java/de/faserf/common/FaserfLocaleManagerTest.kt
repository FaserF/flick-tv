// SPDX-License-Identifier: MIT
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FaserfLocaleManagerTest {
    @Test
    fun `explicit en overrides German system locale`() {
        val resolved = FaserfLocaleManager.resolveLocale("en", Locale.GERMANY)
        assertEquals("en", resolved.language)
    }

    @Test
    fun `explicit de overrides English system locale`() {
        val resolved = FaserfLocaleManager.resolveLocale("de", Locale.US)
        assertEquals("de", resolved.language)
    }

    @Test
    fun `system resolves German variants to de`() {
        for (loc in listOf(Locale.GERMAN, Locale.GERMANY, Locale("de", "AT"), Locale("de", "CH"))) {
            assertEquals("Expected de for $loc", "de", FaserfLocaleManager.resolveLocale("system", loc).language)
        }
    }

    @Test
    fun `system falls back to English for every non-German locale`() {
        for (loc in listOf(Locale.ENGLISH, Locale.US, Locale.FRENCH, Locale.JAPANESE, Locale("es", "ES"), Locale("it", "IT"))) {
            assertEquals("Expected en default for $loc", "en", FaserfLocaleManager.resolveLocale("system", loc).language)
        }
    }

    @Test
    fun `normalizeMode handles invalid and mixed-case inputs`() {
        assertEquals("en", FaserfLocaleManager.normalizeMode(" EN "))
        assertEquals("de", FaserfLocaleManager.normalizeMode("De"))
        assertEquals("system", FaserfLocaleManager.normalizeMode("fr"))
        assertEquals("system", FaserfLocaleManager.normalizeMode(null))
        assertEquals("system", FaserfLocaleManager.normalizeMode(""))
    }
}
