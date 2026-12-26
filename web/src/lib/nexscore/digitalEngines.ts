// SPDX-License-Identifier: GPL-3.0-only
import type { DigitalGameIdInput } from "./types";
import {
  KNIFFEL_ORDER,
  PHASE_GOALS,
  QWIXX_NUMBERS,
  buildArschlochDeck,
  buildPhase10Deck,
  buildRommeDeck,
  buildSchafkopfDeck,
  buildWizardDeck,
  calcKniffelCategoryScore,
  canCheckPhase,
  hasRommeMeld,
  makeRng,
  rollDie,
  type DigitalCard,
  type QwixxColor,
} from "./digitalDecks";
import { getLegalCardIds, performCardGameMove, resolveTrickWinner } from "./digitalCardEngines";
import { getLegalQwixxCells, performDiceGameMove, stepKniffelAi } from "./digitalDiceEngines";
import { normalizeDigitalGameId, pushLog, type DigitalGameState, type DigitalMove, type DigitalPlayerState } from "./digitalTypes";

export {
  QWIXX_NUMBERS,
  calcKniffelCategoryScore,
  getLegalCardIds,
  getLegalQwixxCells,
  normalizeDigitalGameId,
  resolveTrickWinner,
  type DigitalCard,
  type DigitalGameState,
  type DigitalMove,
  type DigitalPlayerState,
  type QwixxColor,
};

export function createDigitalGameState(
  rawId: DigitalGameIdInput,
  botCount = 3,
  difficulty: "easy" | "normal" | "hard" = "normal",
  seed = Date.now(),
): DigitalGameState {
  const gameId = normalizeDigitalGameId(rawId);
  const count = gameId === "schafkopf" ? 3 : Math.min(5, Math.max(1, botCount));
  const rand = makeRng(seed);
  const players: DigitalPlayerState[] = [
    { name: "You", score: 0, isBot: false, hand: [] },
    ...Array.from({ length: count }, (_, i) => ({ name: `Bot ${i + 1}`, score: 0, isBot: true, hand: [] })),
  ];
  let deck: DigitalCard[] = [];
  const discard: DigitalCard[] = [];
  let trumpSuit = "";
  let phaseLabel = "Play";
  let dice: number[] = [];
  let qwixxDice: DigitalGameState["qwixxDice"];
  let maxRounds: number | undefined;

  if (gameId === "wizard") {
    deck = buildWizardDeck(rand);
    maxRounds = Math.floor(60 / players.length);
    players.forEach((p) => { p.hand = deck.splice(0, 1); p.bid = undefined; p.tricks = 0; });
    const tc = deck.pop();
    trumpSuit = tc && tc.suit !== "N" && tc.suit !== "Z" ? tc.suit : "";
    phaseLabel = "Bid";
  } else if (gameId === "schafkopf") {
    deck = buildSchafkopfDeck(rand);
    players.forEach((p) => { p.hand = deck.splice(0, 8); p.tricks = 0; p.trickPoints = 0; });
    trumpSuit = "Herz";
    phaseLabel = "Bid Contract";
  } else if (gameId === "arschloch") {
    deck = buildArschlochDeck(rand);
    let idx = 0;
    while (deck.length > 0) {
      players[idx % players.length].hand.push(deck.pop()!);
      idx += 1;
    }
    players.forEach((p) => p.hand.sort((a, b) => a.value - b.value));
    phaseLabel = "Shed Cards";
  } else if (gameId === "kniffel") {
    players.forEach((p) => { p.kniffelCard = {}; p.kniffelBonusYahtzees = 0; });
    dice = Array.from({ length: 5 }, rollDie);
    phaseLabel = "Roll / Hold / Score";
  } else if (gameId === "qwixx") {
    players.forEach((p) => { p.qwixxRows = { red: [], yellow: [], green: [], blue: [] }; p.qwixxMisthrows = 0; });
    qwixxDice = { w1: rollDie(), w2: rollDie(), red: rollDie(), yellow: rollDie(), green: rollDie(), blue: rollDie() };
    phaseLabel = "White Sum / Color Cross";
  } else if (gameId === "romme") {
    deck = buildRommeDeck(rand);
    players.forEach((p) => { p.hand = deck.splice(0, 13); p.melded = false; p.meldPoints = 0; });
    discard.push(deck.pop()!);
    phaseLabel = "Draw";
  } else if (gameId === "phase10") {
    deck = buildPhase10Deck(rand);
    players.forEach((p) => { p.hand = deck.splice(0, 10); p.phase = 1; p.melded = false; });
    discard.push(deck.pop()!);
    phaseLabel = `Draw (Goal: ${PHASE_GOALS[1]})`;
  }

  return {
    gameId, round: 1, maxRounds, gameOver: false, turnIndex: 0, phaseLabel, difficulty, players, deck, discard,
    trick: [], trumpSuit, contract: gameId === "schafkopf" ? "sauspiel" : undefined,
    rufsauSuit: gameId === "schafkopf" ? "Eichel" : undefined, declarerIdx: 0, tableMelds: [],
    dice, heldDice: [false, false, false, false, false], rollsLeft: gameId === "kniffel" ? 2 : 0,
    qwixxDice, qwixxLocked: { red: false, yellow: false, green: false, blue: false }, whiteCrossed: false, whiteCrossedPlayers: [],
    log: [`Started ${gameId} with ${players.length} players.`],
  };
}

