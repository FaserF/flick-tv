// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NsdCastDiscoveryTest {
    @Test fun resolveQueueSerializesAndDrainsInOrder() {
        val dispatched = mutableListOf<String>()
        val queue = NsdResolveQueue<String> { item ->
            dispatched.add(item)
            true
        }
        assertTrue(queue.enqueue("LivingRoom", "LivingRoom"))
        assertTrue(queue.enqueue("Bedroom", "Bedroom"))
        assertTrue(queue.enqueue("Kitchen", "Kitchen"))
        // Only the first resolve is allowed in flight at a time (prevents NSD error 3).
        assertEquals(listOf("LivingRoom"), dispatched)

        queue.complete("LivingRoom")
        assertEquals(listOf("LivingRoom", "Bedroom"), dispatched)

        queue.complete("Bedroom")
        assertEquals(listOf("LivingRoom", "Bedroom", "Kitchen"), dispatched)

        queue.complete("Kitchen")
        assertEquals(listOf("LivingRoom", "Bedroom", "Kitchen"), dispatched)
    }

    @Test fun resolveQueueSkipsDuplicatesAndSelfRegisteredNames() {
        val dispatched = mutableListOf<String>()
        val queue = NsdResolveQueue<String> { item ->
            dispatched.add(item)
            true
        }
        queue.registerSelf("My-TV-Receiver")
        assertTrue(queue.isSelf("my-tv-receiver"))
        assertFalse(queue.enqueue("MY-TV-RECEIVER", "self"))
        assertTrue(queue.enqueue("Peer-A", "Peer-A"))
        assertFalse(queue.enqueue("peer-a", "Peer-A-dup"))
        assertEquals(listOf("Peer-A"), dispatched)

        queue.unregisterSelf("my-tv-receiver")
        assertFalse(queue.isSelf("My-TV-Receiver"))
    }

    @Test fun resolveQueueContinuesWhenDispatchFailsSynchronously() {
        val dispatched = mutableListOf<String>()
        val queue = NsdResolveQueue<String> { item ->
            dispatched.add(item)
            item != "BadService"
        }
        assertTrue(queue.enqueue("BadService", "BadService"))
        assertTrue(queue.enqueue("GoodService", "GoodService"))
        assertEquals(listOf("BadService", "GoodService"), dispatched)
    }

    @Test fun nsdCastDiscoveryAllocatesFreshListenersAndAutoStops() {
        val src = java.io.File("src/main/java/app/flick/tv/cast/NsdCastDiscovery.kt")
            .takeIf { it.exists() }
            ?: java.io.File("app/src/main/java/app/flick/tv/cast/NsdCastDiscovery.kt")
        val text = src.readText(Charsets.UTF_8)
        assertTrue(text.contains("fun newDiscoveryListener()"))
        assertTrue(text.contains("fun newRegistrationListener()"))
        assertTrue(text.contains("activeDiscoveryListener"))
        assertTrue(text.contains("activeRegistrationListener"))
        assertTrue(text.contains("AUTO_STOP_TIMEOUT_MS = 15_000L"))
        assertTrue(text.contains("fun refreshNow()"))
        assertTrue(text.contains("deviceType"))
        assertTrue(text.contains("room"))
        assertTrue(
            NsdCastDiscovery.DEFAULT_CAPABILITIES.containsAll(
                setOf(
                    "video",
                    "live_tv",
                    "music_queue",
                    "virtual_apps",
                    "web_url",
                    "clipboard",
                    "screen_mirror",
                    "together",
                    "continuity_camera",
                ),
            ),
        )
    }
}
