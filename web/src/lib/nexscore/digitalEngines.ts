// SPDX-License-Identifier: GPL-3.0-only
import type { DigitalGameId, DigitalGameIdInput } from "./types";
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

export { QWIXX_NUMBERS, calcKniffelCategoryScore, type DigitalCard, type QwixxColor };

export interface DigitalPlayerState {
  name: string;
  score: number;
  isBot: boolean;
  hand: DigitalCard[];
  bid?: number;
  tricks?: number;
  phase?: number;
  melded?: boolean;
  finishedRank?: number;
  kniffelCard?: Record<string, number>;
  qwixxRows?: Record<QwixxColor, number[]>;
  qwixxMisthrows?: number;
}

export interface DigitalGameState {
  gameId: DigitalGameId;
  round: number;
  turnIndex: number;
  phaseLabel: string;
  difficulty: "easy" | "normal" | "hard";
  players: DigitalPlayerState[];
  deck: DigitalCard[];
  discard: DigitalCard[];
  trick: Array<{ playerIdx: number; card: DigitalCard }>;
  trumpSuit: string;
  contract?: "sauspiel" | "wenz" | "geier" | "solo";
  dice: number[];
  heldDice: boolean[];
  rollsLeft: number;
  qwixxDice?: { w1: number; w2: number; red: number; yellow: number; green: number; blue: number };
  qwixxLocked?: Record<QwixxColor, boolean>;
  whiteCrossed?: boolean;
  tableLeadCount?: number;
  tableLeadValue?: number;
  log: string[];
}

export type DigitalMove =
  | { kind: "bid"; value: number }
  | { kind: "play_card"; cardId: string }
  | { kind: "pass" }
  | { kind: "roll" }
  | { kind: "toggle_hold"; index: number }
  | { kind: "score_category"; category: string }
  | { kind: "qwixx_cross"; color: QwixxColor; value: number; isWhite: boolean }
  | { kind: "qwixx_misthrow" }
  | { kind: "draw"; fromDiscard?: boolean }
  | { kind: "meld" }
  | { kind: "discard"; cardId: string };

export function normalizeDigitalGameId(id: DigitalGameIdInput): DigitalGameId {
  return id.replace(/_digital$/, "") as DigitalGameId;
}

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

  if (gameId === "wizard") {
    deck = buildWizardDeck(rand);
    players.forEach((p) => { p.hand = deck.splice(0, 3); p.bid = undefined; p.tricks = 0; });
    trumpSuit = deck.pop()?.suit ?? "♠";
    phaseLabel = "Bid";
  } else if (gameId === "schafkopf") {
    deck = buildSchafkopfDeck(rand);
    players.forEach((p) => { p.hand = deck.splice(0, 8); p.tricks = 0; });
    trumpSuit = "Herz";
    phaseLabel = "Trick Play (Sauspiel)";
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
    players.forEach((p) => { p.kniffelCard = {}; });
    dice = Array.from({ length: 5 }, rollDie);
    phaseLabel = "Roll / Hold / Score";
  } else if (gameId === "qwixx") {
    players.forEach((p) => { p.qwixxRows = { red: [], yellow: [], green: [], blue: [] }; p.qwixxMisthrows = 0; });
    qwixxDice = { w1: rollDie(), w2: rollDie(), red: rollDie(), yellow: rollDie(), green: rollDie(), blue: rollDie() };
    phaseLabel = "White Sum / Color Cross";
  } else if (gameId === "romme") {
    deck = buildRommeDeck(rand);
    players.forEach((p) => { p.hand = deck.splice(0, 7); p.melded = false; });
    discard.push(deck.pop()!);
    phaseLabel = "Draw";
  } else if (gameId === "phase10") {
    deck = buildPhase10Deck(rand);
    players.forEach((p) => { p.hand = deck.splice(0, 8); p.phase = 1; p.melded = false; });
    discard.push(deck.pop()!);
    phaseLabel = `Draw (Goal: ${PHASE_GOALS[1]})`;
  }

  return {
    gameId, round: 1, turnIndex: 0, phaseLabel, difficulty, players, deck, discard,
    trick: [], trumpSuit, contract: gameId === "schafkopf" ? "sauspiel" : undefined,
    dice, heldDice: [false, false, false, false, false], rollsLeft: gameId === "kniffel" ? 2 : 0,
    qwixxDice, qwixxLocked: { red: false, yellow: false, green: false, blue: false }, whiteCrossed: false,
    log: [`Started ${gameId} with ${players.length} players.`],
  };
}

