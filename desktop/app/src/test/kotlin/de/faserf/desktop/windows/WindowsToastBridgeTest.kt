// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowsToastBridgeTest {
    @After
    fun tearDown() {
        WindowsToastBridge.focusAssistOverrideForTest = null
        WindowsToastBridge.winRtSenderOverrideForTest = null
    }

    @Test
    fun `toast xml escapes special characters and includes reply and dismiss actions`() {
        val xml = WindowsToastBridge.buildToastXml(
            title = "Alex <Work> & Co",
            body = "Check \"this\" 'now'",
            notificationKey = "notif|123",
            hasInlineReply = true,
        )
        assertTrue(xml.contains("Alex &lt;Work&gt; &amp; Co"))
        assertTrue(xml.contains("Check &quot;this&quot; &apos;now&apos;"))
        assertTrue(xml.contains("faserf-app://notif/reply?key=notif%7C123"))
        assertTrue(xml.contains("faserf-app://notif/dismiss?key=notif%7C123"))
        assertTrue(xml.contains("""<input id="replyText" type="text""""))
    }

    @Test
    fun `shouldSuppress honors muted apps and focus assist`() {
        assertTrue(
            WindowsToastBridge.shouldSuppress(
                pkg = "com.example.noisy",
                mutedApps = setOf("COM.EXAMPLE.NOISY"),
                respectFocusAssist = false,
                isFocusAssistBusy = false,
            ),
        )
        assertTrue(
            WindowsToastBridge.shouldSuppress(
                pkg = "com.example.chat",
                mutedApps = emptySet(),
                respectFocusAssist = true,
                isFocusAssistBusy = true,
            ),
        )
        assertFalse(
            WindowsToastBridge.shouldSuppress(
                pkg = "com.example.chat",
                mutedApps = emptySet(),
                respectFocusAssist = false,
                isFocusAssistBusy = true,
            ),
        )
    }

    @Test
    fun `showToast falls back cleanly on non-windows and respects focus assist`() {
        WindowsToastBridge.focusAssistOverrideForTest = true
        var called = false
        val suppressed = WindowsToastBridge.showToast(
            title = "Ping",
            body = "Hidden",
            respectFocusAssist = true,
            fallbackTrayNotify = { _, _ -> called = true },
        )
        assertFalse(suppressed)
        assertFalse(called)

        WindowsToastBridge.focusAssistOverrideForTest = false
        WindowsToastBridge.winRtSenderOverrideForTest = { false }
        val shown = WindowsToastBridge.showToast(
            title = "Ping",
            body = "Visible",
            respectFocusAssist = true,
            fallbackTrayNotify = { _, _ -> called = true },
        )
        assertTrue(shown)
        assertTrue(called)
    }
}
