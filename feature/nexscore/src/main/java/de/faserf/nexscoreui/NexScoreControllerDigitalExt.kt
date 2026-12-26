// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.nexscoreui

import android.util.Log
import de.faserf.nexscore.digital.ArschlochPhase
import de.faserf.nexscore.digital.BavarianCard
import de.faserf.nexscore.digital.BavarianSuit
import de.faserf.nexscore.digital.BotDifficulty
import de.faserf.nexscore.digital.KniffelCategory
import de.faserf.nexscore.digital.Phase10Card
import de.faserf.nexscore.digital.Phase10GamePhase
import de.faserf.nexscore.digital.PlayingCard
import de.faserf.nexscore.digital.QwixxColor
import de.faserf.nexscore.digital.QwixxPhase
import de.faserf.nexscore.digital.RommeCard
import de.faserf.nexscore.digital.SchafkopfContract
import de.faserf.nexscore.digital.SchafkopfPhase
import de.faserf.nexscore.digital.WizardCard
import de.faserf.nexscore.digital.WizardPhase
import de.faserf.nexscore.sudoku.SudokuBotDifficulty
import de.faserf.nexscore.sudoku.SudokuDifficulty
import de.faserf.nexscore.sudoku.SudokuHintResult
import de.faserf.nexscore.sudoku.SudokuMultiplayerMode
import de.faserf.nexscore.sudoku.SudokuTheme
import de.faserf.nexscore.sudoku.SudokuVariant
import kotlinx.coroutines.flow.update

/** Digital AI-bot & human play extensions keeping [NexScoreController] compact (<= 500 lines). */
fun NexScoreController.setBotDifficulty(difficulty: BotDifficulty) = _state.update { it.copy(botDifficulty = difficulty) }
fun NexScoreController.setDigitalBotCount(count: Int) = _state.update { it.copy(digitalBotCount = count.coerceIn(1, 5)) }
fun NexScoreController.digitalScores(gameId: String): Map<String, Int> = NexScoreControllerOps.digitalScoreMap(this, gameId)
internal fun NexScoreController.bumpDigital() = _state.update { it.copy(digitalVersion = it.digitalVersion + 1) }

fun NexScoreController.startDigitalGame(gameId: String) {
    val count = state.value.digitalBotCount + 1
    when (gameId) {
        "wizard_digital" -> wizardDigitalState = wizardDigital.initializeGame(NexScoreControllerOps.digitalRoster(this, count, 3, 6), totalRounds = 5)
        "qwixx_digital" -> qwixxDigitalState = qwixxDigital.rollDice(qwixxDigital.initializeGame(NexScoreControllerOps.digitalRoster(this, count, 2, 5)))
        "kniffel_digital" -> kniffelDigitalState = kniffelDigital.rollDice(kniffelDigital.initializeGame(NexScoreControllerOps.digitalRoster(this, count, 1, 6)))
        "arschloch_digital" -> arschlochDigitalState = arschlochDigital.initializeGame(NexScoreControllerOps.digitalRoster(this, count, 3, 8))
        "phase10_digital" -> phase10DigitalState = phase10Digital.initializeGame(NexScoreControllerOps.digitalRoster(this, count, 2, 6))
        "romme_digital" -> rommeDigitalState = rommeDigital.initializeGame(NexScoreControllerOps.digitalRoster(this, count, 2, 6))
        "schafkopf_digital" -> schafkopfDigitalState = schafkopfDigital.initializeGame(NexScoreControllerOps.digitalRoster(this, 4, 4, 4))
    }
    bumpDigital()
}

fun NexScoreController.playBotTurn(gameId: String) {
    val diff = state.value.botDifficulty
    when (gameId) {
        "wizard_digital" -> wizardDigitalState = wizardDigitalState?.let { NexScoreDigitalActions.stepWizardBot(this, it, diff) }
        "qwixx_digital" -> qwixxDigitalState = qwixxDigitalState?.let { NexScoreDigitalActions.stepQwixxBot(this, it, diff) }
        "kniffel_digital" -> kniffelDigitalState = kniffelDigitalState?.let { NexScoreDigitalActions.stepKniffelBot(this, it, diff) }
        "arschloch_digital" -> arschlochDigitalState = arschlochDigitalState?.let { NexScoreDigitalActions.stepArschlochBot(this, it, diff) }
        "phase10_digital" -> phase10DigitalState = phase10DigitalState?.let { NexScoreDigitalActions.stepPhase10Bot(this, it, diff) }
        "romme_digital" -> rommeDigitalState = rommeDigitalState?.let { NexScoreDigitalActions.stepRommeBot(this, it, diff) }
        "schafkopf_digital" -> schafkopfDigitalState = schafkopfDigitalState?.let { NexScoreDigitalActions.stepSchafkopfBot(this, it, diff) }
    }
    bumpDigital()
}