export function getLegalQwixxCells(state: DigitalGameState, playerIdx: number, color: QwixxColor): Array<{ value: number; isWhite: boolean }> {
  const d = state.qwixxDice;
  const p = state.players[playerIdx];
  if (!d || !p?.qwixxRows || state.qwixxLocked?.[color]) return [];
  const row = p.qwixxRows[color];
  const order = QWIXX_NUMBERS[color];
  const lastIdx = row.length > 0 ? order.indexOf(row[row.length - 1]) : -1;
  const whiteSum = d.w1 + d.w2;
  const colorDie = d[color];
  const out: Array<{ value: number; isWhite: boolean }> = [];
  for (let i = lastIdx + 1; i < order.length; i++) {
    const val = order[i];
    if (i === order.length - 1 && row.length < 5) continue;
    if (!state.whiteCrossed && val === whiteSum) out.push({ value: val, isWhite: true });
    else if (playerIdx === state.turnIndex % state.players.length && (val === d.w1 + colorDie || val === d.w2 + colorDie)) {
      out.push({ value: val, isWhite: false });
    }
  }
  return out;
}

export function getLegalCardIds(state: DigitalGameState, playerIdx: number): string[] {
  const p = state.players[playerIdx];
  if (!p) return [];
  if (state.gameId === "wizard") {
    const lead = state.trick.find((t) => t.card.suit !== "N")?.card.suit;
    if (!lead || lead === "Z") return p.hand.map((c) => c.id);
    const matching = p.hand.filter((c) => c.suit === lead || c.suit === "Z" || c.suit === "N");
    return (matching.length > 0 ? matching : p.hand).map((c) => c.id);
  }
  if (state.gameId === "schafkopf") {
    const isTrump = (c: DigitalCard) => c.rank === "O" || c.rank === "U" || c.suit === state.trumpSuit;
    const lead = state.trick[0]?.card;
    if (!lead) return p.hand.map((c) => c.id);
    if (isTrump(lead)) {
      const tr = p.hand.filter(isTrump);
      return (tr.length > 0 ? tr : p.hand).map((c) => c.id);
    }
    const follow = p.hand.filter((c) => !isTrump(c) && c.suit === lead.suit);
    return (follow.length > 0 ? follow : p.hand).map((c) => c.id);
  }
  if (state.gameId === "arschloch") {
    const minVal = state.tableLeadValue ?? 0;
    return p.hand.filter((c) => c.value > minVal).map((c) => c.id);
  }
  return p.hand.map((c) => c.id);
}

function resolveTrickWinner(state: DigitalGameState): number {
  const leadSuit = state.trick.find((t) => t.card.suit !== "N")?.card.suit ?? "";
  let best = state.trick[0];
  for (const t of state.trick.slice(1)) {
    const c = t.card;
    const b = best.card;
    if (state.gameId === "wizard") {
      if (b.suit === "Z") continue;
      if (c.suit === "Z" || (c.suit === state.trumpSuit && b.suit !== state.trumpSuit) || (c.suit === b.suit && c.value > b.value)) {
        best = t;
      }
    } else {
      const isTrump = (x: DigitalCard) => x.rank === "O" || x.rank === "U" || x.suit === state.trumpSuit;
      if (isTrump(c) && !isTrump(b)) best = t;
      else if (isTrump(c) && isTrump(b) && (c.rank === "O" && b.rank !== "O" ? true : c.rank === b.rank ? c.value > b.value : c.value > b.value)) best = t;
      else if (!isTrump(c) && !isTrump(b) && c.suit === leadSuit && (b.suit !== leadSuit || c.value > b.value)) best = t;
    }
  }
  return best.playerIdx;
}

