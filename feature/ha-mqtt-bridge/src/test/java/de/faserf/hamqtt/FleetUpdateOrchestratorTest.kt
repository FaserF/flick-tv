// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FleetUpdateOrchestratorTest {
    @Test
    fun specLoopContainmentContinuesAfterUnexpectedFailure() {
        val ids = listOf("launcher", "eden", "antigravity", "smarttube")
        val succeeded = mutableListOf<String>()
        val errors = mutableListOf<String>()

        for (id in ids) {
            runCatching {
                if (id == "launcher") error("closed")
                succeeded.add(id)
            }.onFailure { err ->
                errors.add("$id:${err.message}")
            }
        }

        assertEquals(listOf("eden", "antigravity", "smarttube"), succeeded)
        assertTrue(errors.contains("launcher:closed"))
    }
}