fun NexScoreController.wizardHumanBid(bid: Int) { wizardDigitalState?.let { st -> NexScoreDigitalActions.playHumanWizardBid(this, st, bid)?.let { wizardDigitalState = it; bumpDigital() } } }
fun NexScoreController.wizardHumanPlayCard(card: WizardCard) { wizardDigitalState?.let { st -> NexScoreDigitalActions.playHumanWizardCard(this, st, card)?.let { wizardDigitalState = it; bumpDigital() } } }
fun NexScoreController.wizardNextRound() { wizardDigitalState?.let { if (it.phase == WizardPhase.SCORING) { wizardDigitalState = wizardDigital.startNextRound(it); bumpDigital() } } }
fun NexScoreController.qwixxHumanCrossWhite(color: QwixxColor) { qwixxDigitalState?.let { st -> NexScoreDigitalActions.playHumanQwixxWhite(this, st, color)?.let { qwixxDigitalState = it; bumpDigital() } } }
fun NexScoreController.qwixxHumanCrossColor(color: QwixxColor, sum: Int) { qwixxDigitalState?.let { st -> NexScoreDigitalActions.playHumanQwixxColor(this, st, color, sum)?.let { qwixxDigitalState = it; bumpDigital() } } }
fun NexScoreController.qwixxHumanSkip() { qwixxDigitalState?.let { qwixxDigitalState = qwixxDigital.skipPhase(it); bumpDigital() } }
fun NexScoreController.qwixxHumanEndTurn() { qwixxDigitalState?.let { qwixxDigitalState = qwixxDigital.endTurn(it); bumpDigital() } }
fun NexScoreController.qwixxHumanRoll() { qwixxDigitalState?.let { if (it.phase == QwixxPhase.ROLLING) { qwixxDigitalState = qwixxDigital.rollDice(it); bumpDigital() } } }
fun NexScoreController.kniffelHumanRoll() { kniffelDigitalState?.let { if (it.rollsLeft > 0) { kniffelDigitalState = kniffelDigital.rollDice(it); bumpDigital() } } }
fun NexScoreController.kniffelHumanToggleHold(idx: Int) { kniffelDigitalState?.let { st -> NexScoreDigitalActions.playHumanKniffelHold(this, st, idx)?.let { kniffelDigitalState = it; bumpDigital() } } }
fun NexScoreController.kniffelHumanScore(cat: KniffelCategory) { kniffelDigitalState?.let { st -> NexScoreDigitalActions.playHumanKniffelScore(this, st, cat)?.let { kniffelDigitalState = it; bumpDigital() } } }
fun NexScoreController.arschlochHumanPlay(cards: List<PlayingCard>) { arschlochDigitalState?.let { st -> NexScoreDigitalActions.playHumanArschloch(this, st, cards)?.let { arschlochDigitalState = it; bumpDigital() } } }
fun NexScoreController.arschlochHumanPass() { arschlochDigitalState?.let { if (it.currentPileRank > 0) { arschlochDigitalState = arschlochDigital.pass(it, it.currentPlayerId); bumpDigital() } } }
fun NexScoreController.arschlochNextRound() { arschlochDigitalState?.let { if (it.phase == ArschlochPhase.ROUND_END) { arschlochDigitalState = arschlochDigital.startNextRoundWithSwapPhase(it); bumpDigital() } } }
fun NexScoreController.arschlochSubmitSwap(fromPlayerId: String, cards: List<PlayingCard>) { arschlochDigitalState?.let { st -> NexScoreDigitalActions.submitArschlochSwap(this, st, fromPlayerId, cards)?.let { arschlochDigitalState = it; bumpDigital() } } }
fun NexScoreController.arschlochAutoSwap() { arschlochDigitalState?.let { if (it.phase == ArschlochPhase.CARD_SWAP) { arschlochDigitalState = arschlochDigital.autoCompletePendingSwaps(it); bumpDigital() } } }
fun NexScoreController.phase10HumanDrawPile() { phase10DigitalState?.let { runCatching { phase10Digital.drawFromPile(it, it.currentPlayerId) }.getOrNull()?.let { next -> phase10DigitalState = next; bumpDigital() } } }
fun NexScoreController.phase10HumanDrawDiscard() { phase10DigitalState?.let { runCatching { phase10Digital.drawFromDiscard(it, it.currentPlayerId) }.getOrNull()?.let { next -> phase10DigitalState = next; bumpDigital() } } }
fun NexScoreController.phase10HumanLayPhase() { phase10DigitalState?.let { st -> val ps = st.playerStates[st.currentPlayerId] ?: return; val m = phase10Digital.findPhaseGroups(ps.hand, ps.currentPhase) ?: return; runCatching { phase10Digital.layDownPhase(st, st.currentPlayerId, m) }.getOrNull()?.let { phase10DigitalState = it; bumpDigital() } } }
fun NexScoreController.phase10HumanDiscard(card: Phase10Card) { phase10DigitalState?.let { st -> NexScoreDigitalActions.playHumanPhase10Discard(this, st, card)?.let { phase10DigitalState = it; bumpDigital() } } }
fun NexScoreController.phase10NextRound() { phase10DigitalState?.let { if (it.phase == Phase10GamePhase.ROUND_END) { phase10DigitalState = phase10Digital.startNextRound(it); bumpDigital() } } }
fun NexScoreController.rommeHumanDrawPile() { rommeDigitalState?.let { runCatching { rommeDigital.drawFromPile(it, it.currentPlayerId) }.getOrNull()?.let { next -> rommeDigitalState = next; bumpDigital() } } }
fun NexScoreController.rommeHumanDrawDiscard() { rommeDigitalState?.let { runCatching { rommeDigital.drawFromDiscard(it, it.currentPlayerId) }.getOrNull()?.let { next -> rommeDigitalState = next; bumpDigital() } } }
fun NexScoreController.rommeHumanMeldAuto() { rommeDigitalState?.let { st -> val ps = st.playerStates[st.currentPlayerId] ?: return; val c = rommeDigital.findCandidateMelds(ps.hand); if (c.isEmpty()) return; runCatching { rommeDigital.meldGroups(st, st.currentPlayerId, c) }.getOrNull()?.let { rommeDigitalState = it; bumpDigital() } } }
fun NexScoreController.rommeHumanDiscard(card: RommeCard) { rommeDigitalState?.let { st -> NexScoreDigitalActions.playHumanRommeDiscard(this, st, card)?.let { rommeDigitalState = it; bumpDigital() } } }
fun NexScoreController.schafkopfHumanContract(contract: SchafkopfContract, suit: BavarianSuit? = null) { schafkopfDigitalState?.let { st -> NexScoreDigitalActions.playHumanSchafkopfContract(this, st, contract, suit)?.let { schafkopfDigitalState = it; bumpDigital() } } }
fun NexScoreController.schafkopfHumanPlayCard(card: BavarianCard) { schafkopfDigitalState?.let { st -> NexScoreDigitalActions.playHumanSchafkopfCard(this, st, card)?.let { schafkopfDigitalState = it; bumpDigital() } } }
fun NexScoreController.schafkopfNextRound() { schafkopfDigitalState?.let { if (it.phase == SchafkopfPhase.SCORING) { schafkopfDigitalState = schafkopfDigital.startNextRound(it); bumpDigital() } } }

