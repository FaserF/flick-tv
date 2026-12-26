package de.faserf.pluginstore

import de.faserf.plugin.PluginOptionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BundledOfficialPluginsLoaderTest {

    private fun resolvePluginsDir(): File {
        val candidates = listOf(
            File(System.getProperty("user.dir") ?: ".", "../../plugins").canonicalFile,
            File(System.getProperty("user.dir") ?: ".", "../plugins").canonicalFile,
            File("plugins").canonicalFile,
        )
        return candidates.firstOrNull { it.isDirectory && File(it, "repository.json").isFile }
            ?: error("Could not locate plugins/repository.json from ${System.getProperty("user.dir")}")
    }

    @Test
    fun loadsAllOfficialPluginsWithAntigravitySchemaAndPluginJs() {
        val catalog = BundledOfficialPluginsLoader.loadFromDirectory(resolvePluginsDir())
        assertNotNull("BundledPluginCatalog must load cleanly", catalog)
        catalog!!

        assertTrue("Expected >= 58 official plugins, got ${catalog.officialPlugins.size}", catalog.officialPlugins.size >= 58)
        assertEquals(catalog.repositoryIndex.plugins.size, catalog.officialPlugins.size)

        val antigravity = catalog.officialPlugins.firstOrNull { it.manifest.slug == "antigravity" }
        assertNotNull("antigravity plugin must be present", antigravity)
        val defaultMode = antigravity!!.manifest.schema["default_mode"]
        assertNotNull("antigravity.schema.default_mode must parse", defaultMode)
        assertEquals(PluginOptionType.LIST, defaultMode!!.type)
        assertTrue(defaultMode.choices.contains("deep-sharded"))
        assertTrue(defaultMode.choices.contains("fswarm"))

        val relayFallback = antigravity.manifest.schema["relay_fallback"]
        assertNotNull("antigravity.schema.relay_fallback must parse", relayFallback)
        assertEquals(PluginOptionType.LIST, relayFallback!!.type)
        assertTrue(relayFallback.choices.contains("agx"))

        val jsPlugin = catalog.officialPlugins.firstOrNull { it.manifest.slug == "action-loop-assistant" }
        assertNotNull("action-loop-assistant plugin must be present", jsPlugin)
        assertFalse("plugin.js must be loaded for JS plugins", jsPlugin!!.pluginJs.isNullOrBlank())

        val bilingual = catalog.officialPlugins.filter { it.translationsEn != null && it.translationsDe != null }
        assertTrue("Expected bilingual EN/DE plugins", bilingual.isNotEmpty())
        assertTrue(
            "EN and DE translations must stay isolated per locale",
            bilingual.any { it.translationsEn!!.name != it.translationsDe!!.name || it.translationsEn!!.description != it.translationsDe!!.description },
        )
    }
}
