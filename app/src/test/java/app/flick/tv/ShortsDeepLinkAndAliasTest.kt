// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import de.faserf.common.FaserfRuntimeConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsDeepLinkAndAliasTest {
    @Test
    fun `http deep link parser splits youtube shorts from regular watch videos`() {
        val shortLink = EcosystemDeepLinkRouter.parseHttpDeepLink("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        assertNotNull(shortLink)
        assertEquals("shorts", shortLink!!.target)
        assertEquals("dQw4w9WgXcQ", shortLink.videoId)

        val watchLink = EcosystemDeepLinkRouter.parseHttpDeepLink("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertNotNull(watchLink)
        assertEquals("video", watchLink!!.target)
        assertEquals("dQw4w9WgXcQ", watchLink.videoId)

        assertEquals("shorts", EcosystemDeepLinkRouter.parseHttpDeepLink("https://www.instagram.com/reel/C12345abc/")?.target)
        assertEquals("shorts", EcosystemDeepLinkRouter.parseHttpDeepLink("https://vm.tiktok.com/ZGeAbCd1/")?.target)
    }

    @Test
    fun `shorts alias is enabled on phone non-default-home and always disabled on tv`() {
        val cfg = FaserfRuntimeConfig(shortsIconEnabled = true)
        val tvStates = AliasIconManager.resolveAliasStates(isTv = true, isDefaultHome = true, config = cfg, explicitOverrides = emptyMap())
        assertFalse(tvStates.shorts)

        val phoneStates = AliasIconManager.resolveAliasStates(isTv = false, isDefaultHome = false, config = cfg, explicitOverrides = emptyMap())
        assertTrue(phoneStates.shorts)
    }
}