// --- Sudoku Multiplayer & Aux Extensions ---
fun NexScoreController.startSudokuMultiplayer(variant: SudokuVariant = SudokuVariant.STANDARD_9X9, difficulty: SudokuDifficulty = SudokuDifficulty.EASY, mode: SudokuMultiplayerMode = SudokuMultiplayerMode.COOP, vsBots: Boolean = true, botDiff: SudokuBotDifficulty = SudokuBotDifficulty.MEDIUM) {
    val mp = NexScoreControllerOps.buildMultiplayerSudoku(this, variant, difficulty, mode, vsBots, botDiff)
    _state.update { it.copy(sudokuMultiplayer = mp, sudoku = mp.board, sudokuVersion = it.sudokuVersion + 1) }
}
fun NexScoreController.sudokuMultiplayerPlace(row: Int, col: Int, value: Int) {
    val mp = state.value.sudokuMultiplayer ?: return
    val pid = mp.activePlayerId ?: mp.players.first().playerId
    val next = sudokuMultiplayerEngine.placeMove(mp, pid, row, col, value)
    _state.update { it.copy(sudokuMultiplayer = next, sudoku = next.board, sudokuVersion = it.sudokuVersion + 1) }
    roomClient.sendSudokuCellClaim(row, col, value)
    if (next.isFinished) triggerConfetti()
}
fun NexScoreController.sudokuMultiplayerStepBot() {
    val mp = state.value.sudokuMultiplayer ?: return
    val bot = mp.players.firstOrNull { it.isBot } ?: return
    val next = sudokuMultiplayerEngine.stepBotMove(mp, bot.playerId)
    _state.update { it.copy(sudokuMultiplayer = next, sudoku = next.board, sudokuVersion = it.sudokuVersion + 1) }
    if (next.isFinished) triggerConfetti()
}
internal fun NexScoreController.applyRemoteSudokuCellClaim(row: Int, col: Int, value: Int, playerId: String, release: Boolean) {
    val mp = state.value.sudokuMultiplayer ?: return
    if (release || value <= 0) return
    runCatching { sudokuMultiplayerEngine.placeMove(mp, playerId, row, col, value) }
        .onSuccess { next -> _state.update { it.copy(sudokuMultiplayer = next, sudoku = next.board, sudokuVersion = it.sudokuVersion + 1) } }
        .onFailure { err -> Log.w("NexScoreController", "Ignored remote cell claim: ${err.message}") }
}
fun NexScoreController.selectSudokuCell(row: Int, col: Int) = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(selectedRow = row, selectedCol = col)) }
fun NexScoreController.toggleSudokuNotes() = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(notesMode = !cur.sudoku.notesMode)) }
fun NexScoreController.setSudokuTheme(theme: SudokuTheme) = _state.update { cur -> cur.copy(sudoku = cur.sudoku?.copy(theme = theme)) }
fun NexScoreController.inputSudokuDigit(digit: Int) {
    if (state.value.sudokuMultiplayer != null && digit > 0) {
        val b = state.value.sudoku ?: return
        val r = b.selectedRow ?: return; val c = b.selectedCol ?: return
        sudokuMultiplayerPlace(r, c, digit); return
    }
    var save = false
    _state.update { cur ->
        val (next, finished) = sudokuOps.applyDigit(cur, digit)
        save = finished
        val board = next.sudoku
        val solved = board != null && board.grid.all { it.currentValue == it.value }
        val lvl = board?.campaignLevelId
        val nextCamp = if (solved && lvl != null) {
            val prev = cur.campaignProgress[lvl]
            val best = if (prev == null || prev.bestTimeSeconds == 0) board.timeSeconds else minOf(prev.bestTimeSeconds, board.timeSeconds)
            cur.campaignProgress + (lvl to CampaignLevelProgress(lvl, true, best))
        } else cur.campaignProgress
        if (solved) NexScoreSfx.playWin(cur.sfxEnabled)
        next.copy(campaignProgress = nextCamp, confettiTrigger = if (solved) cur.confettiTrigger + 1 else cur.confettiTrigger)
    }
    if (save) saveToDisk()
}
fun NexScoreController.undoSudoku() = _state.update(sudokuOps::undo)
fun NexScoreController.redoSudoku() = _state.update(sudokuOps::redo)
fun NexScoreController.tickSudokuTimer() = _state.update(sudokuOps::tick)
fun NexScoreController.requestSudokuHint(): SudokuHintResult? = state.value.sudoku?.let { b ->
    sudokuOps.findHint(b)?.also { h -> _state.update { it.copy(sudoku = b.copy(hasUsedHint = true, highlightedHintCell = h.cellIndex, lastHint = h.hint), sudokuHint = h) } }
}
fun NexScoreController.encodeSudokuShare(): String? = sudokuOps.encode(state.value.sudoku)
fun NexScoreController.importSudokuShare(code: String): Boolean = sudokuOps.decode(code)?.let { d ->
    _state.update { it.copy(sudoku = d, sudokuMultiplayer = null, sudokuHint = null, sudokuCanUndo = false, sudokuCanRedo = false, statusMessage = "Imported shared puzzle") }; true
} ?: false
