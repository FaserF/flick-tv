// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.ui.DesktopMessagingLauncher
import de.faserf.messaginghub.core.ChatMessage
import de.faserf.messaginghub.core.ConversationThread
import de.faserf.messaginghub.core.MessagingSource
import de.faserf.messaginghub.core.MessengerApp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class DesktopMessagingTest {
    private val waThread = ConversationThread(
        threadId = "wa_1",
        app = MessengerApp.WHATSAPP,
        packageName = "com.whatsapp",
        title = "Alice",
        sender = "Alice",
        phoneE164 = "+49 170 5551234",
        messages = listOf(ChatMessage("m1", "Alice", "Call me?", 1_000L)),
        hasInlineReply = true,
        source = MessagingSource.RELAY,
    )

    private val tgThread = ConversationThread(
        threadId = "tg_1",
        app = MessengerApp.TELEGRAM,
        packageName = "org.telegram.messenger",
        title = "Bob",
        sender = "Bob",
        telegramUsername = "bob_dev",
        messages = listOf(ChatMessage("m2", "Bob", "Check CI", 2_000L)),
        hasInlineReply = true,
        source = MessagingSource.RELAY,
    )

    @Test
    fun buildLinksPrefersDesktopNativeThenWebFallback() {
        val waLinks = DesktopMessagingLauncher.buildLinks(waThread, "On my way")
        assertEquals(2, waLinks.size)
        assertTrue(waLinks[0].startsWith("whatsapp://send?phone=491705551234"))
        assertTrue(waLinks[1].startsWith("https://wa.me/491705551234"))

        val tgLinks = DesktopMessagingLauncher.buildLinks(tgThread, "Done")
        assertEquals(2, tgLinks.size)
        assertTrue(tgLinks[0].startsWith("tg://resolve?domain=bob_dev"))
        assertTrue(tgLinks[1].startsWith("https://t.me/bob_dev"))
    }

    @Test
    fun openFirstSupportedFallsBackWhenNativeSchemeFails() {
        val attempted = mutableListOf<String>()
        val opened = DesktopMessagingLauncher.openFirstSupported(
            thread = tgThread,
            draftText = "Hi",
            uriOpener = { uri: URI ->
                attempted += uri.toString()
                uri.scheme == "https"
            },
        )
        assertNotNull(opened)
        assertTrue(opened!!.startsWith("https://t.me/bob_dev"))
        assertEquals(2, attempted.size)

        val none = DesktopMessagingLauncher.openFirstSupported(
            thread = waThread,
            uriOpener = { false },
        )
        assertNull(none)
    }
}
