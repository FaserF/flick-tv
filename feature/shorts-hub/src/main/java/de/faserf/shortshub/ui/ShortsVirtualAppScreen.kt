// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.R
import de.faserf.shortshub.ShortsHubController
import de.faserf.shortshub.providers.ProviderLoginWebViewSheet
import de.faserf.wellbeing.WellbeingGateDecision
import kotlinx.coroutines.launch

enum class ShortsTab(val id: String) {
    FEED("feed"),
    DISCOVER("discover"),
    SAVED("saved"),
    WELLBEING("wellbeing");

    companion object {
        fun fromRaw(raw: String?): ShortsTab = entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: FEED
    }
}

/** Root screen for the Phone-only Shorts Virtual App (4-tab Obsidian-Glass shell). */
@Composable
fun ShortsVirtualAppScreen(
    controller: ShortsHubController,
    isTv: Boolean,
    initialUrlOrId: String? = null,
    initialProvider: String? = null,
    initialTab: String? = null,
    onBack: () -> Unit,
    onOpenInMedia: ((String) -> Unit)? = null,
    onOpenInMusic: ((String, String, String) -> Unit)? = null,
) {
    if (isTv) {
        Column(
            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(stringResource(R.string.shorts_phone_only_title), style = MaterialTheme.typography.headlineMedium, color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.shorts_phone_only_desc), color = Color.White.copy(alpha = 0.72f), textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Button(onClick = onBack) { Text("Back") }
        }
        return
    }

    val state by controller.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var activeTab by remember(initialTab) { mutableStateOf(ShortsTab.fromRaw(initialTab)) }
    var loginProvider by remember { mutableStateOf<ShortProvider?>(null) }

    LaunchedEffect(Unit) {
        controller.evaluateEntryGate()
        if (!initialUrlOrId.isNullOrBlank()) {
            controller.openByUrlOrId(initialUrlOrId, initialProvider)
        } else if (state.feed.isEmpty()) {
            controller.loadFeed(reset = false)
        }
    }

    val shortsTabs = listOf(
        FaserfVirtualTab(ShortsTab.FEED.id, stringResource(R.string.shorts_tab_feed), Icons.Rounded.Home),
        FaserfVirtualTab(ShortsTab.DISCOVER.id, stringResource(R.string.shorts_tab_discover), Icons.Rounded.Explore),
        FaserfVirtualTab(ShortsTab.SAVED.id, stringResource(R.string.shorts_tab_saved), Icons.Rounded.Bookmark),
        FaserfVirtualTab(ShortsTab.WELLBEING.id, stringResource(R.string.shorts_tab_wellbeing), Icons.Rounded.Tune),
    )

    FaserfGlassAmbientStage(
        modifier = Modifier.fillMaxSize(),
        accentPrimary = Color(0xFFF43F5E),
        accentSecondary = Color(0xFF8B5CF6),
    ) {
        FaserfVirtualAppShell(
            title = "Shorts",
            accentColor = Color(0xFFF43F5E),
            isTv = false,
            onBack = {
                if (activeTab != ShortsTab.FEED) activeTab = ShortsTab.FEED else onBack()
            },
            tabs = shortsTabs,
            selectedTabId = activeTab.id,
            onSelectTab = { id -> activeTab = ShortsTab.fromRaw(id) },
            transparentBackground = true,
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
            when (activeTab) {
                ShortsTab.FEED -> ShortsVerticalFeedScreen(
                    controller = controller,
                    state = state,
                    onOpenInMedia = onOpenInMedia,
                    onOpenInMusic = onOpenInMusic,
                    onRequestProviderLogin = { loginProvider = it },
                )
                ShortsTab.DISCOVER -> ShortsDiscoverTab(controller, state) { item ->
                    scope.launch { controller.openByUrlOrId(item.canonicalUrl, item.provider.id); activeTab = ShortsTab.FEED }
                }
                ShortsTab.SAVED -> ShortsLibraryTab(controller, state) { item ->
                    scope.launch { controller.openByUrlOrId(item.canonicalUrl, item.provider.id); activeTab = ShortsTab.FEED }
                }
                ShortsTab.WELLBEING -> ShortsWellbeingAndAlgoTab(controller, state) { loginProvider = it }
            }

            if (activeTab == ShortsTab.FEED && state.gateDecision !is WellbeingGateDecision.Allowed) {
                WellbeingGateOverlay(
                    decision = state.gateDecision,
                    onStartDelayComplete = { controller.completeStartDelay() },
                    onDismissBreak = { controller.dismissMicroBreakOrBatch() },
                    onExtensionGranted = { controller.grantWellbeingExtension() },
                    onCloseApp = onBack,
                )
            }
            }
        }
    }

    if (!state.settings.onboardingCompleted && activeTab == ShortsTab.FEED) {
        ShortsOnboardingDialog(
            onSkip = { controller.completeOnboarding(emptyList(), importLocalYouTubeSeed = false) },
            onStart = { topics -> controller.completeOnboarding(topics, importLocalYouTubeSeed = true) },
        )
    }

    state.commentsOpenForItemKey?.let {
        ShortsCommentsSheet(comments = state.comments, isLoading = state.isLoadingComments, onDismiss = { controller.closeComments() })
    }

    loginProvider?.let { prov ->
        ProviderLoginWebViewSheet(
            provider = prov,
            onCookiesCaptured = { cookies -> controller.saveProviderCookies(prov, cookies) },
            onDismiss = { loginProvider = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShortsOnboardingDialog(onSkip: () -> Unit, onStart: (List<String>) -> Unit) {
    val topics = listOf("tech", "science", "cooking", "music", "fitness", "comedy", "travel", "coding")
    val picked = remember { mutableStateListOf<String>() }
    Dialog(onDismissRequest = onSkip) {
        Column(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(22.dp)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.shorts_onboarding_title), color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                topics.forEach { t ->
                    FilterChip(
                        selected = t in picked,
                        onClick = { if (t in picked) picked.remove(t) else picked.add(t) },
                        label = { Text(t, maxLines = 1, softWrap = false) },
                    )
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onSkip, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.shorts_onboarding_skip)) }
                Button(onClick = { onStart(picked.toList()) }, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.shorts_onboarding_start)) }
            }
        }
    }
}
