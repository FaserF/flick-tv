// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.phonelink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import de.faserf.desktop.state.DesktopHubApiClient
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient

class DesktopPhoneLinkTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `clipboard sync suppresses duplicate SHA-256 loops`() {
        val sent = mutableListOf<String>()
        val sync = DesktopClipboardSync(onLocalTextChanged = { sent.add(it) })
        try {
            assertTrue(sync.checkTextCandidate("hello world"))
            assertFalse(sync.checkTextCandidate("hello world"))
            assertEquals(listOf("hello world"), sent)
            sync.applyRemoteText("from phone")
            assertFalse(sync.checkTextCandidate("from phone"))
            assertEquals(listOf("hello world"), sent)
        } finally {
            sync.close()
        }
    }

    @Test
    fun `hub api client returns offline fallback when unconfigured`() = runTest {
        val client = DesktopHubApiClient(
            http = OkHttpClient(),
            baseUrlProvider = { "" },
            tokenProvider = { "" },
            cacheDir = tmp.newFolder("hub-cache").toPath(),
        )
        val res = client.getJson("/api/finance/overview")
        assertFalse(res.optBoolean("ok"))
        assertTrue(res.optBoolean("offline"))
    }
}
