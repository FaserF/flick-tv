// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.providers.EncryptedProviderSessionVault
import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.wellbeing.PolicyChangeResult
import de.faserf.wellbeing.WellbeingGateDecision
import de.faserf.wellbeing.WellbeingPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.reflect.Proxy

class ShortsHubControllerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun createController(nowRef: () -> Long = { 1_766_700_000_000L }): ShortsHubController {
        val dummyVault = makeNoOpVault()
        return ShortsHubController(
            storageDir = tmp.newFolder("shorts_test"),
            innerTube = InnerTubeClient(),
            sessionVault = dummyVault,
            hasYouTubeVaultAuth = { true },
            nowMsProvider = nowRef,
        )
    }

    private fun makeNoOpVault(): EncryptedProviderSessionVault {
        val prefs = Proxy.newProxyInstance(
            android.content.SharedPreferences::class.java.classLoader,
            arrayOf(android.content.SharedPreferences::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "getString" -> ""
                "getBoolean" -> false
                "edit" -> Proxy.newProxyInstance(
                    android.content.SharedPreferences.Editor::class.java.classLoader,
                    arrayOf(android.content.SharedPreferences.Editor::class.java),
                ) { proxy, m, _ ->
                    if (m.name == "commit") true else if (m.name == "apply") null else proxy
                }
                else -> null
            }
        } as android.content.SharedPreferences
        return EncryptedProviderSessionVault(context = null, prefsOverride = prefs)
    }

    @Test
    fun `default wellbeing is opt-in and strict commitment lock defers loosening`() {
        var now = 1_766_700_000_000L
        val ctrl = createController { now }
        assertTrue(ctrl.uiState.value.gateDecision is WellbeingGateDecision.Allowed)

        ctrl.applyPreset(WellbeingPreset.STRICT)
        assertTrue(ctrl.uiState.value.policy.friction.commitmentLockEnabled)

        val attempt = ctrl.requestPolicyChange(WellbeingPreset.OFF.toPolicy())
        assertTrue(attempt is PolicyChangeResult.DeferredByCommitmentLock)
        assertTrue(ctrl.uiState.value.usage.pendingPolicyChange != null)
        assertTrue(ctrl.uiState.value.policy.dailyLimitEnabled)

        ctrl.cancelPendingPolicyChange()
        assertEquals(null, ctrl.uiState.value.usage.pendingPolicyChange)
    }

    @Test
    fun `anonymous mode updates provider status and local vector engine learns topic signals`() {
        val ctrl = createController()
        assertTrue(ctrl.uiState.value.providerStatuses[ShortProvider.YOUTUBE]?.authenticated == true)

        ctrl.updateSettings { it.copy(anonymousYouTubeMode = true) }
        assertFalse(ctrl.uiState.value.providerStatuses[ShortProvider.YOUTUBE]?.authenticated == true)

        val sample = ShortItem(
            id = "s1",
            provider = ShortProvider.YOUTUBE,
            externalId = "dQw4w9WgXcQ",
            canonicalUrl = "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            title = "Homelab Kubernetes Guide",
            hashtags = listOf("homelab", "linux"),
            creatorId = "ch_lab",
            creatorName = "Lab Guy",
            durationSec = 30,
        )
        ctrl.toggleLike(sample)
        assertTrue(sample.itemKey in ctrl.uiState.value.likedIds)
        assertTrue(ctrl.uiState.value.inspection.topTopics.any { it.topic == "homelab" })

        ctrl.boostTopic("rust")
        assertTrue(ctrl.uiState.value.inspection.topTopics.any { it.topic == "rust" })

        ctrl.muteTopic("clickbait", block = true)
        assertTrue("clickbait" in ctrl.uiState.value.inspection.blockedTopics)

        ctrl.markLessLikeThis(sample)
        assertFalse(ctrl.uiState.value.feed.any { it.itemKey == sample.itemKey })
    }
}
