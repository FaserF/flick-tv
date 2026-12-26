// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.R
import de.faserf.shortshub.ShortsHubController
import de.faserf.shortshub.ShortsHubUiState
import de.faserf.wellbeing.WellbeingPreset

/** Wellbeing controls (all opt-in), "My Algorithm" vector inspector, and Provider login toggles. */
@Composable
fun ShortsWellbeingAndAlgoTab(
    controller: ShortsHubController,
    state: ShortsHubUiState,
    onRequestProviderLogin: (ShortProvider) -> Unit,
) {
    val p = state.policy
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.shorts_wellbeing_title), style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold)
        Text("Today: ${state.usage.watchedSecToday / 60}m ${state.usage.watchedSecToday % 60}s · ${state.usage.itemsWatchedToday} shorts", color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)

        // 1-Tap Presets
        SectionCard("Presets (100% Opt-in)") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !p.dailyLimitEnabled && !p.sessionLimitEnabled && !p.quietWindowsEnabled, onClick = { controller.applyPreset(WellbeingPreset.OFF) }, label = { Text("Off") })
                FilterChip(selected = p.dailyLimitEnabled && p.dailyMaxMinutes == 20, onClick = { controller.applyPreset(WellbeingPreset.MINDFUL) }, label = { Text("Mindful") })
                FilterChip(selected = p.dailyLimitEnabled && p.dailyMaxMinutes == 10, onClick = { controller.applyPreset(WellbeingPreset.STRICT) }, label = { Text("Strict") })
            }
            state.usage.pendingPolicyChange?.let { pending ->
                val minsLeft = ((pending.effectiveAtMs - System.currentTimeMillis()).coerceAtLeast(0L)) / 60_000L
                Text("Commitment Lock: loosening scheduled in ${minsLeft}m", color = MaterialTheme.colorScheme.tertiary, fontSize = 12.sp)
                TextButton(onClick = { controller.cancelPendingPolicyChange() }) { Text("Cancel pending change") }
            }
        }

        // Regulation Toggles
        SectionCard("Limits & Friction") {
            ToggleRow("Daily limit (${p.dailyMaxMinutes}m / ${p.dailyMaxItems})", p.dailyLimitEnabled) { controller.requestPolicyChange(p.copy(dailyLimitEnabled = it)) }
            ToggleRow("Session limit (${p.sessionMaxMinutes}m, ${p.sessionCooldownSec}s pause)", p.sessionLimitEnabled) { controller.requestPolicyChange(p.copy(sessionLimitEnabled = it)) }
            ToggleRow("Start delay (${p.startDelaySec}s breath)", p.startDelayEnabled) { controller.requestPolicyChange(p.copy(startDelayEnabled = it)) }
            ToggleRow("Micro-breaks (every ${p.microBreakEveryItems})", p.microBreakEnabled) { controller.requestPolicyChange(p.copy(microBreakEnabled = it)) }
            ToggleRow("Quiet window / Bedtime", p.quietWindowsEnabled) { controller.requestPolicyChange(p.copy(quietWindowsEnabled = it)) }
            ToggleRow("Batch stop (every ${p.batchSize})", p.batchBreakerEnabled) { controller.requestPolicyChange(p.copy(batchBreakerEnabled = it)) }
            ToggleRow("Disable auto-loop", p.disableAutoLoop) { controller.requestPolicyChange(p.copy(disableAutoLoop = it)) }
            ToggleRow("Dopamine grayscale fading", p.dopamineDimmingEnabled) { controller.requestPolicyChange(p.copy(dopamineDimmingEnabled = it)) }
            ToggleRow("Hide like & view counts", p.hideLikeAndViewCounts) { controller.requestPolicyChange(p.copy(hideLikeAndViewCounts = it)) }
            ToggleRow("Hide comments", p.hideComments) { controller.requestPolicyChange(p.copy(hideComments = it)) }
            ToggleRow("Math chain reset (${p.friction.mathSteps} steps)", p.friction.mathChainEnabled) { controller.requestPolicyChange(p.copy(friction = p.friction.copy(mathChainEnabled = it))) }
            ToggleRow("Patience lock (${p.friction.patienceDurationSec}s)", p.friction.patienceHoldEnabled) { controller.requestPolicyChange(p.copy(friction = p.friction.copy(patienceHoldEnabled = it))) }
            ToggleRow("Commitment Lock (${p.friction.commitmentCooldownMinutes}m)", p.friction.commitmentLockEnabled) { controller.requestPolicyChange(p.copy(friction = p.friction.copy(commitmentLockEnabled = it))) }
        }

        // My Algorithm Inspector
        SectionCard(stringResource(R.string.shorts_algo_title)) {
            Text("Signals learned locally: ${state.inspection.totalSignals}", color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
            if (state.inspection.topTopics.isNotEmpty()) {
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.inspection.topTopics.take(8).forEach { tw ->
                        FilterChip(selected = true, onClick = { controller.muteTopic(tw.topic) }, label = { Text("#${tw.topic}") })
                    }
                }
            }
            ToggleRow("Local Video Hub cold-start seed", state.settings.localVideoSeedEnabled) { controller.updateSettings { s -> s.copy(localVideoSeedEnabled = it) } }
            ToggleRow("PG18 pgvector Hub Sync (opt-in)", state.settings.pgVectorSyncEnabled) { controller.updateSettings { s -> s.copy(pgVectorSyncEnabled = it) } }
            ToggleRow("Semantic Embeddings (Ollama/OmniRoute)", state.settings.semanticEmbeddingsEnabled) { controller.updateSettings { s -> s.copy(semanticEmbeddingsEnabled = it) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { controller.seedFromLocalVideoLibrary() }) { Text("Import YT Seed") }
                TextButton(onClick = { controller.resetVectorProfile() }) { Text("Reset Algo") }
            }
        }

        // Provider Accounts
        SectionCard(stringResource(R.string.shorts_providers_title)) {
            ToggleRow(stringResource(R.string.shorts_anon_youtube), state.settings.anonymousYouTubeMode) {
                controller.updateSettings { s -> s.copy(anonymousYouTubeMode = it) }
            }
            ShortProvider.entries.forEach { prov ->
                val st = state.providerStatuses[prov]
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(prov.displayName, color = Color.White, fontWeight = FontWeight.SemiBold)
                        Text(st?.statusMessage.orEmpty(), color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                    }
                    if (prov != ShortProvider.YOUTUBE) {
                        if (st?.authenticated == true) {
                            TextButton(onClick = { controller.logoutProvider(prov) }) { Text("Logout") }
                        } else {
                            Button(onClick = { onRequestProviderLogin(prov) }) { Text("Login") }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        content()
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
