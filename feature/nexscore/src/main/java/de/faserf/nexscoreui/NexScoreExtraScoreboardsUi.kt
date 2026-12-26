// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.digital.ArschlochRole
import de.faserf.nexscore.scoreboards.DartRound
import de.faserf.nexscore.scoreboards.DartThrow
import de.faserf.nexscore.scoreboards.DartsFinishType
import de.faserf.nexscore.scoreboards.DartsStartType
import de.faserf.nexscore.scoreboards.Phase10Phase
import de.faserf.nexscore.scoreboards.Phase10PlayerState
import de.faserf.nexscore.scoreboards.Phase10Variant

@Composable
internal fun ArschlochScoreboardBody(controller: NexScoreController, ids: List<String>, state: NexScoreUiState, isTv: Boolean) {
    val eng = controller.arschlochEngine
    val ordered = remember(ids) { mutableStateListOf<String>().apply { addAll(ids) } }
    val prompts = remember(state.scoreboardVersion, ids) { eng.cardExchangePrompts(ids.associateWith(controller::playerName)) }
    var showRankEditor by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Accent) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Finish Order (Top = #1 ${state.arschlochRankLabels[ArschlochRole.PRESIDENT] ?: "President"})", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
                NexScoreFocusButton("Rank Names", { showRankEditor = true }, isTv = false, outlined = true)
            }
            ordered.forEachIndexed { idx, pid ->
                val pState = eng.state.playerStates[pid]
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("#${idx + 1}  ${controller.playerName(pid)}  (${pState?.points ?: 0} pts)", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NexScoreFocusButton("↑", {
                            if (idx > 0) {
                                val tmp = ordered[idx - 1]; ordered[idx - 1] = ordered[idx]; ordered[idx] = tmp
                            }
                        }, outlined = true, enabled = idx > 0)
                        NexScoreFocusButton("↓", {
                            if (idx < ordered.lastIndex) {
                                val tmp = ordered[idx + 1]; ordered[idx + 1] = ordered[idx]; ordered[idx] = tmp
                            }
                        }, outlined = true, enabled = idx < ordered.lastIndex)
                    }
                }
            }
            NexScoreFocusButton("Record Round Ranks", {
                val map = ordered.mapIndexed { idx, pid -> pid to (idx + 1) }.toMap()
                eng.recordRound(map)
                controller.bumpScoreboard()
            }, isTv = isTv, containerColor = NexScorePalette.Emerald)
        }
        if (prompts.isNotEmpty()) {
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
                Text("Card Exchange Prompts", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
                prompts.forEach {
                    Text("${it.fromPlayerName} → ${it.toPlayerName}: ${it.cardCount} ${it.cardQuality} cards", color = NexScorePalette.TextPrimary, fontSize = 13.sp)
                }
            }
        }
    }
    if (showRankEditor) {
        AlertDialog(
            onDismissRequest = { showRankEditor = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Custom Rank Labels", color = NexScorePalette.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ArschlochRole.entries.forEach { role ->
                        OutlinedTextField(
                            value = state.arschlochRankLabels[role] ?: role.label,
                            onValueChange = { controller.setArschlochRankLabel(role, it) },
                            label = { Text(role.name) },
                            singleLine = true,
                            colors = nexScoreTextFieldColors(),
                        )
                    }
                }
            },
            confirmButton = { NexScoreFocusButton("Done", { showRankEditor = false }) },
        )
    }
}

