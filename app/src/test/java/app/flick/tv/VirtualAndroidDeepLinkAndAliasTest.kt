// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import de.faserf.common.FaserfRuntimeConfig
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAndroidDeepLinkAndAliasTest {
    @Test
    fun `virtual android alias is disabled by default on phone and always disabled on tv`() {
        val defaultCfg = FaserfRuntimeConfig()
        val phoneDefault = AliasIconManager.resolveAliasStates(
            isTv = false,
            isDefaultHome = false,
            config = defaultCfg,
            explicitOverrides = emptyMap(),
        )
        assertFalse(phoneDefault.virtualAndroid)

        val enabledCfg = defaultCfg.copy(virtualAndroidEnabled = true)
        val tvEnabled = AliasIconManager.resolveAliasStates(
            isTv = true,
            isDefaultHome = true,
            config = enabledCfg,
            explicitOverrides = emptyMap(),
        )
        assertFalse(tvEnabled.virtualAndroid)

        val phoneEnabled = AliasIconManager.resolveAliasStates(
            isTv = false,
            isDefaultHome = true,
            config = enabledCfg,
            explicitOverrides = emptyMap(),
        )
        assertTrue(phoneEnabled.virtualAndroid)
    }

    @Test
    fun `virtual android alias can be explicitly hidden even when feature enabled`() {
        val enabledCfg = FaserfRuntimeConfig(virtualAndroidEnabled = true)
        val phoneHidden = AliasIconManager.resolveAliasStates(
            isTv = false,
            isDefaultHome = true,
            config = enabledCfg,
            explicitOverrides = mapOf("virtual_android" to false),
        )
        assertFalse(phoneHidden.virtualAndroid)
    }
}
