// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvInputCustomNameResolverTest {
    @Test
    fun returnsRawLabelWhenFeatureDisabled() {
        val resolved = TvInputCustomNameResolver.resolve(
            inputId = "com.vendor.tv/.HdmiInputService/HW1",
            rawLabel = "HDMI 1",
            enabled = false,
            json = """{"hdmi1":"Game Console"}""",
        )
        assertEquals("HDMI 1", resolved.primaryLabel)
        assertNull(resolved.portSubLabel)
    }

    @Test
    fun resolvesNormalizedPortAliasAndKeepsOriginalPortSubLabel() {
        val resolved = TvInputCustomNameResolver.resolve(
            inputId = "com.vendor.tv/.HdmiInputService/HW1",
            rawLabel = "HDMI 1",
            enabled = true,
            json = """{"hdmi1":"Game Console"}""",
        )
        assertEquals("Game Console", resolved.primaryLabel)
        assertEquals("HDMI 1", resolved.portSubLabel)
    }

    @Test
    fun withRenameUpdatesAndClearsEntriesCleanly() {
        val added = TvInputCustomNameResolver.withRename("{}", "HDMI 1", "Console")
        val resolved = TvInputCustomNameResolver.resolve("HW1", "HDMI 1", true, added)
        assertEquals("Console", resolved.primaryLabel)
        assertEquals("HDMI 1", resolved.portSubLabel)

        val cleared = TvInputCustomNameResolver.withRename(added, "hdmi_1", "")
        val afterClear = TvInputCustomNameResolver.resolve("HW1", "HDMI 1", true, cleared)
        assertEquals("HDMI 1", afterClear.primaryLabel)
        assertNull(afterClear.portSubLabel)
    }

    @Test
    fun exactInputIdOverridesPortAlias() {
        val json = """{"hdmi1":"Alias Name","HW_EXACT":"Exact Name"}"""
        val resolved = TvInputCustomNameResolver.resolve("HW_EXACT", "HDMI 1", true, json)
        assertEquals("Exact Name", resolved.primaryLabel)
        assertEquals("HDMI 1", resolved.portSubLabel)
    }
}
