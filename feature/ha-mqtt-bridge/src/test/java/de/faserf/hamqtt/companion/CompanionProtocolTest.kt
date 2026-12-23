package de.faserf.hamqtt.companion

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CompanionProtocolTest {
    @Test
    fun webSocketAcceptMatchesRfc6455Vector() {
        val accept = TvCompanionServer.computeWebSocketAccept("dGhlIHNhbXBsZSBub25jZQ==")
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", accept)
    }

    @Test
    fun debloatCatalogProtectsCorePackages() {
        assertFalse(TvDebloatCatalog.isSafeToDisable("android"))
        assertFalse(TvDebloatCatalog.isSafeToDisable("com.android.systemui"))
        assertFalse(TvDebloatCatalog.isSafeToDisable("de.fabiseitz.launcher"))
        assertFalse(TvDebloatCatalog.isSafeToDisable("com.unknown.random"))
        assertTrue(TvDebloatCatalog.isSafeToDisable("com.tcl.bi"))
        assertTrue(TvDebloatCatalog.isSafeToDisable("com.google.android.play.games"))
    }

    @Test
    fun authStoreHashingAndConstantTimeCompare() {
        val h1 = CompanionAuthStore.sha256Hex("secret-token")
        val h2 = CompanionAuthStore.sha256Hex("secret-token")
        val h3 = CompanionAuthStore.sha256Hex("other-token")
        assertEquals(64, h1.length)
        assertTrue(CompanionAuthStore.constantTimeEquals(h1, h2))
        assertFalse(CompanionAuthStore.constantTimeEquals(h1, h3))
    }

    @Test
    fun safetyRule1BlocksSystemUninstallAndRoutesSafeDebloatToDisable() {
        val sysRefused = CompanionSafetyRules.evaluateUninstall(
            packageName = "com.vendor.core",
            isProtected = false,
            isSystemApp = true,
            isSafeDebloatCandidate = false,
        )
        assertTrue(sysRefused is UninstallDecision.Refuse)

        val sysDebloat = CompanionSafetyRules.evaluateUninstall(
            packageName = "com.tcl.bi",
            isProtected = false,
            isSystemApp = true,
            isSafeDebloatCandidate = true,
        )
        assertTrue(sysDebloat is UninstallDecision.RouteToDisable)

        val protectedRefused = CompanionSafetyRules.evaluateUninstall(
            packageName = "de.fabiseitz.launcher",
            isProtected = true,
            isSystemApp = false,
            isSafeDebloatCandidate = false,
        )
        assertTrue(protectedRefused is UninstallDecision.Refuse)

        val userAllowed = CompanionSafetyRules.evaluateUninstall(
            packageName = "com.example.usergame",
            isProtected = false,
            isSystemApp = false,
            isSafeDebloatCandidate = false,
        )
        assertEquals(UninstallDecision.AllowUserUninstall, userAllowed)
    }

    @Test
    fun pngHeaderValidationAndAppStatsParsing() {
        val validPng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
        assertTrue(TvCompanionExtendedActions.isValidPng(validPng))
        assertFalse(TvCompanionExtendedActions.isValidPng(byteArrayOf(1, 2, 3)))

        val ps = """
            PID   RSS   PCPU NAME
            120   51200 1.5  com.netflix.ninja
            121   10240 0.5  com.netflix.ninja:push
            122   20480 2.0  org.jellyfin.androidtv
        """.trimIndent()
        val net = "wlan0: 1000 10 0 0 0 0 0 0 500 5 0 0 0 0 0 0"
        val stats = TvCompanionExtendedActions.parseAppStats(ps, net)
        assertEquals(2, stats.length())
        assertEquals("com.netflix.ninja", stats.getJSONObject(0).getString("package"))
        assertEquals(60.0, stats.getJSONObject(0).getDouble("ram_mb"), 0.1)
        assertEquals(2.0, stats.getJSONObject(0).getDouble("cpu_percent"), 0.1)
        assertEquals(1500L, stats.getJSONObject(0).getLong("device_net_bytes"))
    }

    @Test
    fun castFrameHubDecodesFramedAndShortBinaryPackets() {
        val payload = byteArrayOf(0x00, 0x00, 0x01, 0x65)
        val framed = ByteBuffer.allocate(13 + payload.size).order(ByteOrder.BIG_ENDIAN).apply {
            put((0x01 or 0x04).toByte()) // video + keyframe
            putLong(123456L)
            putInt(payload.size)
            put(payload)
        }.array()
        val decodedFramed = CastFrameHub.decodeBinaryFrame(framed)
        assertNotNull(decodedFramed)
        assertFalse(decodedFramed!!.isAudio)
        assertTrue(decodedFramed.isKeyFrame)
        assertEquals(123456L, decodedFramed.timestampUs)
        assertEquals(payload.size, decodedFramed.payload.size)

        val shortAudio = byteArrayOf(0x02, 0x00, 0x11, 0x22)
        val decodedAudio = CastFrameHub.decodeBinaryFrame(shortAudio)
        assertNotNull(decodedAudio)
        assertTrue(decodedAudio!!.isAudio)
        assertFalse(decodedAudio.isKeyFrame)
        assertEquals(2, decodedAudio.payload.size)
    }

    @Test
    fun enrichAccessDevicesAddsSha256Fingerprint() {
        val raw = JSONArray().put(
            JSONObject()
                .put("id", "dev1")
                .put("name", "Pixel")
                .put("ip", "127.0.0.1")
                .put("paired_at", 1000L)
                .put("last_seen", 2000L),
        )
        val enriched = TvCompanionExtendedActions.enrichAccessDevices(raw, nowMs = 5000L)
        val item = enriched.getJSONObject(0)
        assertTrue(item.getString("fingerprint_sha256").contains(":"))
        assertEquals(95, item.getString("fingerprint_sha256").length)
        assertTrue(item.getBoolean("active"))
    }
}