@Composable
internal fun DartsScoreboardBody(controller: NexScoreController, ids: List<String>, state: NexScoreUiState, isTv: Boolean) {
    val eng = controller.dartsEngine
    var activePid by remember(ids) { mutableStateOf(ids.first()) }
    if (activePid !in ids) activePid = ids.first()
    var directInput by remember { mutableStateOf("") }
    var multiplier by remember { mutableIntStateOf(1) }
    val pendingThrows = remember { mutableStateListOf<DartThrow>() }
    val remaining = remember(state.scoreboardVersion, ids) { eng.remainingScores() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        var customTarget by remember { mutableStateOf(eng.state.targetScore.toString()) }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { NexScoreFocusButton("301", { controller.setupDarts(301, eng.state.finishType, eng.state.startType) }, outlined = eng.state.targetScore != 301) }
            item { NexScoreFocusButton("501", { controller.setupDarts(501, eng.state.finishType, eng.state.startType) }, outlined = eng.state.targetScore != 501) }
            items(DartsFinishType.entries) { ft ->
                NexScoreFocusButton("${ft.name} OUT", { controller.setupDarts(eng.state.targetScore, ft, eng.state.startType) }, outlined = eng.state.finishType != ft)
            }
            items(DartsStartType.entries) { st ->
                NexScoreFocusButton("${st.name} IN", { controller.setupDarts(eng.state.targetScore, eng.state.finishType, st) }, outlined = eng.state.startType != st)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = customTarget, onValueChange = { if (it.all(Char::isDigit)) customTarget = it }, label = { Text("Custom start") }, singleLine = true, modifier = Modifier.weight(1f), colors = nexScoreTextFieldColors())
            NexScoreFocusButton("Set", { controller.setupDarts(customTarget.toIntOrNull() ?: 501, eng.state.finishType, eng.state.startType) }, outlined = true)
        }
        state.dartsBustAlert?.let { NexScoreBadge(it, NexScorePalette.Rose) }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ids) { pid ->
                NexScoreFocusButton("${controller.playerName(pid)}: ${remaining[pid] ?: 501}", { activePid = pid; pendingThrows.clear() }, outlined = pid != activePid)
            }
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
            val checkout = eng.checkoutSuggestionFor(activePid)?.joinToString(" ") ?: "No checkout"
            val avg = eng.state.playerStates[activePid]?.averagePerDart ?: 0.0
            Text("${controller.playerName(activePid)} — Rem ${remaining[activePid] ?: 501} · Avg ${"%.1f".format(avg)}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
            Text("Checkout: $checkout", color = NexScorePalette.Amber, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = directInput,
                    onValueChange = { if (it.all(Char::isDigit)) directInput = it },
                    label = { Text("Direct round score (0–180)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = nexScoreTextFieldColors(),
                )
                NexScoreFocusButton("Submit", {
                    val pts = directInput.toIntOrNull()?.coerceIn(0, 180) ?: return@NexScoreFocusButton
                    controller.recordDartsRound(activePid, DartRound(isDirect = true, directScore = pts))
                    directInput = ""
                }, containerColor = NexScorePalette.Emerald)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf(1 to "S", 2 to "D", 3 to "T").forEach { (m, lbl) ->
                    NexScoreFocusButton(lbl, { multiplier = m }, outlined = multiplier != m)
                }
                Text("Queue: ${pendingThrows.joinToString { "${listOf("", "S", "D", "T")[it.multiplier]}${it.score}" }.ifBlank { "—" }}", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items((1..20).toList() + listOf(25)) { seg ->
                    NexScoreFocusButton("$seg", {
                        val safeMult = if (seg == 25 && multiplier == 3) 2 else multiplier
                        if (pendingThrows.size < 3) pendingThrows.add(DartThrow(seg, safeMult))
                    }, outlined = true)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NexScoreFocusButton("Commit Darts (${pendingThrows.size}/3)", {
                    if (pendingThrows.isNotEmpty()) {
                        controller.recordDartsRound(activePid, DartRound(throws = pendingThrows.toList()))
                        pendingThrows.clear()
                    }
                }, containerColor = NexScorePalette.Emerald, enabled = pendingThrows.isNotEmpty())
                NexScoreFocusButton("Clear Queue", { pendingThrows.clear() }, outlined = true, enabled = pendingThrows.isNotEmpty())
            }
        }
    }
}

@Composable
internal fun Phase10ScoreboardBody(controller: NexScoreController, ids: List<String>, state: NexScoreUiState, isTv: Boolean) {
    val eng = controller.phase10Engine
    val penInputs = remember(ids) { mutableStateMapOf<String, String>() }
    val completedFlags = remember(ids) { mutableStateMapOf<String, Boolean>() }
    var showCustomEditor by remember { mutableStateOf(false) }
    val activePhases = if (eng.state.variant == Phase10Variant.CUSTOM && state.phase10CustomPhases.isNotEmpty()) {
        state.phase10CustomPhases
    } else {
        eng.state.activePhases
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(Phase10Variant.entries) { v ->
                NexScoreFocusButton(v.name, {
                    eng.initPlayers(ids, v)
                    controller.bumpScoreboard()
                }, outlined = eng.state.variant != v)
            }
            item { NexScoreFocusButton("Edit Custom", { showCustomEditor = true }, outlined = true) }
        }
        ids.forEach { pid ->
            val pState = remember(state.scoreboardVersion, pid) { eng.state.playerStates[pid] ?: Phase10PlayerState() }
            val phaseDef = activePhases.firstOrNull { it.number == pState.currentPhase }
            val done = completedFlags[pid] ?: false
            val penText = penInputs[pid].orEmpty()
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Accent) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${controller.playerName(pid)} · Phase ${pState.currentPhase}/10", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
                        Text(phaseDef?.description.orEmpty(), color = NexScorePalette.Cyan, fontSize = 12.sp)
                    }
                    Text("${pState.totalScore} pts", color = NexScorePalette.Amber, fontWeight = FontWeight.ExtraBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    NexScoreFocusButton(if (done) "Phase Done ✓" else "Phase Done?", { completedFlags[pid] = !done }, outlined = !done, containerColor = NexScorePalette.Emerald)
                    OutlinedTextField(
                        value = penText,
                        onValueChange = { if (it.all(Char::isDigit)) penInputs[pid] = it },
                        label = { Text("Penalty") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = nexScoreTextFieldColors(),
                    )
                    NexScoreFocusButton("Apply", {
                        eng.recordPlayerRound(pid, penaltyPoints = penText.toIntOrNull() ?: 0, completedPhase = done)
                        penInputs[pid] = ""
                        completedFlags[pid] = false
                        controller.bumpScoreboard()
                    })
                }
            }
        }
    }
    if (showCustomEditor) {
        var lineInput by remember { mutableStateOf(state.phase10CustomPhases.joinToString("\n") { it.description }) }
        AlertDialog(
            onDismissRequest = { showCustomEditor = false },
            containerColor = NexScorePalette.SurfaceCard,
            title = { Text("Custom Phase 10 Rules (1 per line)", color = NexScorePalette.TextPrimary) },
            text = {
                OutlinedTextField(value = lineInput, onValueChange = { lineInput = it }, modifier = Modifier.fillMaxWidth(), colors = nexScoreTextFieldColors())
            },
            confirmButton = {
                NexScoreFocusButton("Apply", {
                    val parsed = lineInput.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(10)
                        .mapIndexed { idx, desc -> Phase10Phase(idx + 1, desc) }
                    if (parsed.isNotEmpty()) controller.setPhase10CustomPhases(parsed)
                    showCustomEditor = false
                })
            },
            dismissButton = { NexScoreFocusButton("Cancel", { showCustomEditor = false }, outlined = true) },
        )
    }
}

