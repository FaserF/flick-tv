// SPDX-License-Identifier: MIT
package de.faserf.integrations.paperless

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperlessClientTest {
    @Test
    fun uploadsMultipartDocumentAndReadsRecentList() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("\"task-uuid-123\""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"count": 42, "results": [{"id": 1, "title": "Invoice 2026", "created": "2026-12-23"}]}""",
            ),
        )
        server.start()
        try {
            val client = PaperlessClient({ server.url("/").toString() }, { "tok-123" })
            val up = client.uploadDocument("%PDF-1.4".toByteArray(), "inv.pdf", "application/pdf", "Invoice")
            assertTrue(up.isSuccess)
            val req1 = server.takeRequest()
            assertEquals("Token tok-123", req1.getHeader("Authorization"))
            assertEquals("/api/documents/post_document/", req1.path)

            val list = client.fetchRecentDocuments(pageSize = 3).getOrThrow()
            assertEquals(42, list.first)
            assertEquals("Invoice 2026", list.second.first().title)
        } finally {
            server.shutdown()
        }
    }
}
