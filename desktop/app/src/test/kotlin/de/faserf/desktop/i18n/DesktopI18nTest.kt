// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DesktopI18nTest {
    @Test
    fun `system resolves German OS locale to de and all others to en`() {
        assertEquals("de", DesktopI18n.resolveLocale("system", Locale.GERMANY).language)
        assertEquals("de", DesktopI18n.resolveLocale("system", Locale("de", "AT")).language)
        assertEquals("en", DesktopI18n.resolveLocale("system", Locale.US).language)
        assertEquals("en", DesktopI18n.resolveLocale("system", Locale.FRENCH).language)
        assertEquals("en", DesktopI18n.resolveLocale("system", Locale.JAPANESE).language)
    }

    @Test
    fun `explicit modes override system locale`() {
        assertEquals("en", DesktopI18n.resolveLocale("en", Locale.GERMANY).language)
        assertEquals("de", DesktopI18n.resolveLocale("de", Locale.US).language)
    }

    @Test
    fun `EN and DE XML bundles have identical keys and no blank values`() {
        val en = DesktopI18n.enStrings
        val de = DesktopI18n.deStrings
        assertTrue("EN strings must not be empty", en.isNotEmpty())
        assertEquals("EN and DE key sets must match", en.keys, de.keys)
        en.forEach { (k, v) -> assertTrue("Blank EN value for $k", v.isNotBlank()) }
        de.forEach { (k, v) -> assertTrue("Blank DE value for $k", v.isNotBlank()) }
    }

    @Test
    fun `bundle falls back to EN when key missing in DE`() {
        val bundle = DesktopStringBundle(
            locale = Locale.GERMAN,
            active = mapOf("a" to "Deutsch"),
            fallback = mapOf("a" to "English", "b" to "Fallback %1\$s"),
        )
        assertEquals("Deutsch", bundle.get("a"))
        assertEquals("Fallback OK", bundle.get("b", "OK"))
        assertEquals("missing_key", bundle.get("missing_key"))
    }
}
