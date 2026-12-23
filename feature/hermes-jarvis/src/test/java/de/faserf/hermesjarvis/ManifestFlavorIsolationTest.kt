package de.faserf.hermesjarvis

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class ManifestFlavorIsolationTest {
    private val restricted = listOf("READ_SMS", "RECEIVE_SMS", "READ_CALL_LOG", "READ_PHONE_STATE")

    @Test
    fun `standard main manifest contains zero restricted telephony or SMS permissions`() {
        val mainManifest = File("src/main/AndroidManifest.xml")
        if (!mainManifest.exists()) return
        val xml = mainManifest.readText()
        for (perm in restricted) {
            assertFalse("Main manifest must not declare $perm", xml.contains(perm))
        }
    }
}