function pushLog(state: DigitalGameState, line: string): DigitalGameState {
  return { ...state, log: [line, ...state.log].slice(0, 14) };
}

export function performDigitalHumanMove(state: DigitalGameState, move: DigitalMove): DigitalGameState {
  const idx = state.turnIndex % state.players.length;
  const players = state.players.map((p) => ({ ...p, hand: [...p.hand], kniffelCard: p.kniffelCard ? { ...p.kniffelCard } : undefined }));
  const actor = players[idx];
  if (!actor) return state;

  if (state.gameId === "wizard" && move.kind === "bid") {
    actor.bid = move.value;
    const nextTurn = (idx + 1) % players.length;
    const allBid = players.every((p) => p.bid !== undefined);
    return pushLog({ ...state, players, turnIndex: nextTurn, phaseLabel: allBid ? "Trick Play" : "Bid" }, `R${state.round} · ${actor.name} bid ${move.value}`);
  }

  if ((state.gameId === "wizard" || state.gameId === "schafkopf") && move.kind === "play_card") {
    const legal = getLegalCardIds(state, idx);
    if (!legal.includes(move.cardId)) return state;
    const cIdx = actor.hand.findIndex((c) => c.id === move.cardId);
    const [card] = actor.hand.splice(cIdx, 1);
    const trick = [...state.trick, { playerIdx: idx, card }];
    if (trick.length < players.length) {
      return pushLog({ ...state, players, trick, turnIndex: (idx + 1) % players.length }, `R${state.round} · ${actor.name} played ${card.label}`);
    }
    const winIdx = resolveTrickWinner({ ...state, trick });
    const pts = trick.reduce((s, t) => s + t.card.value, 0);
    players[winIdx].tricks = (players[winIdx].tricks ?? 0) + 1;
    if (state.gameId === "schafkopf") {
      players[winIdx].score += pts >= 20 ? 15 : 5;
      players[(winIdx + 1) % 4].score -= 5;
      players[(winIdx + 2) % 4].score -= pts >= 20 ? 5 : 0;
      players[(winIdx + 3) % 4].score -= pts >= 20 ? 5 : 0;
    }
    const roundOver = players.every((p) => p.hand.length === 0);
    if (roundOver && state.gameId === "wizard") {
      players.forEach((p) => {
        const b = p.bid ?? 0;
        const t = p.tricks ?? 0;
        p.score += b === t ? 20 + t * 10 : -Math.abs(b - t) * 10;
      });
      const fresh = createDigitalGameState("wizard", players.length - 1, state.difficulty, state.round * 997 + 13);
      fresh.players.forEach((fp, i) => { fp.score = players[i].score; fp.name = players[i].name; });
      fresh.round = state.round + 1;
      return pushLog(fresh, `R${state.round} complete · ${players[winIdx].name} won final trick!`);
    }
    return pushLog({ ...state, players, trick: [], turnIndex: winIdx }, `R${state.round} · ${players[winIdx].name} won trick (${card.label})`);
  }

  if (state.gameId === "arschloch") {
    if (move.kind === "pass") {
      return pushLog({ ...state, turnIndex: (idx + 1) % players.length, tableLeadValue: undefined }, `R${state.round} · ${actor.name} passed (table cleared)`);
    }
    if (move.kind === "play_card") {
      const legal = getLegalCardIds(state, idx);
      if (!legal.includes(move.cardId)) return state;
      const [card] = actor.hand.splice(actor.hand.findIndex((c) => c.id === move.cardId), 1);
      if (actor.hand.length === 0 && !actor.finishedRank) {
        actor.finishedRank = players.filter((p) => p.finishedRank).length + 1;
        actor.score += [2, 1, 0, -1, -2][(actor.finishedRank - 1) % 5];
      }
      return pushLog({ ...state, players, tableLeadValue: card.value, turnIndex: (idx + 1) % players.length }, `R${state.round} · ${actor.name} shed ${card.label}`);
    }
  }

  if (state.gameId === "kniffel") {
    if (move.kind === "toggle_hold") {
      const heldDice = state.heldDice.map((h, i) => (i === move.index ? !h : h));
      return { ...state, heldDice };
    }
    if (move.kind === "roll" && state.rollsLeft > 0) {
      const dice = state.dice.map((d, i) => (state.heldDice[i] ? d : rollDie()));
      return pushLog({ ...state, dice, rollsLeft: state.rollsLeft - 1 }, `${actor.name} rolled [${dice.join(",")}]`);
    }
    if (move.kind === "score_category" && actor.kniffelCard && !(move.category in actor.kniffelCard)) {
      const pts = calcKniffelCategoryScore(state.dice, move.category);
      actor.kniffelCard[move.category] = pts;
      const upper = ["ones", "twos", "threes", "fours", "fives", "sixes"].reduce((s, k) => s + (actor.kniffelCard?.[k] ?? 0), 0);
      const lower = Object.entries(actor.kniffelCard).filter(([k]) => !["ones", "twos", "threes", "fours", "fives", "sixes"].includes(k)).reduce((s, [, v]) => s + v, 0);
      actor.score = upper + (upper >= 63 ? 35 : 0) + lower;
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, turnIndex: nextTurn, round: nextTurn === 0 ? state.round + 1 : state.round,
        dice: Array.from({ length: 5 }, rollDie), heldDice: [false, false, false, false, false], rollsLeft: 2,
      }, `R${state.round} · ${actor.name} scored ${pts} in ${move.category}`);
    }
  }

  if (state.gameId === "qwixx") {
    if (move.kind === "qwixx_cross" && actor.qwixxRows) {
      const nextRows = { ...actor.qwixxRows, [move.color]: [...actor.qwixxRows[move.color], move.value] };
      actor.qwixxRows = nextRows;
      const locked = { ...(state.qwixxLocked ?? { red: false, yellow: false, green: false, blue: false }) };
      if ((move.color === "red" || move.color === "yellow") ? move.value === 12 : move.value === 2) locked[move.color] = true;
      const tri = (n: number) => (n * (n + 1)) / 2;
      actor.score = (Object.values(nextRows).reduce((s, r) => s + tri(r.length), 0)) - (actor.qwixxMisthrows ?? 0) * 5;
      if (move.isWhite) {
        return pushLog({ ...state, players, qwixxLocked: locked, whiteCrossed: true }, `R${state.round} · ${actor.name} crossed ${move.color} ${move.value} (white)`);
      }
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, qwixxLocked: locked, whiteCrossed: false, turnIndex: nextTurn,
        round: nextTurn === 0 ? state.round + 1 : state.round,
        qwixxDice: { w1: rollDie(), w2: rollDie(), red: rollDie(), yellow: rollDie(), green: rollDie(), blue: rollDie() },
      }, `R${state.round} · ${actor.name} crossed ${move.color} ${move.value}`);
    }
    if (move.kind === "qwixx_misthrow") {
      actor.qwixxMisthrows = (actor.qwixxMisthrows ?? 0) + 1;
      actor.score -= 5;
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, whiteCrossed: false, turnIndex: nextTurn,
        round: nextTurn === 0 ? state.round + 1 : state.round,
        qwixxDice: { w1: rollDie(), w2: rollDie(), red: rollDie(), yellow: rollDie(), green: rollDie(), blue: rollDie() },
      }, `R${state.round} · ${actor.name} took misthrow (-5)`);
    }
  }

  if (state.gameId === "romme" || state.gameId === "phase10") {
    const deck = [...state.deck];
    const discard = [...state.discard];
    if (move.kind === "draw") {
      const card = move.fromDiscard ? discard.pop() : deck.pop();
      if (card) actor.hand.push(card);
      return pushLog({ ...state, players, deck, discard, phaseLabel: "Meld / Discard" }, `R${state.round} · ${actor.name} drew ${card?.label ?? "card"}`);
    }
    if (move.kind === "meld") {
      const ok = state.gameId === "romme" ? hasRommeMeld(actor.hand) : canCheckPhase(actor.hand, actor.phase ?? 1);
      if (ok) {
        actor.melded = true;
        if (state.gameId === "phase10") actor.phase = Math.min(10, (actor.phase ?? 1) + 1);
        actor.hand = actor.hand.slice(0, Math.max(1, actor.hand.length - 3));
        return pushLog({ ...state, players }, `R${state.round} · ${actor.name} melded ${state.gameId === "phase10" ? "phase!" : "set!"}`);
      }
      return pushLog(state, `${actor.name}: no valid meld in hand yet.`);
    }
    if (move.kind === "discard") {
      const cIdx = actor.hand.findIndex((c) => c.id === move.cardId);
      if (cIdx < 0) return state;
      const [card] = actor.hand.splice(cIdx, 1);
      discard.push(card);
      if (state.gameId === "phase10" && actor.hand.length <= 2) {
        actor.score += actor.hand.reduce((s, c) => s + c.value, 0);
      }
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, deck, discard, turnIndex: nextTurn,
        round: nextTurn === 0 ? state.round + 1 : state.round, phaseLabel: "Draw",
      }, `R${state.round} · ${actor.name} discarded ${card.label}`);
    }
  }
  return state;
}

