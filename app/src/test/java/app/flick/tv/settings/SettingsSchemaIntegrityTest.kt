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

    @Test
    fun resolveDeepLinkedSettingsSectionMapsCanonicalAvailabilityIds() {
        val tvSections = listOf(
            SettingsSection(id = SettingsSchema.SECTION_LAUNCHER, title = "Launcher", groups = emptyList()),
            SettingsSection(id = de.faserf.common.FeatureAvailabilityResolver.SECTION_PRESETS, title = "Presets", groups = emptyList()),
            SettingsSection(id = de.faserf.common.FeatureAvailabilityResolver.SECTION_SERVERS, title = "Servers", groups = emptyList()),
            SettingsSection(id = SettingsSchema.SECTION_HERMES_VIRTUAL_APPS, title = "Hermes", groups = emptyList()),
            SettingsSection(id = SettingsSchema.SECTION_UPDATES_ABOUT, title = "Updates", groups = emptyList()),
        )
        org.junit.Assert.assertEquals(
            SettingsSchema.SECTION_HERMES_VIRTUAL_APPS,
            resolveDeepLinkedSettingsSection(de.faserf.common.FeatureAvailabilityResolver.SECTION_HERMES, tvSections, isTv = true)?.id,
        )
        org.junit.Assert.assertEquals(
            de.faserf.common.FeatureAvailabilityResolver.SECTION_PRESETS,
            resolveDeepLinkedSettingsSection(de.faserf.common.FeatureAvailabilityResolver.SECTION_PRESETS, tvSections, isTv = true)?.id,
        )
        org.junit.Assert.assertEquals(
            de.faserf.common.FeatureAvailabilityResolver.SECTION_SERVERS,
            resolveDeepLinkedSettingsSection(de.faserf.common.FeatureAvailabilityResolver.SECTION_SERVERS, tvSections, isTv = true)?.id,
        )
        org.junit.Assert.assertEquals(
            SettingsSchema.SECTION_UPDATES_ABOUT,
            resolveDeepLinkedSettingsSection(de.faserf.common.FeatureAvailabilityResolver.SECTION_UPDATES, tvSections, isTv = true)?.id,
        )

        val phoneSections = listOf(
            SettingsSection(id = SettingsSchema.SECTION_LAUNCHER, title = "Launcher", groups = emptyList()),
            SettingsSection(id = "phone_smarthome", title = "Smart Home", groups = emptyList()),
            SettingsSection(id = SettingsSchema.SECTION_MEDIA_HUB, title = "Media", groups = emptyList()),
        )
        org.junit.Assert.assertEquals(
            "phone_smarthome",
            resolveDeepLinkedSettingsSection(de.faserf.common.FeatureAvailabilityResolver.SECTION_SERVERS, phoneSections, isTv = false)?.id,
        )
        org.junit.Assert.assertEquals(
            SettingsSchema.SECTION_MEDIA_HUB,
            resolveDeepLinkedSettingsSection(de.faserf.common.FeatureAvailabilityResolver.SECTION_CINEMA, phoneSections, isTv = false)?.id,
        )
    }
}