@Composable
internal fun RommeScoreboardBody(controller: NexScoreController, ids: List<String>, version: Int, isTv: Boolean) {
    val eng = controller.rommeEngine
    var winnerId by remember(ids) { mutableStateOf(ids.first()) }
    var handRomme by remember { mutableStateOf(false) }
    val penalties = remember(ids) { mutableStateMapOf<String, String>() }
    val scores = remember(version, ids) { eng.scores() }

    NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
        Text("Winner of Round ${eng.state.rounds.size + 1}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ids) { pid ->
                NexScoreFocusButton("${controller.playerName(pid)} (${scores[pid] ?: 0})", { winnerId = pid }, outlined = pid != winnerId)
            }
        }
        NexScoreFocusButton(if (handRomme) "Hand-Rommé ×2 ON" else "Hand-Rommé ×2 OFF", { handRomme = !handRomme }, outlined = !handRomme, containerColor = NexScorePalette.Amber)
        ids.filter { it != winnerId }.forEach { pid ->
            OutlinedTextField(
                value = penalties[pid].orEmpty(),
                onValueChange = { if (it.all(Char::isDigit)) penalties[pid] = it },
                label = { Text("${controller.playerName(pid)} leftover pts") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = nexScoreTextFieldColors(),
            )
        }
        NexScoreFocusButton("Record Rommé Round", {
            val map = ids.associateWith { pid -> if (pid == winnerId) 0 else penalties[pid]?.toIntOrNull() ?: 0 }
            eng.addRound(winnerId, map, isHandRomme = handRomme)
            penalties.clear()
            handRomme = false
            controller.bumpScoreboard()
        }, containerColor = NexScorePalette.Emerald)
    }
}

@Composable
internal fun GenericScoreboardBody(controller: NexScoreController, ids: List<String>, state: NexScoreUiState, isTv: Boolean) {
    val eng = controller.genericEngine
    var targetInput by remember(state.genericTargetScore) { mutableStateOf(state.genericTargetScore.toString()) }
    val customDelta = remember(ids) { mutableStateMapOf<String, String>() }
    val leaders = remember(state.scoreboardVersion, state.genericLowestWins) { eng.leaders(state.genericLowestWins) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = targetInput,
                    onValueChange = { if (it.all(Char::isDigit)) targetInput = it },
                    label = { Text("Target score") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    colors = nexScoreTextFieldColors(),
                )
                NexScoreFocusButton("Set Target", { controller.setGenericConfig(targetInput.toIntOrNull() ?: 100, state.genericLowestWins) }, outlined = true)
                NexScoreFocusButton(if (state.genericLowestWins) "Lowest Wins" else "Highest Wins", { controller.setGenericConfig(state.genericTargetScore, !state.genericLowestWins) }, outlined = true)
            }
            if (leaders.isNotEmpty()) {
                Text("Leader: ${controller.playerName(leaders.first())} · Target: ${state.genericTargetScore}", color = NexScorePalette.Amber, fontSize = 12.sp)
            }
        }
        ids.forEach { pid ->
            val total = eng.state.playerTotals[pid] ?: 0
            NexScorePanel(isTv = isTv, accentColor = if (total >= state.genericTargetScore) NexScorePalette.Emerald else NexScorePalette.BorderIdle) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(controller.playerName(pid), color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
                    Text("$total", color = NexScorePalette.Emerald, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf(-5, -1, 1, 5, 10).forEach { d ->
                        NexScoreFocusButton(if (d > 0) "+$d" else "$d", { eng.quickAdd(pid, d); controller.bumpScoreboard() }, outlined = d < 0)
                    }
                    OutlinedTextField(
                        value = customDelta[pid].orEmpty(),
                        onValueChange = { s -> if (s.isEmpty() || s == "-" || s.toIntOrNull() != null) customDelta[pid] = s },
                        label = { Text("±") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = nexScoreTextFieldColors(),
                    )
                    NexScoreFocusButton("Add", {
                        customDelta[pid]?.toIntOrNull()?.let { d -> eng.quickAdd(pid, d); customDelta[pid] = ""; controller.bumpScoreboard() }
                    })
                }
            }
        }
    }
}
