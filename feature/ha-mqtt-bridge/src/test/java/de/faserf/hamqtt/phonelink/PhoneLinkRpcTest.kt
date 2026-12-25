// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.phonelink

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PhoneLinkRpcTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `resolveSafeChild blocks directory traversal and accepts flat filenames`() {
        val root = tmp.newFolder("downloads").canonicalFile
        assertNotNull(PhoneLinkMediaAndFiles.resolveSafeChild(root, "photo.jpg"))
        assertNull(PhoneLinkMediaAndFiles.resolveSafeChild(root, "../secret.txt"))
        assertNull(PhoneLinkMediaAndFiles.resolveSafeChild(root, "sub/file.bin"))
        assertNull(PhoneLinkMediaAndFiles.resolveSafeChild(root, "..\\win.ini"))
        assertNull(PhoneLinkMediaAndFiles.resolveSafeChild(root, "   "))
    }

    @Test
    fun `event bus ring log records events without crashing`() {
        PhoneLinkEventBus.log("test_event", "sample entry")
        val logs = PhoneLinkEventBus.getLogs(10)
        assertFalse(logs.length() == 0)
    }

    @Test
    fun `normalizeHubUrl trims whitespace and trailing slashes`() {
        org.junit.Assert.assertEquals(
            "https://hub.example.invalid",
            PhoneLinkConfigStore.normalizeHubUrl("  https://hub.example.invalid///  "),
        )
        org.junit.Assert.assertEquals("", PhoneLinkConfigStore.normalizeHubUrl("   "))
    }
}
