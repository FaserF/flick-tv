// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.nexscore.scoreboards.JesterTrumpRule
import de.faserf.nexscore.scoreboards.KniffelCategory
import de.faserf.nexscore.scoreboards.KniffelPlayerSheet
import de.faserf.nexscore.scoreboards.QwixxColor
import de.faserf.nexscore.scoreboards.QwixxPlayerSheet
import de.faserf.nexscore.scoreboards.QwixxScoreEngine
import de.faserf.nexscore.scoreboards.QwixxVariant
import de.faserf.nexscore.scoreboards.SchafkopfGameType
import de.faserf.nexscore.scoreboards.SchafkopfRound
import de.faserf.nexscore.scoreboards.WizardRound
import de.faserf.nexscore.scoreboards.WizardScoringVariant

/**
 * Dispatcher for all 9 non-Volleyball interactive scoreboards with shared Undo/Redo/Save header.
 */
@Composable
internal fun NexScoreScoreboardScreen(
    gameId: String,
    controller: NexScoreController,
    state: NexScoreUiState,
    isTv: Boolean,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val ids = controller.activePlayerIds().ifEmpty { listOf("p1", "p2") }
    var lastStatus by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        NexScoreTopBar(
            title = gameId.replace('_', ' ').uppercase(),
            subtitle = "Scoreboard · ${ids.size} players",
            isTv = isTv,
            onBack = onBack,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NexScoreFocusButton("PNG", {
                        val map = currentScoreMap(gameId, controller, ids)
                        val lines = map.entries.map { (pid, sc) -> "${controller.playerName(pid)}: $sc" }
                        lastStatus = exportAndShareScorecardPng(context, gameId.uppercase(), lines)
                    }, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_undo), { controller.undoScoreboard(gameId) }, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_redo), { controller.redoScoreboard(gameId) }, isTv = isTv, outlined = true)
                    NexScoreFocusButton(stringResource(R.string.nexscore_save_session), {
                        controller.recordSession(gameId, currentScoreMap(gameId, controller, ids))
                        lastStatus = "Saved!"
                    }, isTv = isTv, containerColor = NexScorePalette.Emerald)
                }
            },
        )
        LazyColumn(
            contentPadding = PaddingValues(if (isTv) 28.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (lastStatus.isNotBlank()) item { NexScoreBadge(lastStatus, NexScorePalette.Emerald) }
            when (gameId) {
                "wizard" -> item { WizardScoreboardBody(controller, ids, state.scoreboardVersion, isTv) }
                "qwixx" -> item { QwixxScoreboardBody(controller, ids, state.scoreboardVersion, isTv) }
                "schafkopf" -> item { SchafkopfScoreboardBody(controller, ids, state.scoreboardVersion, isTv) }
                "kniffel" -> item { KniffelScoreboardBody(controller, ids, state.scoreboardVersion, isTv) }
                "arschloch" -> item { ArschlochScoreboardBody(controller, ids, state, isTv) }
                "darts" -> item { DartsScoreboardBody(controller, ids, state, isTv) }
                "phase10" -> item { Phase10ScoreboardBody(controller, ids, state, isTv) }
                "romme" -> item { RommeScoreboardBody(controller, ids, state.scoreboardVersion, isTv) }
                else -> item { GenericScoreboardBody(controller, ids, state, isTv) }
            }
        }
    }
}

