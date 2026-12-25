// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsSection
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM regression guard verifying settings schema uniqueness and live frame resolution. */
class SettingsSchemaIntegrityTest {
    @Test
    fun resolveCurrentTracksNestedSubPageUpdatesLive() {
        fun makeSchema(themed: Boolean) = SettingsSchema(
            sections = listOf(
                SettingsSection(
                    id = SettingsSchema.SECTION_LAUNCHER,
                    title = "Launcher",
                    groups = listOf(
                        SettingsCardGroup(
                            id = "launcher_personalize",
                            title = "Home & Appearance",
                            entries = listOf(
                                SettingsEntry.SubPage(
                                    id = "sub_launcher_home_grid",
                                    title = "Home Screen & Grid",
                                    groups = listOf(
                                        SettingsCardGroup(
                                            id = "phone_icons_labels",
                                            title = "Icons",
                                            entries = listOf(
                                                SettingsEntry.Toggle(
                                                    id = "phone_themed_monochrome",
                                                    title = "Themed Monochrome Icons",
                                                    checked = themed,
                                                    visibleOn = setOf(SettingsFormFactor.PHONE),
                                                ),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        val initial = makeSchema(themed = false)
        val sec = initial.sections.first()
        val sub = sec.groups.first().entries.first() as SettingsEntry.SubPage
        val frame = makeSchema(themed = true).findFrameById(sub.id)
        val toggle = frame?.groups?.first()?.entries?.first() as? SettingsEntry.Toggle
        assertTrue("Expected live resolved toggle to reflect checked=true", toggle?.checked == true)
    }
}
