// SPDX-License-Identifier: MIT
package de.faserf.feature.pixelai

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherAppFunctionsBridgeTest {
    private class FakeHost : LauncherAppFunctionHost {
        val calls = mutableListOf<String>()

        override suspend fun toggleHaEntity(entityId: String): Result<String> {
            calls += "toggle:$entityId"
            return Result.success("toggled:$entityId")
        }

        override suspend fun activateHaScene(sceneId: String): Result<String> {
            calls += "scene:$sceneId"
            return Result.success("activated:$sceneId")
        }

        override suspend fun executeRoutine(routineId: String): Result<String> {
            calls += "routine:$routineId"
            return Result.success("ran:$routineId")
        }

        override suspend fun mediaControl(action: String): Result<String> {
            calls += "media:$action"
            return Result.success("media:$action")
        }

        override suspend fun mediaSearch(query: String): Result<String> {
            calls += "search:$query"
            return Result.success("search:$query")
        }

        override suspend fun tvRemoteAction(action: String): Result<String> {
            calls += "tv:$action"
            return Result.success("tv:$action")
        }
    }

    @Test
    fun defaultFunctionsAndSpecsExposeCoreActions() {
        assertTrue(LauncherAppFunctionsBridge.defaultFunctions.size >= 5)
        assertTrue(
            LauncherAppFunctionsBridge.defaultFunctions.all {
                it.deepLinkUri.startsWith("faserf-app://") && it.id.isNotBlank()
            },
        )
        val ids = LauncherAppFunctionsBridge.defaultToolSpecs.map { it.id }.toSet()
        assertTrue("ha.toggle_entity" in ids)
        assertTrue("ha.activate_scene" in ids)
        assertTrue("routine.execute" in ids)
        assertTrue("media.control" in ids)
        assertTrue("media.search" in ids)
        assertTrue("tv.remote_action" in ids)
    }

    @Test
    fun capabilityManifestJsonIncludesNamespaceAndCapabilities() {
        val raw = FaserfLauncherAppFunctionService.manifestJson()
        val obj = JSONObject(raw)
        assertEquals("smarthome_launcher", obj.optString("namespace"))
        assertNotNull(obj.optJSONArray("capabilities"))
        assertTrue((obj.optJSONArray("capabilities")?.length() ?: 0) >= 6)
    }

    @Test
    fun bindHostDispatchesActionsAndRejectsMissingRequiredArgs() = runTest {
        val host = FakeHost()
        LauncherAppFunctionsBridge.bindHost(host)

        val toggleOk = LauncherAppFunctionsBridge.executeFunction(
            "ha.toggle_entity",
            """{"entity_id":"light.living_room"}""",
        )
        assertTrue(toggleOk.isSuccess)
        assertEquals("toggled:light.living_room", toggleOk.getOrNull())

        val toggleMissing = LauncherAppFunctionsBridge.executeFunction("ha.toggle_entity", "{}")
        assertTrue(toggleMissing.isFailure)

        val sceneOk = LauncherAppFunctionsBridge.executeFunction(
            "ha.activate_scene",
            """{"scene_id":"scene.movie"}""",
        )
        assertTrue(sceneOk.isSuccess)
        assertEquals("activated:scene.movie", sceneOk.getOrNull())

        val sceneMissing = LauncherAppFunctionsBridge.executeFunction("ha.activate_scene", "{}")
        assertTrue(sceneMissing.isFailure)

        val mediaOk = LauncherAppFunctionsBridge.executeFunction("media.control", "{}")
        assertTrue(mediaOk.isSuccess)
        assertEquals("media:play_pause", mediaOk.getOrNull())

        val searchOk = LauncherAppFunctionsBridge.executeFunction(
            "media.search",
            """{"query":"Jazz"}""",
        )
        assertTrue(searchOk.isSuccess)
        assertEquals("search:Jazz", searchOk.getOrNull())

        val tvOk = LauncherAppFunctionsBridge.executeFunction("tv.remote_action", "{}")
        assertTrue(tvOk.isSuccess)
        assertEquals("tv:open", tvOk.getOrNull())

        assertTrue("toggle:light.living_room" in host.calls)
        assertTrue("scene:scene.movie" in host.calls)
        assertTrue("media:play_pause" in host.calls)
        assertTrue("search:Jazz" in host.calls)
        assertTrue("tv:open" in host.calls)
    }

    @Test
    fun unknownFunctionFailsCleanly() = runTest {
        val result = FaserfLauncherAppFunctionService.executeFromSystem("does.not_exist", "{}")
        assertFalse(result.isSuccess)
    }
}
