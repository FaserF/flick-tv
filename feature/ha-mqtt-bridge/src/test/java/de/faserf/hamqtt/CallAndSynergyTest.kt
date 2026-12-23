// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CallAndSynergyTest {
    @Before
    fun setUp() {
        CallSynergyDetector.resetForTest()
    }

    @Test
    fun detectsWhatsAppRingingCallAndExtractsCaller() {
        val res = CallSynergyDetector.classifyNotification(
            packageName = "com.whatsapp",
            category = "call",
            hasFullScreenIntent = true,
            isOngoing = true,
            title = "Max Mustermann",
            text = "Incoming voice call",
            actionLabels = listOf("Decline", "Answer"),
        )
        assertNotNull(res)
        assertEquals("ringing", res!!.first)
        assertEquals("Max Mustermann", res.second)
        assertEquals(CallSource.WHATSAPP, CallSource.fromPackage("com.whatsapp"))
    }

    @Test
    fun detectsTelegramVoipCallWithoutCategoryCall() {
        val res = CallSynergyDetector.classifyNotification(
            packageName = "org.telegram.messenger",
            category = null,
            hasFullScreenIntent = true,
            isOngoing = true,
            title = "Eingehender Anruf",
            text = "Anna ruft an",
            actionLabels = listOf("Ablehnen", "Annehmen"),
        )
        assertNotNull(res)
        assertEquals("ringing", res!!.first)
        assertEquals("Anna", res.second)
        assertEquals(CallSource.TELEGRAM, CallSource.fromPackage("org.telegram.messenger"))
    }

    @Test
    fun rejectsRegularWhatsAppAndTelegramChatMessages() {
        val wa = CallSynergyDetector.classifyNotification(
            packageName = "com.whatsapp",
            category = "msg",
            hasFullScreenIntent = false,
            isOngoing = false,
            title = "Max",
            text = "Rufst du später an?",
            actionLabels = listOf("Reply", "Mark as read"),
        )
        val tg = CallSynergyDetector.classifyNotification(
            packageName = "org.telegram.messenger",
            category = "msg",
            hasFullScreenIntent = false,
            isOngoing = false,
            title = "Family Group",
            text = "Bin gleich da",
            actionLabels = listOf("Antworten"),
        )
        assertNull(wa)
        assertNull(tg)
    }

    @Test
    fun detectsActiveOngoingSignalCall() {
        val res = CallSynergyDetector.classifyNotification(
            packageName = "org.thoughtcrime.securesms",
            category = "call",
            hasFullScreenIntent = false,
            isOngoing = true,
            title = "Lukas",
            text = "Ongoing call · 01:12",
            actionLabels = listOf("Hang up"),
        )
        assertNotNull(res)
        assertEquals("active", res!!.first)
        assertEquals(CallSource.SIGNAL, CallSource.fromPackage("org.thoughtcrime.securesms"))
    }

    @Test
    fun telephonyDeduplicatesRingingAndEmitsEnded() {
        val emitted = mutableListOf<CallSynergyEvent>()
        CallSynergyDetector.onCallEvent = { emitted += it }

        val e1 = CallSynergyDetector.onTelephonyState("RINGING", "+4912345", nowMs = 1_000L)
        val e2 = CallSynergyDetector.onTelephonyState("RINGING", "+4912345", nowMs = 2_000L)
        val e3 = CallSynergyDetector.onTelephonyState("OFFHOOK", "+4912345", nowMs = 3_000L)
        val e4 = CallSynergyDetector.onTelephonyState("IDLE", "", nowMs = 8_000L)

        assertNotNull(e1)
        assertNull(e2)
        assertEquals("active", e3?.state)
        assertEquals("ended", e4?.state)
        assertEquals(listOf("ringing", "active", "ended"), emitted.map { it.state })
    }

    @Test
    fun autoResumePolicyResumesOnlyMusicNeverVideo() {
        val playingMusic = PreCallPlaybackSnapshot(true, SynergyRules.isMusicPlayback("com.spotify.music"), "Song", "com.spotify.music", "c1")
        val playingHub = PreCallPlaybackSnapshot(true, SynergyRules.isMusicPlayback("de.fabiseitz.launcher", isMediaHub = true), "Mix", "de.fabiseitz.launcher", "c2")
        val playingVideo = PreCallPlaybackSnapshot(true, SynergyRules.isMusicPlayback("org.jellyfin.androidtv"), "Movie", "org.jellyfin.androidtv", "c3")
        val pausedMusic = PreCallPlaybackSnapshot(false, true, "Paused Song", "com.spotify.music", "c4")
        val playingSmartTube = PreCallPlaybackSnapshot(true, SynergyRules.isMusicPlayback("com.teamsmart.videomanager.tv"), "Clip", "com.teamsmart.videomanager.tv", "c5")

        assertTrue(SynergyRules.shouldAutoResumeAfterCall(playingMusic))
        assertTrue(SynergyRules.shouldAutoResumeAfterCall(playingHub))
        assertFalse(SynergyRules.shouldAutoResumeAfterCall(playingVideo))
        assertFalse(SynergyRules.shouldAutoResumeAfterCall(pausedMusic))
        assertFalse(SynergyRules.shouldAutoResumeAfterCall(playingSmartTube))
        assertFalse(SynergyRules.shouldAutoResumeAfterCall(null))
    }

    @Test
    fun handoffExpiryAndPeerStateParsing() {
        val now = 100_000L
        val validJson = JSONObject()
            .put("source_device_id", "wz_tv")
            .put("source_name", "Wohnzimmer TV")
            .put("title", "Episode 4")
            .put("package", "org.jellyfin.androidtv")
            .put("position_ms", 42_000L)
            .put("expires_at_ms", now + 60_000L)
        val parsed = SynergyRules.parseHandoff(validJson)
        assertTrue(SynergyRules.isHandoffValid(parsed, now))
        assertFalse(SynergyRules.isHandoffValid(parsed, now + 60_000L))

        val peerJson = JSONObject()
            .put("device_id", "wz_tv")
            .put("device_name", "Wohnzimmer TV")
            .put("role", "tv")
            .put("input_focused", true)
            .put("input_hint", "Search films")
            .put("media_state", "playing")
            .put("media_title", "Dune")
        val peer = SynergyRules.parsePeerState(peerJson)
        assertNotNull(peer)
        assertTrue(peer!!.inputFocused)
        assertEquals("Search films", peer.inputHint)
    }
}
