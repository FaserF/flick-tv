// SPDX-License-Identifier: GPL-3.0-only
import { KNIFFEL_ORDER, QWIXX_NUMBERS, calcKniffelCategoryScore, rollDie } from "./digitalDecks";
import { clonePlayers, findWinnerIdx, pushLog, type DigitalGameState, type DigitalMove, type QwixxColor } from "./digitalTypes";

export function getLegalQwixxCells(
  state: DigitalGameState,
  playerIdx: number,
  color: QwixxColor,
): Array<{ value: number; isWhite: boolean }> {
  const d = state.qwixxDice;
  const p = state.players[playerIdx];
  if (!d || !p?.qwixxRows || state.qwixxLocked?.[color] || state.gameOver) return [];
  const row = p.qwixxRows[color];
  const order = QWIXX_NUMBERS[color];
  const lastIdx = row.length > 0 ? order.indexOf(row[row.length - 1]) : -1;
  const whiteSum = d.w1 + d.w2;
  const colorDie = d[color];
  const isActive = playerIdx === state.turnIndex % state.players.length;
  const alreadyWhite = (state.whiteCrossedPlayers ?? []).includes(playerIdx) || (isActive && state.whiteCrossed);
  const out: Array<{ value: number; isWhite: boolean }> = [];
  for (let i = lastIdx + 1; i < order.length; i++) {
    const val = order[i];
    if (i === order.length - 1 && row.length < 5) continue;
    if (!alreadyWhite && val === whiteSum) out.push({ value: val, isWhite: true });
    else if (isActive && (val === d.w1 + colorDie || val === d.w2 + colorDie)) out.push({ value: val, isWhite: false });
  }
  return out;
}

function scoreQwixxPlayer(rows: Record<QwixxColor, number[]>, locked: Record<QwixxColor, boolean>, misthrows: number): number {
  const tri = (n: number) => (n * (n + 1)) / 2;
  const total = (["red", "yellow", "green", "blue"] as QwixxColor[]).reduce((sum, color) => {
    const lockNum = color === "red" || color === "yellow" ? 12 : 2;
    const hasLockBonus = locked[color] && rows[color].includes(lockNum);
    return sum + tri(rows[color].length + (hasLockBonus ? 1 : 0));
  }, 0);
  return total - misthrows * 5;
}

