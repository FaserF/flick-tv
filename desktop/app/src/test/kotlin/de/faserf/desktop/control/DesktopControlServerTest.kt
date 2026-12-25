// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.control

import de.faserf.control.ControlDispatcher
import de.faserf.control.ControlRequest
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.DesktopSettingsStore
import org.json.JSONObject
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopControlServerTest {
    private lateinit var tempDir: java.nio.file.Path
    private lateinit var controller: DesktopAppController
    private lateinit var target: DesktopControlTarget
    private lateinit var dispatcher: ControlDispatcher

    @BeforeTest
    fun setUp() {
        tempDir = Files.createTempDirectory("shl-control-test-")
        DesktopCache.dataDirOverride = tempDir
        controller = DesktopAppController(settingsStore = DesktopSettingsStore(tempDir))
        target = DesktopControlTarget(controller, appVersion = "0.5.0")
        dispatcher = ControlDispatcher(target)
        DesktopLogBuffer.clear()
    }

    @AfterTest
    fun tearDown() {
        controller.close()
        DesktopCache.dataDirOverride = null
        tempDir.toFile().deleteRecursively()
    }

    @Test
    fun envFlagControlsEnablement() {
        assertFalse(DesktopControlServer.isEnabledByEnv(LauncherWindowsSupport.CONTROL_ENV_ENABLE) { null })
        assertFalse(DesktopControlServer.isEnabledByEnv(LauncherWindowsSupport.CONTROL_ENV_ENABLE) { "0" })
        assertTrue(DesktopControlServer.isEnabledByEnv(LauncherWindowsSupport.CONTROL_ENV_ENABLE) { "1" })
        assertTrue(DesktopControlServer.isEnabledByEnv(LauncherWindowsSupport.CONTROL_ENV_ENABLE) { "true" })
    }

    @Test
    fun serverRequiresBearerTokenAndCleansDescriptorOnClose() {
        val server = DesktopControlServer(dataDir = tempDir, requestedPort = 0, handler = dispatcher::dispatchRaw)
        val port = server.start()
        try {
            assertTrue(port in 1..65535)
            assertTrue(Files.isRegularFile(server.controlFile))
            val descriptor = JSONObject(Files.readString(server.controlFile, StandardCharsets.UTF_8))
            assertEquals("127.0.0.1", descriptor.getString("host"))
            assertEquals(port, descriptor.getInt("port"))
            assertEquals("http://127.0.0.1:$port/control", descriptor.getString("url"))
            val token = descriptor.getString("token")
            assertTrue(token.length >= 32)

            val http = HttpClient.newHttpClient()
            val reqNoAuth = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:$port/control"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"id":"1","cmd":"ping","args":{}}"""))
                .build()
            val resNoAuth = http.send(reqNoAuth, HttpResponse.BodyHandlers.ofString())
            assertEquals(401, resNoAuth.statusCode())

            val reqAuth = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:$port/control"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer $token")
                .POST(HttpRequest.BodyPublishers.ofString("""{"id":"2","cmd":"ping","args":{}}"""))
                .build()
            val resAuth = http.send(reqAuth, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, resAuth.statusCode())
            val body = JSONObject(resAuth.body())
            assertTrue(body.getBoolean("ok"))
            assertEquals("2", body.getString("id"))
        } finally {
            server.close()
        }
        assertFalse(Files.exists(server.controlFile))
    }

    @Test
    fun allRoutesSettingsAndCoreActionsAreDispatched() {
        val manifest = target.registry.manifestJson()
        val routeIds = (0 until manifest.getJSONArray("routes").length())
            .map { manifest.getJSONArray("routes").getJSONObject(it).getString("id") }
        assertEquals(DesktopRoute.entries.map { it.name }.toSet(), routeIds.toSet())

        for (route in DesktopRoute.entries) {
            val nav = dispatcher.dispatch(
                ControlRequest("n-${route.name}", "navigate", JSONObject().put("route", route.name)),
            )
            assertTrue(nav.ok, "navigate failed for ${route.name}: ${nav.error}")
            assertEquals(route, controller.state.value.route)
        }

        val setRes = dispatcher.dispatch(
            ControlRequest("s1", "settings.set", JSONObject().put("key", "language").put("value", "de")),
        )
        assertTrue(setRes.ok)
        assertEquals("de", controller.state.value.preferences.language)

        val getRes = dispatcher.dispatch(
            ControlRequest("s2", "settings.get", JSONObject().put("key", "language")),
        )
        assertTrue(getRes.ok)
        assertEquals("de", (getRes.data as JSONObject).getString("value"))

        val resetRes = dispatcher.dispatch(
            ControlRequest("s3", "settings.reset", JSONObject().put("key", "language")),
        )
        assertTrue(resetRes.ok)
        assertEquals("system", controller.state.value.preferences.language)

        val tvToggle = dispatcher.dispatch(
            ControlRequest("a1", "action", JSONObject().put("id", "tvMode.toggle")),
        )
        assertTrue(tvToggle.ok)
        assertTrue(controller.state.value.preferences.forceTvMode)

        DesktopLogBuffer.record("I", "Test", "hello-log")
        val logsRes = dispatcher.dispatch(
            ControlRequest("l1", "logs", JSONObject().put("tail", 10).put("level", "I")),
        )
        assertTrue(logsRes.ok)
        assertTrue((logsRes.data as JSONObject).getJSONArray("entries").length() >= 1)
    }
}
