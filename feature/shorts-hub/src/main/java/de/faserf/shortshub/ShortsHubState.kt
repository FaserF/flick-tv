// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import de.faserf.notify.EscalationPreset
import de.faserf.notify.EscalationSpec
import de.faserf.notify.escalation.EscalationEngine
import de.faserf.shorts.ShortAlgorithmInspection
import de.faserf.shorts.ShortFeedFilter
import de.faserf.shorts.ShortItem
import de.faserf.shorts.ShortProvider
import de.faserf.shorts.ShortProviderStatus
import de.faserf.videoengine.VideoComment
import de.faserf.wellbeing.WellbeingGateDecision
import de.faserf.wellbeing.WellbeingPolicy
import de.faserf.wellbeing.WellbeingUsageSnapshot

/** Persistent user toggles for the Shorts virtual app. */
data class ShortsSettings(
    val anonymousYouTubeMode: Boolean = false,
    val semanticEmbeddingsEnabled: Boolean = false,
    val pgVectorSyncEnabled: Boolean = false,
    val localVideoSeedEnabled: Boolean = true,
    val sponsorBlockEnabled: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val mutedByDefault: Boolean = false,
)

/** Top-level UI state exposed by [ShortsHubController]. */
data class ShortsHubUiState(
    val filter: ShortFeedFilter = ShortFeedFilter.MIX,
    val feed: List<ShortItem> = emptyList(),
    val discoverResults: List<ShortItem> = emptyList(),
    val savedItems: List<ShortItem> = emptyList(),
    val historyItems: List<ShortItem> = emptyList(),
    val searchQuery: String = "",
    val isLoadingFeed: Boolean = false,
    val isSearching: Boolean = false,
    val settings: ShortsSettings = ShortsSettings(),
    val policy: WellbeingPolicy = WellbeingPolicy(),
    val usage: WellbeingUsageSnapshot = WellbeingUsageSnapshot(),
    val gateDecision: WellbeingGateDecision = WellbeingGateDecision.Allowed(),
    val escalationSpec: EscalationSpec = EscalationEngine.initial(EscalationPreset.SHORTS_AGGRESSIVE),
    val startDelayCompleted: Boolean = false,
    val activeIndex: Int = 0,
    val likedIds: Set<String> = emptySet(),
    val dislikedIds: Set<String> = emptySet(),
    val savedIds: Set<String> = emptySet(),
    val subscribedCreators: Set<String> = emptySet(),
    val providerStatuses: Map<ShortProvider, ShortProviderStatus> = emptyMap(),
    val inspection: ShortAlgorithmInspection = ShortAlgorithmInspection(0, emptyList(), emptyList(), emptyList(), emptySet(), emptySet()),
    val comments: List<VideoComment> = emptyList(),
    val isLoadingComments: Boolean = false,
    val commentsOpenForItemKey: String? = null,
    val statusBanner: String = "",
    val errorMessage: String = "",
)