@Composable
private fun WizardScoreboardBody(controller: NexScoreController, ids: List<String>, version: Int, isTv: Boolean) {
    val eng = controller.wizardEngine
    val nextRoundNum = eng.state.rounds.size + 1
    val bids = remember(nextRoundNum, ids) { mutableStateMapOf<String, Int>().apply { ids.forEach { put(it, 0) } } }
    val tricks = remember(nextRoundNum, ids) { mutableStateMapOf<String, Int>().apply { ids.forEach { put(it, 0) } } }
    val totals = remember(version, ids) { eng.scores() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(WizardScoringVariant.entries) { v ->
                NexScoreFocusButton(v.name, {
                    eng.updateState(eng.state.copy(scoringVariant = v))
                    controller.bumpScoreboard()
                }, isTv = isTv, outlined = eng.state.scoringVariant != v)
            }
            item {
                val active = eng.state.isForbiddenBidActive
                NexScoreFocusButton(if (active) "Stichregel ON" else "Stichregel", {
                    eng.updateState(eng.state.copy(cannotEqualRoundIndex = !active, ruleSticheDuertenNichtAufgehen = !active))
                    controller.bumpScoreboard()
                }, isTv = isTv, outlined = !active, containerColor = NexScorePalette.Amber)
            }
            item {
                val anniv = eng.state.anniversaryCards
                NexScoreFocusButton(if (anniv) "Anniv Cards ON" else "Anniv Cards", {
                    eng.updateState(eng.state.copy(anniversaryCards = !anniv))
                    controller.bumpScoreboard()
                }, isTv = isTv, outlined = !anniv)
            }
            items(JesterTrumpRule.entries) { jr ->
                NexScoreFocusButton("J:${jr.name.substringBefore('_')}", {
                    eng.updateState(eng.state.copy(jesterTrumpRules = jr))
                    controller.bumpScoreboard()
                }, isTv = isTv, outlined = eng.state.jesterTrumpRules != jr)
            }
        }
        eng.forbiddenBid(bids.filterKeys { it != ids.last() }, nextRoundNum)?.let { fb ->
            NexScoreBadge("Forbidden last bid: $fb (total ≠ $nextRoundNum)", NexScorePalette.Amber)
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Accent) {
            Text("Round $nextRoundNum — Bids & Tricks", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
            ids.forEach { pid ->
                val b = bids[pid] ?: 0
                val t = tricks[pid] ?: 0
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(controller.playerName(pid), color = NexScorePalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                        Text("Total: ${totals[pid] ?: 0}", color = NexScorePalette.Emerald, fontSize = 12.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Bid", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                        NexScoreFocusButton("-", { bids[pid] = (b - 1).coerceAtLeast(0) }, outlined = true)
                        Text("$b", color = NexScorePalette.Amber, fontWeight = FontWeight.Bold)
                        NexScoreFocusButton("+", { bids[pid] = (b + 1).coerceAtMost(nextRoundNum) }, outlined = true)
                        Text("Won", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                        NexScoreFocusButton("-", { tricks[pid] = (t - 1).coerceAtLeast(0) }, outlined = true)
                        Text("$t", color = NexScorePalette.Cyan, fontWeight = FontWeight.Bold)
                        NexScoreFocusButton("+", { tricks[pid] = (t + 1).coerceAtMost(nextRoundNum) }, outlined = true)
                    }
                }
            }
            NexScoreFocusButton("Record Round $nextRoundNum", {
                eng.addRound(WizardRound(nextRoundNum, bids.toMap(), tricks.toMap()))
                controller.bumpScoreboard()
            }, isTv = isTv, containerColor = NexScorePalette.Emerald)
        }
        if (eng.state.rounds.isNotEmpty()) {
            NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Cyan) {
                Text("Round Table", color = NexScorePalette.Cyan, fontWeight = FontWeight.Bold)
                eng.state.rounds.forEach { r ->
                    val line = ids.joinToString(" · ") { pid ->
                        val sc = de.faserf.nexscore.scoreboards.WizardScoreEngine.calculateRoundScore(pid, r, eng.state.scoringVariant)
                        "${controller.playerName(pid)}: ${r.bids[pid] ?: 0}/${r.tricks[pid] ?: 0} (${if (sc >= 0) "+$sc" else "$sc"})"
                    }
                    Text("R${r.roundIndex}: $line", color = NexScorePalette.TextPrimary, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun QwixxScoreboardBody(controller: NexScoreController, ids: List<String>, version: Int, isTv: Boolean) {
    val eng = controller.qwixxEngine
    var activePid by remember(ids) { mutableStateOf(ids.first()) }
    if (activePid !in ids) activePid = ids.first()
    val sheet = remember(version, activePid) { eng.state.sheets[activePid] ?: QwixxPlayerSheet() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(QwixxVariant.entries) { v ->
                NexScoreFocusButton(v.name.replace('_', ' '), {
                    eng.setVariant(v)
                    controller.bumpScoreboard()
                }, isTv = isTv, outlined = eng.state.variant != v)
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ids, key = { it }) { pid ->
                val sc = eng.state.sheets[pid]?.totalScore ?: 0
                NexScoreFocusButton("${controller.playerName(pid)}: $sc", { activePid = pid }, isTv = isTv, outlined = pid != activePid)
            }
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Accent) {
            Text("${controller.playerName(activePid)} — Total ${sheet.totalScore}", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
            QwixxColor.entries.forEach { color ->
                val rowColor = when (color) {
                    QwixxColor.RED -> NexScorePalette.Rose
                    QwixxColor.YELLOW -> NexScorePalette.Amber
                    QwixxColor.GREEN -> NexScorePalette.Emerald
                    QwixxColor.BLUE -> NexScorePalette.Cyan
                }
                val crosses = sheet.crossesInRow(color)
                val locked = color in eng.state.globallyLockedRows
                val nums = QwixxScoreEngine.rowNumbers(color, eng.state.variant)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("${color.name} (${sheet.rowScore(color)} pts)${if (locked) " 🔒" else ""}", color = rowColor, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    NexScoreFocusButton(if (locked) "Locked" else "Lock Row", { eng.lockRow(color); controller.bumpScoreboard() }, outlined = true, enabled = !locked)
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(nums) { num ->
                        val crossed = num in crosses
                        NexScoreFocusButton(
                            if (crossed) "✕" else "$num",
                            { eng.crossNumber(activePid, color, num); controller.bumpScoreboard() },
                            outlined = !crossed,
                            enabled = !locked && !crossed,
                            containerColor = rowColor,
                        )
                    }
                }
            }
            Row(modifier = Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Misthrows (-5):", color = NexScorePalette.Rose, fontWeight = FontWeight.Bold)
                for (i in 1..QwixxPlayerSheet.MAX_MISTHROWS) {
                    val active = i <= sheet.misthrows
                    NexScoreFocusButton(
                        if (active) "✗" else "$i",
                        {
                            if (active) {
                                eng.updateSheet(activePid, sheet.copy(misthrows = (sheet.misthrows - 1).coerceAtLeast(0)))
                                controller.bumpScoreboard()
                            } else {
                                eng.addMisthrow(activePid)
                                controller.bumpScoreboard()
                            }
                        },
                        outlined = !active,
                        containerColor = NexScorePalette.Rose,
                    )
                }
            }
        }
    }
}

@Composable
private fun SchafkopfScoreboardBody(controller: NexScoreController, ids: List<String>, version: Int, isTv: Boolean) {
    val eng = controller.schafkopfEngine
    val four = remember(ids) { eng.state.playerIds.ifEmpty { (ids + listOf("p1", "p2", "p3", "p4")).distinct().take(4) } }
    var gameType by remember { mutableStateOf(SchafkopfGameType.SAUSPIEL) }
    var activePid by remember(four) { mutableStateOf(four.first()) }
    var partnerPid by remember(four) { mutableStateOf(four.getOrNull(1)) }
    var activeWon by remember { mutableStateOf(true) }
    var schneider by remember { mutableStateOf(false) }
    var schwarz by remember { mutableStateOf(false) }
    var runners by remember { mutableIntStateOf(0) }
    var tariffCents by remember { mutableIntStateOf(10) }
    var isMussSpiel by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val balances = remember(version, four) { eng.balances() }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(four) { pid ->
                NexScoreBadge("${controller.playerName(pid)}: ${"%.2f€".format(balances[pid] ?: 0.0)}", if ((balances[pid] ?: 0.0) >= 0) NexScorePalette.Emerald else NexScorePalette.Rose)
            }
            item { NexScoreBadge("Stock: ${"%.2f€".format(eng.state.stock)}", NexScorePalette.Amber) }
            item { NexScoreBadge("Bock: ${eng.state.bockRoundsRemaining}", NexScorePalette.Cyan) }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { NexScoreFocusButton("Stock +10ct", { eng.updateStock(0.10); controller.bumpScoreboard() }, outlined = true) }
            item { NexScoreFocusButton("Stock -10ct", { eng.updateStock(-0.10); controller.bumpScoreboard() }, outlined = true) }
            item { NexScoreFocusButton("Bock +4", { eng.setBockRounds(eng.state.bockRoundsRemaining + 4); controller.bumpScoreboard() }, outlined = true) }
            item { NexScoreFocusButton(if (isMussSpiel) "Muss ON" else "Muss", { isMussSpiel = !isMussSpiel }, outlined = !isMussSpiel) }
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Amber) {
            Text("Tariff / Game Type", color = NexScorePalette.TextPrimary, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(SchafkopfGameType.entries) { gt ->
                    NexScoreFocusButton(gt.name, { gameType = gt }, outlined = gameType != gt)
                }
            }
            Text("Active Player", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(four) { pid -> NexScoreFocusButton(controller.playerName(pid), { activePid = pid }, outlined = activePid != pid) }
            }
            if (gameType == SchafkopfGameType.SAUSPIEL) {
                Text("Partner", color = NexScorePalette.TextSecondary, fontSize = 12.sp)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(four.filter { it != activePid }) { pid ->
                        NexScoreFocusButton(controller.playerName(pid), { partnerPid = pid }, outlined = partnerPid != pid)
                    }
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { NexScoreFocusButton(if (activeWon) "Won ✓" else "Lost ✗", { activeWon = !activeWon }, containerColor = if (activeWon) NexScorePalette.Emerald else NexScorePalette.Rose) }
                item { NexScoreFocusButton(if (schneider) "Schneider ON" else "Schneider", { schneider = !schneider }, outlined = !schneider) }
                item { NexScoreFocusButton(if (schwarz) "Schwarz ON" else "Schwarz", { schwarz = !schwarz }, outlined = !schwarz) }
                item { NexScoreFocusButton("Laufende: $runners", { runners = (runners + 1) % 5 }, outlined = runners == 0) }
                item { NexScoreFocusButton("${tariffCents}ct", { tariffCents = if (tariffCents >= 50) 10 else tariffCents + 10 }, outlined = true) }
            }
            NexScoreFocusButton("Add Schafkopf Round", {
                val pts = if (gameType == SchafkopfGameType.SAUSPIEL) {
                    val winPts = if (activeWon) 75 else 45
                    mapOf(activePid to winPts, (partnerPid ?: activePid) to 0)
                } else {
                    mapOf(activePid to if (activeWon) 75 else 45)
                }
                eng.addRound(SchafkopfRound(eng.state.rounds.size + 1, gameType, activePid, if (gameType == SchafkopfGameType.SAUSPIEL) partnerPid else null, pts, schneider, schwarz, runners, tariffCents, isMussSpiel = isMussSpiel))
                controller.bumpScoreboard()
            }, isTv = isTv, containerColor = NexScorePalette.Emerald)
        }
    }
}

@Composable
private fun KniffelScoreboardBody(controller: NexScoreController, ids: List<String>, version: Int, isTv: Boolean) {
    val eng = controller.kniffelEngine
    var activePid by remember(ids) { mutableStateOf(ids.first()) }
    if (activePid !in ids) activePid = ids.first()
    var editCat by remember { mutableStateOf<KniffelCategory?>(null) }
    var scoreInput by remember { mutableStateOf("") }
    val sheet = remember(version, activePid) { eng.state.playerSheets[activePid] ?: KniffelPlayerSheet() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ids) { pid ->
                NexScoreFocusButton("${controller.playerName(pid)}: ${eng.state.playerSheets[pid]?.totalScore ?: 0}", { activePid = pid }, isTv = isTv, outlined = pid != activePid)
            }
        }
        NexScorePanel(isTv = isTv, accentColor = NexScorePalette.Emerald) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Upper: ${sheet.upperSectionSum}/63", color = NexScorePalette.Cyan, fontWeight = FontWeight.Bold)
                Text("Bonus: +${sheet.upperSectionBonus}", color = if (sheet.upperSectionBonus > 0) NexScorePalette.Emerald else NexScorePalette.TextSecondary, fontWeight = FontWeight.Bold)
                Text("Total: ${sheet.totalScore}", color = NexScorePalette.Amber, fontWeight = FontWeight.ExtraBold)
            }
            KniffelCategory.entries.forEach { cat ->
                val recorded = sheet.scores[cat]
                Row(
                    modifier = Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.04f), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(cat.name.replace('_', ' '), color = if (cat.isUpper) NexScorePalette.TextPrimary else NexScorePalette.Cyan, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(recorded?.toString() ?: "—", color = NexScorePalette.Emerald, fontWeight = FontWeight.Bold, modifier = Modifier.padding(end = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        val quick = when (cat) {
                            KniffelCategory.FULL_HOUSE -> 25
                            KniffelCategory.SMALL_STRAIGHT -> 30
                            KniffelCategory.LARGE_STRAIGHT -> 40
                            KniffelCategory.KNIFFEL -> 50
                            else -> null
                        }
                        if (quick != null) NexScoreFocusButton("$quick", { eng.recordScore(activePid, cat, quick); controller.bumpScoreboard() })
                        NexScoreFocusButton("0", { eng.recordScore(activePid, cat, 0); controller.bumpScoreboard() }, outlined = true)
                        NexScoreFocusButton("Edit", { editCat = cat; scoreInput = recorded?.toString().orEmpty() }, outlined = true)
                    }
                }
            }
            editCat?.let { cat ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = scoreInput,
                        onValueChange = { if (it.all(Char::isDigit)) scoreInput = it },
                        label = { Text("Score for ${cat.name}") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = nexScoreTextFieldColors(),
                    )
                    NexScoreFocusButton("Save", {
                        eng.recordScore(activePid, cat, scoreInput.toIntOrNull() ?: 0)
                        editCat = null
                        controller.bumpScoreboard()
                    }, containerColor = NexScorePalette.Emerald)
                }
            }
            NexScoreFocusButton("Bonus Yahtzee/Kniffel +50 (${sheet.bonusKniffels})", { eng.addBonusKniffel(activePid); controller.bumpScoreboard() }, outlined = true, enabled = (sheet.scores[KniffelCategory.KNIFFEL] ?: 0) >= 50)
        }
    }
}

private fun currentScoreMap(gameId: String, c: NexScoreController, ids: List<String>): Map<String, Int> = when (gameId) {
    "wizard" -> c.wizardEngine.scores()
    "qwixx" -> c.qwixxEngine.scores()
    "schafkopf" -> ids.associateWith { c.schafkopfEngine.state.getPlayerBalanceCents(it) }
    "kniffel" -> c.kniffelEngine.scores()
    "arschloch" -> c.arschlochEngine.state.playerStates.mapValues { it.value.points }
    "darts" -> c.dartsEngine.remainingScores()
    "phase10" -> c.phase10Engine.state.playerStates.mapValues { it.value.totalScore }
    "romme" -> c.rommeEngine.scores()
    else -> c.genericEngine.state.playerTotals
}