export function performDiceGameMove(state: DigitalGameState, move: DigitalMove): DigitalGameState {
  if (state.gameOver) return state;
  const idx = state.turnIndex % state.players.length;
  const players = clonePlayers(state.players);
  const actor = players[idx];
  if (!actor) return state;

  if (state.gameId === "kniffel") {
    if (move.kind === "toggle_hold") {
      return { ...state, heldDice: state.heldDice.map((h, i) => (i === move.index ? !h : h)) };
    }
    if (move.kind === "roll" && state.rollsLeft > 0) {
      const dice = state.dice.map((d, i) => (state.heldDice[i] ? d : rollDie()));
      return pushLog({ ...state, dice, rollsLeft: state.rollsLeft - 1 }, `${actor.name} rolled [${dice.join(",")}]`);
    }
    if (move.kind === "score_category" && actor.kniffelCard && !(move.category in actor.kniffelCard)) {
      const isYahtzee = calcKniffelCategoryScore(state.dice, "kniffel") === 50;
      if (isYahtzee && (actor.kniffelCard.kniffel ?? 0) === 50) {
        actor.kniffelBonusYahtzees = (actor.kniffelBonusYahtzees ?? 0) + 1;
      }
      const pts = calcKniffelCategoryScore(state.dice, move.category);
      actor.kniffelCard[move.category] = pts;
      const upper = ["ones", "twos", "threes", "fours", "fives", "sixes"].reduce((s, k) => s + (actor.kniffelCard?.[k] ?? 0), 0);
      const lower = Object.entries(actor.kniffelCard)
        .filter(([k]) => !["ones", "twos", "threes", "fours", "fives", "sixes"].includes(k))
        .reduce((s, [, v]) => s + v, 0);
      actor.score = upper + (upper >= 63 ? 35 : 0) + lower + (actor.kniffelBonusYahtzees ?? 0) * 100;

      const allDone = players.every((p) => KNIFFEL_ORDER.every((c) => p.kniffelCard && c in p.kniffelCard));
      if (allDone) {
        const winnerIdx = findWinnerIdx(players);
        return pushLog({ ...state, players, gameOver: true, winnerIdx, phaseLabel: "Game Over" }, `Kniffel complete! ${players[winnerIdx].name} wins (${players[winnerIdx].score})!`);
      }
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, turnIndex: nextTurn, round: nextTurn === 0 ? state.round + 1 : state.round,
        dice: Array.from({ length: 5 }, rollDie), heldDice: [false, false, false, false, false], rollsLeft: 2,
      }, `R${state.round} · ${actor.name} scored ${pts} in ${move.category}`);
    }
  }

  if (state.gameId === "qwixx") {
    const locked = { ...(state.qwixxLocked ?? { red: false, yellow: false, green: false, blue: false }) };
    if (move.kind === "qwixx_cross") {
      const targetIdx = move.playerIdx ?? idx;
      const target = players[targetIdx];
      if (!target?.qwixxRows) return state;
      const legal = getLegalQwixxCells(state, targetIdx, move.color);
      if (!legal.some((l) => l.value === move.value && l.isWhite === move.isWhite)) return state;

      target.qwixxRows = { ...target.qwixxRows, [move.color]: [...target.qwixxRows[move.color], move.value] };
      const lockNum = move.color === "red" || move.color === "yellow" ? 12 : 2;
      if (move.value === lockNum) locked[move.color] = true;
      players.forEach((p) => { if (p.qwixxRows) p.score = scoreQwixxPlayer(p.qwixxRows, locked, p.qwixxMisthrows ?? 0); });

      const lockedCount = Object.values(locked).filter(Boolean).length;
      if (lockedCount >= 2) {
        const winnerIdx = findWinnerIdx(players);
        return pushLog({ ...state, players, qwixxLocked: locked, gameOver: true, winnerIdx, phaseLabel: "Game Over" }, `Qwixx over (2 rows locked)! ${players[winnerIdx].name} wins!`);
      }
      if (move.isWhite) {
        const crossedList = Array.from(new Set([...(state.whiteCrossedPlayers ?? []), targetIdx]));
        return pushLog({
          ...state, players, qwixxLocked: locked,
          whiteCrossed: targetIdx === idx ? true : state.whiteCrossed,
          whiteCrossedPlayers: crossedList,
        }, `R${state.round} · ${target.name} crossed ${move.color} ${move.value} (white)`);
      }
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, qwixxLocked: locked, whiteCrossed: false, whiteCrossedPlayers: [],
        turnIndex: nextTurn, round: nextTurn === 0 ? state.round + 1 : state.round,
        qwixxDice: { w1: rollDie(), w2: rollDie(), red: rollDie(), yellow: rollDie(), green: rollDie(), blue: rollDie() },
      }, `R${state.round} · ${target.name} crossed ${move.color} ${move.value}`);
    }
    if (move.kind === "qwixx_misthrow") {
      actor.qwixxMisthrows = (actor.qwixxMisthrows ?? 0) + 1;
      if (actor.qwixxRows) actor.score = scoreQwixxPlayer(actor.qwixxRows, locked, actor.qwixxMisthrows);
      if (actor.qwixxMisthrows >= 4) {
        const winnerIdx = findWinnerIdx(players);
        return pushLog({ ...state, players, gameOver: true, winnerIdx, phaseLabel: "Game Over" }, `Qwixx over (4 misthrows)! ${players[winnerIdx].name} wins!`);
      }
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, whiteCrossed: false, whiteCrossedPlayers: [],
        turnIndex: nextTurn, round: nextTurn === 0 ? state.round + 1 : state.round,
        qwixxDice: { w1: rollDie(), w2: rollDie(), red: rollDie(), yellow: rollDie(), green: rollDie(), blue: rollDie() },
      }, `R${state.round} · ${actor.name} took misthrow (-5)`);
    }
    if (move.kind === "qwixx_next_turn") {
      const nextTurn = (idx + 1) % players.length;
      return pushLog({
        ...state, players, whiteCrossed: false, whiteCrossedPlayers: [],
        turnIndex: nextTurn, round: nextTurn === 0 ? state.round + 1 : state.round,
        qwixxDice: { w1: rollDie(), w2: rollDie(), red: rollDie(), yellow: rollDie(), green: rollDie(), blue: rollDie() },
      }, `R${state.round} · Next dice rolled for ${players[nextTurn].name}`);
    }
  }
  return state;
}

export function stepKniffelAi(state: DigitalGameState): DigitalGameState {
  const idx = state.turnIndex % state.players.length;
  const actor = state.players[idx];
  const open = KNIFFEL_ORDER.filter((c) => !(c in (actor.kniffelCard ?? {})));
  if (open.length === 0) return pushLog(state, `${actor.name} finished Kniffel card!`);

  let cur = state;
  // Multi-roll difficulty-aware AI (easy: 0 rerolls, normal: 1 reroll, hard: up to 2 rerolls holding best freq)
  const maxRerolls = state.difficulty === "hard" ? 2 : state.difficulty === "normal" ? 1 : 0;
  for (let r = 0; r < maxRerolls && cur.rollsLeft > 0; r++) {
    const counts = new Map<number, number>();
    cur.dice.forEach((d) => counts.set(d, (counts.get(d) ?? 0) + 1));
    const bestFace = Array.from(counts.entries()).sort((a, b) => b[1] - a[1] || b[0] - a[0])[0]?.[0] ?? 6;
    if ((counts.get(bestFace) ?? 0) >= 5) break;
    cur = { ...cur, heldDice: cur.dice.map((d) => d === bestFace) };
    cur = performDiceGameMove(cur, { kind: "roll" });
  }
  const bestCat = open.reduce((b, c) => (calcKniffelCategoryScore(cur.dice, c) > calcKniffelCategoryScore(cur.dice, b) ? c : b), open[0]);
  return performDiceGameMove(cur, { kind: "score_category", category: bestCat });
}
