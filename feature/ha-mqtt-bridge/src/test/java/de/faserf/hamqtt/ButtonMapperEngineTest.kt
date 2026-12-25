// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ButtonMapperEngineTest {
    private val tvCtx = ButtonEvalContext(foregroundPackage = "de.fabiseitz.launcher", isTv = true)

    @Test
    fun disabledByDefaultDoesNotMatch() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = false, rules = ButtonMapperPresets.tclSmartTvProRules())
        assertNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 1_000L, tvCtx))
    }

    @Test
    fun tclOemInterceptAndBypassWork() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = true, rules = ButtonMapperPresets.tclSmartTvProRules())

        val guardMatch = engine.onWindowPackageChanged(cfg, "com.tcl.guard", 1_000L, tvCtx)
        assertNotNull(guardMatch)
        assertEquals(listOf("virtual:cinema"), guardMatch?.action?.launchTargets)

        // Debounced within 900ms
        assertNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 1_500L, tvCtx))

        // Explicit bypass allows package through
        engine.allowPackageTemporarily("com.tcl.guard", nowMs = 3_000L, durationMs = 5_000L)
        assertNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 4_000L, tvCtx))
        assertNotNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 9_000L, tvCtx))
    }

    @Test
    fun fallbackChainResolvesMorpheThenOfficialThenCinema() {
        val chain = listOf("package:com.netflix.ninja.clone", "package:com.netflix.ninja", "virtual:cinema")
        assertEquals(
            "package:com.netflix.ninja.clone",
            ButtonMapperEngine.resolveLaunchTarget(chain) { it == "com.netflix.ninja.clone" },
        )
        assertEquals(
            "package:com.netflix.ninja",
            ButtonMapperEngine.resolveLaunchTarget(chain) { it == "com.netflix.ninja" },
        )
        assertEquals(
            "virtual:cinema",
            ButtonMapperEngine.resolveLaunchTarget(chain) { false },
        )
    }

    @Test
    fun singleDoubleAndLongPressDetection() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(
            enabled = true,
            rules = listOf(
                ButtonRule(
                    id = "s",
                    label = "Single",
                    trigger = ButtonTrigger(keyCode = 172, pressType = ButtonPressType.SINGLE),
                    action = ButtonAction(systemAction = "home"),
                ),
                ButtonRule(
                    id = "d",
                    label = "Double",
                    trigger = ButtonTrigger(keyCode = 172, pressType = ButtonPressType.DOUBLE, doublePressWindowMs = 350L),
                    action = ButtonAction(systemAction = "recents"),
                ),
                ButtonRule(
                    id = "l",
                    label = "Long",
                    trigger = ButtonTrigger(keyCode = 172, pressType = ButtonPressType.LONG, longPressDelayMs = 500L),
                    action = ButtonAction(systemAction = "notifications"),
                ),
            ),
        )

        // Long press
        assertNull(engine.onKeyEvent(cfg, 172, 0, isDown = true, repeatCount = 0, nowMs = 100L, ctx = tvCtx))
        assertEquals("l", engine.onKeyEvent(cfg, 172, 0, isDown = false, repeatCount = 0, nowMs = 700L, ctx = tvCtx)?.id)

        // Single then double within 350ms
        assertNull(engine.onKeyEvent(cfg, 172, 0, isDown = true, repeatCount = 0, nowMs = 1_000L, ctx = tvCtx))
        assertEquals("s", engine.onKeyEvent(cfg, 172, 0, isDown = false, repeatCount = 0, nowMs = 1_100L, ctx = tvCtx)?.id)
        assertNull(engine.onKeyEvent(cfg, 172, 0, isDown = true, repeatCount = 0, nowMs = 1_200L, ctx = tvCtx))
        assertEquals("d", engine.onKeyEvent(cfg, 172, 0, isDown = false, repeatCount = 0, nowMs = 1_300L, ctx = tvCtx)?.id)
    }

    @Test
    fun constraintExcludesLiveTvForMx3Burst() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = true, rules = ButtonMapperPresets.mx3AirMouseRules())
        val inLiveTv = ButtonEvalContext(foregroundPackage = "com.tcl.tv", isTv = true)

        assertNull(engine.onKeyEvent(cfg, 92, 104, isDown = true, repeatCount = 0, nowMs = 100L, ctx = inLiveTv))
        assertNull(engine.onKeyEvent(cfg, 92, 104, isDown = false, repeatCount = 0, nowMs = 150L, ctx = inLiveTv))

        assertNull(engine.onKeyEvent(cfg, 92, 104, isDown = true, repeatCount = 0, nowMs = 500L, ctx = tvCtx))
        val matched = engine.onKeyEvent(cfg, 92, 104, isDown = false, repeatCount = 0, nowMs = 550L, ctx = tvCtx)
        assertEquals("mx3_ch_up_burst", matched?.id)
        assertEquals(5, matched?.action?.burstCount)
    }
}
