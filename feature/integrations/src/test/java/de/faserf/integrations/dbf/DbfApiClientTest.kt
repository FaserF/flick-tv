// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DbfApiClientTest {
    @Test
    fun parsesDeparturesDelaysAndCancellations() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "departures": [
                    {
                      "train": "ICE 512",
                      "destination": "Berlin Hbf",
                      "platform": "14",
                      "scheduledDeparture": "18:22",
                      "scheduledArrival": "18:19",
                      "delayDeparture": 7,
                      "delayArrival": 5,
                      "isCancelled": 0,
                      "messages": [{"text": "Delayed arrival"}]
                    },
                    {
                      "train": "S 1",
                      "destination": "Airport",
                      "platform": "2",
                      "scheduledDeparture": "18:25",
                      "isCancelled": 1
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        server.start()
        try {
            val client = DbfApiClient(baseUrlProvider = { server.url("/").toString() })
            val res = client.fetchDepartures("Munich Hbf", limit = 5)
            assertTrue(res.isSuccess)
            val board = res.getOrThrow()
            assertEquals(2, board.departures.size)
            assertEquals(7, board.departures[0].effectiveDelayMinutes)
            assertTrue(board.departures[1].isCancelled)
            assertNotNull(board.nextAlertDeparture(minDelayMinutes = 5))
        } finally {
            server.shutdown()
        }
    }
}