export function performDigitalHumanMove(state: DigitalGameState, move: DigitalMove): DigitalGameState {
  if (state.gameId === "kniffel" || state.gameId === "qwixx") {
    return performDiceGameMove(state, move);
  }
  return performCardGameMove(state, move);
}

export function stepDigitalAiTurn(state: DigitalGameState): DigitalGameState {
  if (state.gameOver) return state;
  const idx = state.turnIndex % state.players.length;
  const actor = state.players[idx];
  if (state.gameId === "wizard") {
    if (actor.bid === undefined) {
      const est = actor.hand.filter((c) => c.suit === "Z" || c.suit === state.trumpSuit || c.value >= 11).length;
      return performCardGameMove(state, { kind: "bid", value: Math.min(actor.hand.length, est) });
    }
    const legal = getLegalCardIds(state, idx);
    return legal[0] ? performCardGameMove(state, { kind: "play_card", cardId: legal[0] }) : state;
  }
  if (state.gameId === "schafkopf") {
    if (state.phaseLabel.startsWith("Bid")) {
      const trumps = actor.hand.filter((c) => c.rank === "O" || c.rank === "U" || c.suit === "Herz").length;
      return performCardGameMove(state, { kind: "declare_contract", contract: trumps >= 5 ? "solo_herz" : "sauspiel", rufsauSuit: "Eichel" });
    }
    const legal = getLegalCardIds(state, idx);
    return legal[0] ? performCardGameMove(state, { kind: "play_card", cardId: legal[0] }) : state;
  }
  if (state.gameId === "arschloch") {
    if (state.cardSwap && state.cardSwap.pending.length > 0) {
      const swap = state.cardSwap.pending[0];
      const from = state.players[swap.fromIdx];
      const sorted = [...from.hand].sort((a, b) => (swap.direction === "best" ? b.value - a.value : a.value - b.value));
      return performCardGameMove(state, { kind: "swap_card", cardIds: sorted.slice(0, swap.count).map((c) => c.id) });
    }
    const legal = getLegalCardIds(state, idx);
    return legal[0] ? performCardGameMove(state, { kind: "play_card", cardId: legal[0] }) : performCardGameMove(state, { kind: "pass" });
  }
  if (state.gameId === "kniffel") {
    return stepKniffelAi(state);
  }
  if (state.gameId === "qwixx") {
    for (const color of ["red", "yellow", "green", "blue"] as QwixxColor[]) {
      const cells = getLegalQwixxCells(state, idx, color);
      if (cells[0]) return performDiceGameMove(state, { kind: "qwixx_cross", color, value: cells[0].value, isWhite: cells[0].isWhite });
    }
    return performDiceGameMove(state, { kind: "qwixx_misthrow" });
  }
  let cur = state;
  if (cur.phaseLabel.startsWith("Draw")) {
    const useDiscard = cur.difficulty !== "easy" && cur.discard.length > 0 && cur.discard[cur.discard.length - 1].value <= 5;
    cur = performCardGameMove(cur, { kind: "draw", fromDiscard: useDiscard });
  }
  if (hasRommeMeld(cur.players[idx].hand) || canCheckPhase(cur.players[idx].hand, cur.players[idx].phase ?? 1)) {
    cur = performCardGameMove(cur, { kind: "meld" });
  }
  const drop = cur.players[idx].hand.reduce<DigitalCard | undefined>(
    (worst, c) => (!worst || (cur.difficulty === "hard" ? c.value > worst.value : true) ? c : worst),
    cur.players[idx].hand[cur.players[idx].hand.length - 1],
  );
  return drop ? performCardGameMove(cur, { kind: "discard", cardId: drop.id }) : pushLog(cur, `${actor.name} turn ended.`);
}

export { KNIFFEL_ORDER };