export function stepDigitalAiTurn(state: DigitalGameState): DigitalGameState {
  const idx = state.turnIndex % state.players.length;
  const actor = state.players[idx];
  if (state.gameId === "wizard") {
    if (actor.bid === undefined) return performDigitalHumanMove(state, { kind: "bid", value: Math.min(actor.hand.length, actor.hand.filter((c) => c.value >= 10).length) });
    const legal = getLegalCardIds(state, idx);
    return legal[0] ? performDigitalHumanMove(state, { kind: "play_card", cardId: legal[0] }) : state;
  }
  if (state.gameId === "schafkopf" || state.gameId === "arschloch") {
    const legal = getLegalCardIds(state, idx);
    return legal[0] ? performDigitalHumanMove(state, { kind: "play_card", cardId: legal[0] }) : performDigitalHumanMove(state, { kind: "pass" });
  }
  if (state.gameId === "kniffel") {
    const open = KNIFFEL_ORDER.filter((c) => !(c in (actor.kniffelCard ?? {})));
    if (open.length === 0) return pushLog(state, `${actor.name} finished Kniffel card!`);
    const best = open.reduce((b, c) => (calcKniffelCategoryScore(state.dice, c) > calcKniffelCategoryScore(state.dice, b) ? c : b), open[0]);
    return performDigitalHumanMove(state, { kind: "score_category", category: best });
  }
  if (state.gameId === "qwixx") {
    for (const color of ["red", "yellow", "green", "blue"] as QwixxColor[]) {
      const cells = getLegalQwixxCells(state, idx, color);
      if (cells[0]) return performDigitalHumanMove(state, { kind: "qwixx_cross", color, value: cells[0].value, isWhite: cells[0].isWhite });
    }
    return performDigitalHumanMove(state, { kind: "qwixx_misthrow" });
  }
  let cur = state;
  if (cur.phaseLabel.startsWith("Draw")) cur = performDigitalHumanMove(cur, { kind: "draw" });
  if (hasRommeMeld(cur.players[idx].hand) || canCheckPhase(cur.players[idx].hand, cur.players[idx].phase ?? 1)) {
    cur = performDigitalHumanMove(cur, { kind: "meld" });
  }
  const drop = cur.players[idx].hand[cur.players[idx].hand.length - 1];
  return drop ? performDigitalHumanMove(cur, { kind: "discard", cardId: drop.id }) : cur;
}
