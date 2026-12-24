package de.faserf.hermesjarvis

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ManifestFlavorIsolationTest {
    private val phoneLinkPermissions = listOf(
        "READ_SMS",
        "SEND_SMS",
        "RECEIVE_SMS",
        "READ_CALL_LOG",
        "READ_PHONE_STATE",
        "CALL_PHONE",
        "READ_MEDIA_IMAGES",
    )

    @Test
    fun `main manifest declares all-flavor Phone Link permissions and keeps telephony optional for TV`() {
        val mainManifest = File("src/main/AndroidManifest.xml")
        if (!mainManifest.exists()) return
        val xml = mainManifest.readText()
        for (perm in phoneLinkPermissions) {
            assertTrue("Main manifest must declare $perm for all flavors", xml.contains(perm))
        }
        assertTrue(
            "Telephony hardware feature must remain optional for Android TV compatibility",
            xml.contains("""android:name="android.hardware.telephony"""") &&
                xml.contains("""android:required="false""""),
        )
    }
}
