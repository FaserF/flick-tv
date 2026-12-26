// SPDX-License-Identifier: GPL-3.0-only
import {
  buildArschlochDeck,
  buildPhase10Deck,
  buildRommeDeck,
  buildSchafkopfDeck,
  buildWizardDeck,
  canCheckPhase,
  canLayOffCard,
  findRommeMelds,
  getSchafkopfPlainPower,
  getSchafkopfTrumpPower,
  getSchafkopfTrumpSuit,
  isSchafkopfTrump,
  makeRng,
  reshuffleDiscardIntoDeck,
} from "./digitalDecks";
import {
  clonePlayers,
  findWinnerIdx,
  pushLog,
  type DigitalCard,
  type DigitalGameState,
  type DigitalMove,
  type SchafkopfContract,
  type TableMeld,
} from "./digitalTypes";

export function createWizardState(state: DigitalGameState, round: number, seed: number): DigitalGameState {
  const maxRounds = Math.floor(60 / state.players.length);
  const deck = buildWizardDeck(makeRng(seed));
  const players = clonePlayers(state.players);
  players.forEach((p) => { p.hand = deck.splice(0, Math.min(round, maxRounds)); p.bid = undefined; p.tricks = 0; });
  const trumpCard = deck.pop();
  const trumpSuit = trumpCard && trumpCard.suit !== "N" && trumpCard.suit !== "Z" ? trumpCard.suit : "";
  return { ...state, round, maxRounds, players, deck, trick: [], trumpSuit, turnIndex: (round - 1) % players.length, phaseLabel: "Bid" };
}

export function createSchafkopfState(state: DigitalGameState, handNum: number, seed: number): DigitalGameState {
  const deck = buildSchafkopfDeck(makeRng(seed));
  const players = clonePlayers(state.players);
  players.forEach((p) => { p.hand = deck.splice(0, 8); p.tricks = 0; p.trickPoints = 0; });
  return {
    ...state, round: handNum, schafkopfHand: handNum, players, deck, trick: [],
    contract: "sauspiel", declarerIdx: 0, partnerIdx: undefined, rufsauSuit: "Eichel",
    trumpSuit: getSchafkopfTrumpSuit("sauspiel"), turnIndex: (handNum - 1) % 4, phaseLabel: "Bid Contract",
  };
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
    const contract = state.contract ?? "sauspiel";
    const lead = state.trick[0]?.card;
    if (!lead) return p.hand.map((c) => c.id);
    if (isSchafkopfTrump(lead, contract)) {
      const tr = p.hand.filter((c) => isSchafkopfTrump(c, contract));
      return (tr.length > 0 ? tr : p.hand).map((c) => c.id);
    }
    const follow = p.hand.filter((c) => !isSchafkopfTrump(c, contract) && c.suit === lead.suit);
    return (follow.length > 0 ? follow : p.hand).map((c) => c.id);
  }
  if (state.gameId === "arschloch") {
    const minVal = state.tableLeadValue ?? 0;
    const minCnt = state.tableLeadCount ?? 1;
    const byVal = new Map<number, DigitalCard[]>();
    p.hand.forEach((c) => byVal.set(c.value, [...(byVal.get(c.value) ?? []), c]));
    return p.hand.filter((c) => c.value > minVal && (byVal.get(c.value)?.length ?? 0) >= minCnt).map((c) => c.id);
  }
  return p.hand.map((c) => c.id);
}

/** Fix Wizard Jester bug (all-Jesters -> first Jester wins) & Schafkopf O > U > Herz ranking. */
export function resolveTrickWinner(state: DigitalGameState): number {
  if (state.trick.length === 0) return 0;
  if (state.gameId === "wizard") {
    const firstWizard = state.trick.find((t) => t.card.suit === "Z");
    if (firstWizard) return firstWizard.playerIdx;
    const firstReal = state.trick.find((t) => t.card.suit !== "N");
    if (!firstReal) return state.trick[0].playerIdx; // All Jesters: first played Jester wins
    const leadSuit = firstReal.card.suit;
    let best = firstReal;
    for (const t of state.trick) {
      if (t.card.suit === "N") continue;
      const tTrump = Boolean(state.trumpSuit) && t.card.suit === state.trumpSuit;
      const bTrump = Boolean(state.trumpSuit) && best.card.suit === state.trumpSuit;
      if (tTrump && !bTrump) best = t;
      else if (tTrump === bTrump && t.card.suit === (tTrump ? state.trumpSuit : leadSuit) && t.card.value > best.card.value) best = t;
    }
    return best.playerIdx;
  }
  const contract = state.contract ?? "sauspiel";
  const leadSuit = state.trick[0].card.suit;
  let best = state.trick[0];
  for (const t of state.trick.slice(1)) {
    const cT = getSchafkopfTrumpPower(t.card, contract);
    const bT = getSchafkopfTrumpPower(best.card, contract);
    if (cT > bT) best = t;
    else if (cT === 0 && bT === 0 && t.card.suit === leadSuit && (best.card.suit !== leadSuit || getSchafkopfPlainPower(t.card) > getSchafkopfPlainPower(best.card))) {
      best = t;
    }
  }
  return best.playerIdx;
}

function nextActiveArschlochTurn(players: DigitalGameState["players"], fromIdx: number): number {
  for (let step = 1; step <= players.length; step++) {
    const cand = (fromIdx + step) % players.length;
    if (!players[cand].finishedRank && players[cand].hand.length > 0) return cand;
  }
  return fromIdx;
}

export function performCardGameMove(state: DigitalGameState, move: DigitalMove): DigitalGameState {
  if (state.gameOver) return state;
  const idx = state.turnIndex % state.players.length;
  const players = clonePlayers(state.players);
  const actor = players[idx];
  if (!actor) return state;

  if (state.gameId === "wizard") {
    if (move.kind === "bid") {
      actor.bid = move.value;
      const allBid = players.every((p) => p.bid !== undefined);
      return pushLog({ ...state, players, turnIndex: (idx + 1) % players.length, phaseLabel: allBid ? "Trick Play" : "Bid" }, `R${state.round} · ${actor.name} bid ${move.value}`);
    }
    if (move.kind === "play_card" && state.phaseLabel === "Trick Play") {
      if (!getLegalCardIds(state, idx).includes(move.cardId)) return state;
      const [card] = actor.hand.splice(actor.hand.findIndex((c) => c.id === move.cardId), 1);
      const trick = [...state.trick, { playerIdx: idx, card }];
      if (trick.length < players.length) return pushLog({ ...state, players, trick, turnIndex: (idx + 1) % players.length }, `R${state.round} · ${actor.name} played ${card.label}`);
      const winIdx = resolveTrickWinner({ ...state, trick });
      players[winIdx].tricks = (players[winIdx].tricks ?? 0) + 1;
      if (players.every((p) => p.hand.length === 0)) {
        players.forEach((p) => { const b = p.bid ?? 0; const t = p.tricks ?? 0; p.score += b === t ? 20 + t * 10 : -Math.abs(b - t) * 10; });
        const maxR = state.maxRounds ?? Math.floor(60 / players.length);
        if (state.round >= maxR) {
          const winnerIdx = findWinnerIdx(players);
          return pushLog({ ...state, players, trick: [], gameOver: true, winnerIdx, phaseLabel: "Game Over" }, `Wizard complete! ${players[winnerIdx].name} wins!`);
        }
        return pushLog(createWizardState({ ...state, players }, state.round + 1, state.round * 997 + 13), `R${state.round} complete · ${players[winIdx].name} won final trick!`);
      }
      return pushLog({ ...state, players, trick: [], turnIndex: winIdx }, `R${state.round} · ${players[winIdx].name} won trick (${card.label})`);
    }
  }

  if (state.gameId === "schafkopf") {
    if (move.kind === "declare_contract") {
      const contract: SchafkopfContract = move.contract;
      const rufsauSuit = contract === "sauspiel" ? (move.rufsauSuit ?? "Eichel") : undefined;
      const partnerIdx = contract === "sauspiel" && rufsauSuit
        ? players.findIndex((p, pi) => pi !== idx && p.hand.some((c) => c.suit === rufsauSuit && c.rank === "A"))
        : undefined;
      return pushLog({
        ...state, players, contract, declarerIdx: idx, rufsauSuit,
        partnerIdx: partnerIdx !== undefined && partnerIdx >= 0 ? partnerIdx : undefined,
        trumpSuit: getSchafkopfTrumpSuit(contract), phaseLabel: `Trick Play (${contract})`,
      }, `H${state.round} · ${actor.name} called ${contract}${rufsauSuit ? ` (${rufsauSuit} Ass)` : ""}`);
    }
    if (move.kind === "play_card") {
      if (!getLegalCardIds(state, idx).includes(move.cardId)) return state;
      const [card] = actor.hand.splice(actor.hand.findIndex((c) => c.id === move.cardId), 1);
      const trick = [...state.trick, { playerIdx: idx, card }];
      if (trick.length < 4) return pushLog({ ...state, players, trick, turnIndex: (idx + 1) % 4, phaseLabel: state.phaseLabel.startsWith("Bid") ? `Trick Play (${state.contract})` : state.phaseLabel }, `H${state.round} · ${actor.name} played ${card.label}`);
      const winIdx = resolveTrickWinner({ ...state, trick });
      const augen = trick.reduce((s, t) => s + t.card.value, 0);
      players[winIdx].tricks = (players[winIdx].tricks ?? 0) + 1;
      players[winIdx].trickPoints = (players[winIdx].trickPoints ?? 0) + augen;
      if (players.every((p) => p.hand.length === 0)) {
        const contract = state.contract ?? "sauspiel";
        const decl = state.declarerIdx ?? 0;
        const part = state.partnerIdx;
        if (contract === "ramsch") {
          const loser = players.reduce((b, p, i) => ((p.trickPoints ?? 0) > (players[b].trickPoints ?? 0) ? i : b), 0);
          players.forEach((p, i) => { p.score += i === loser ? -30 : 10; });
        } else {
          const teamAugen = (players[decl].trickPoints ?? 0) + (part !== undefined && part !== decl ? (players[part].trickPoints ?? 0) : 0);
          const won = teamAugen >= 61;
          const base = contract === "sauspiel" ? 10 : contract === "wenz" || contract === "geier" ? 20 : 50;
          const unit = (won ? 1 : -1) * (base + (teamAugen >= 91 || teamAugen <= 30 ? 10 : 0) + (teamAugen === 120 || teamAugen === 0 ? 10 : 0));
          players.forEach((p, i) => {
            if (part !== undefined && part !== decl) p.score += i === decl || i === part ? unit : -unit;
            else p.score += i === decl ? unit * 3 : -unit;
          });
        }
        return pushLog(createSchafkopfState({ ...state, players }, state.round + 1, state.round * 733 + 19), `H${state.round} settled (120 Augen). Next hand dealt.`);
      }
      return pushLog({ ...state, players, trick: [], turnIndex: winIdx }, `H${state.round} · ${players[winIdx].name} took ${augen} Augen`);
    }
  }

  if (state.gameId === "arschloch") {
    if (move.kind === "swap_card" && state.cardSwap && state.cardSwap.pending.length > 0) {
      const swap = state.cardSwap.pending[0];
      const from = players[swap.fromIdx];
      const to = players[swap.toIdx];
      const chosen = from.hand.filter((c) => move.cardIds.includes(c.id)).slice(0, swap.count);
      if (chosen.length === swap.count) {
        const chosenSet = new Set(chosen.map((c) => c.id));
        from.hand = from.hand.filter((c) => !chosenSet.has(c.id));
        to.hand = [...to.hand, ...chosen].sort((a, b) => a.value - b.value);
        const rest = state.cardSwap.pending.slice(1);
        return pushLog({ ...state, players, cardSwap: rest.length > 0 ? { pending: rest } : undefined, phaseLabel: rest.length > 0 ? "Card Swap" : "Shed Cards" }, `${from.name} swapped ${chosen.length} card(s) to ${to.name}`);
      }
      return state;
    }
    if (move.kind === "pass") {
      const activeCount = players.filter((p) => !p.finishedRank && p.hand.length > 0).length;
      const passes = (state.consecutivePasses ?? 0) + 1;
      const nextTurn = nextActiveArschlochTurn(players, idx);
      if (passes >= Math.max(1, activeCount - 1) || nextTurn === state.lastPlayedBy) {
        return pushLog({ ...state, turnIndex: nextTurn, tableLeadValue: undefined, tableLeadCount: undefined, consecutivePasses: 0 }, `R${state.round} · Table cleared! ${players[nextTurn].name} leads.`);
      }
      return pushLog({ ...state, turnIndex: nextTurn, consecutivePasses: passes }, `R${state.round} · ${actor.name} passed`);
    }
    if (move.kind === "play_card") {
      const reqIds = move.cardIds && move.cardIds.length > 0 ? move.cardIds : [move.cardId];
      const chosen = actor.hand.filter((c) => reqIds.includes(c.id));
      const minVal = state.tableLeadValue ?? 0;
      const minCnt = state.tableLeadCount ?? 1;
      if (chosen.length === 0 || !chosen.every((c) => c.value === chosen[0].value) || chosen[0].value <= minVal || (state.tableLeadCount && chosen.length !== minCnt)) return state;
      const chosenSet = new Set(chosen.map((c) => c.id));
      actor.hand = actor.hand.filter((c) => !chosenSet.has(c.id));
      if (actor.hand.length === 0 && !actor.finishedRank) {
        actor.finishedRank = players.filter((p) => p.finishedRank).length + 1;
        actor.score += [2, 1, 0, -1, -2][(actor.finishedRank - 1) % 5];
      }
      const unfinished = players.filter((p) => !p.finishedRank);
      if (unfinished.length <= 1) {
        if (unfinished[0]) { unfinished[0].finishedRank = players.length; unfinished[0].score -= 2; }
        const presIdx = players.findIndex((p) => p.finishedRank === 1);
        const arschIdx = players.findIndex((p) => p.finishedRank === players.length);
        const deck = buildArschlochDeck(makeRng(state.round * 541 + 29));
        players.forEach((p) => { p.lastRank = p.finishedRank; p.finishedRank = undefined; p.hand = []; });
        let di = 0; while (deck.length > 0) { players[di % players.length].hand.push(deck.pop()!); di += 1; }
        players.forEach((p) => p.hand.sort((a, b) => a.value - b.value));
        const pending = presIdx >= 0 && arschIdx >= 0 && presIdx !== arschIdx
          ? [{ fromIdx: arschIdx, toIdx: presIdx, count: 2, direction: "best" as const }, { fromIdx: presIdx, toIdx: arschIdx, count: 2, direction: "any" as const }]
          : [];
        return pushLog({ ...state, round: state.round + 1, players, tableLeadValue: undefined, tableLeadCount: undefined, consecutivePasses: 0, cardSwap: pending.length > 0 ? { pending } : undefined, turnIndex: arschIdx >= 0 ? arschIdx : 0, phaseLabel: pending.length > 0 ? "Card Swap" : "Shed Cards" }, `R${state.round} over · Card Swap phase started!`);
      }
      const nextTurn = nextActiveArschlochTurn(players, idx);
      return pushLog({ ...state, players, tableLeadValue: chosen[0].value, tableLeadCount: chosen.length, lastPlayedBy: idx, consecutivePasses: 0, turnIndex: nextTurn }, `R${state.round} · ${actor.name} played ${chosen.map((c) => c.label).join("+")}`);
    }
  }

  if (state.gameId === "romme" || state.gameId === "phase10") {
    let deck = [...state.deck];
    let discard = [...state.discard];
    const tableMelds: TableMeld[] = [...(state.tableMelds ?? [])];
    if (move.kind === "draw") {
      if (!move.fromDiscard && deck.length === 0) {
        const res = reshuffleDiscardIntoDeck(deck, discard, state.round * 313 + idx);
        deck = res.deck; discard = res.discard;
      }
      const card = move.fromDiscard ? discard.pop() : deck.pop();
      if (card) actor.hand.push(card);
      return pushLog({ ...state, players, deck, discard, phaseLabel: "Meld / Discard" }, `R${state.round} · ${actor.name} drew ${card?.label ?? "card"}`);
    }
    if (move.kind === "meld") {
      if (state.gameId === "romme") {
        const melds = findRommeMelds(actor.hand);
        const totalPts = melds.reduce((s, m) => s + m.points, 0);
        if (!actor.melded && totalPts < 40) return pushLog(state, `${actor.name}: need >= 40 pts for initial meld (have ${totalPts}).`);
        if (melds.length === 0) return pushLog(state, `${actor.name}: no valid set or run in hand.`);
        const usedIds = new Set(melds.flatMap((m) => m.cards.map((c) => c.id)));
        actor.hand = actor.hand.filter((c) => !usedIds.has(c.id));
        actor.melded = true;
        actor.meldPoints = (actor.meldPoints ?? 0) + totalPts;
        melds.forEach((m, mi) => tableMelds.push({ id: `m-${state.round}-${idx}-${Date.now()}-${mi}`, kind: m.kind, cards: m.cards, ownerIdx: idx }));
        return pushLog({ ...state, players, tableMelds }, `R${state.round} · ${actor.name} melded ${melds.length} (${totalPts} pts)`);
      }
      if (!canCheckPhase(actor.hand, actor.phase ?? 1)) return pushLog(state, `${actor.name}: phase ${actor.phase ?? 1} requirements not met.`);
      actor.melded = true;
      actor.phase = Math.min(11, (actor.phase ?? 1) + 1);
      actor.hand = actor.hand.slice(0, Math.max(1, actor.hand.length - 4));
      if (actor.phase > 10) return pushLog({ ...state, players, gameOver: true, winnerIdx: idx, phaseLabel: "Game Over" }, `${actor.name} completed all 10 Phases and wins!`);
      return pushLog({ ...state, players }, `R${state.round} · ${actor.name} completed Phase ${(actor.phase ?? 2) - 1}!`);
    }
    if (move.kind === "lay_off" && state.gameId === "romme" && actor.melded) {
      const meldIdx = tableMelds.findIndex((m) => m.id === move.meldId);
      const cardIdx = actor.hand.findIndex((c) => c.id === move.cardId);
      if (meldIdx >= 0 && cardIdx >= 0 && canLayOffCard(tableMelds[meldIdx], actor.hand[cardIdx])) {
        const [card] = actor.hand.splice(cardIdx, 1);
        tableMelds[meldIdx] = { ...tableMelds[meldIdx], cards: [...tableMelds[meldIdx].cards, card] };
        return pushLog({ ...state, players, tableMelds }, `R${state.round} · ${actor.name} laid off ${card.label}`);
      }
      return state;
    }
    if (move.kind === "discard") {
      const cIdx = actor.hand.findIndex((c) => c.id === move.cardId);
      if (cIdx < 0) return state;
      const [card] = actor.hand.splice(cIdx, 1);
      discard.push(card);
      let nextTurn = (idx + 1) % players.length;
      if (state.gameId === "phase10" && card.suit === "S") {
        const skippedIdx = move.targetPlayerIdx !== undefined ? move.targetPlayerIdx : nextTurn;
        players[skippedIdx].skipped = true;
      }
      if (players[nextTurn].skipped) {
        players[nextTurn].skipped = false;
        nextTurn = (nextTurn + 1) % players.length;
      }
      if (actor.hand.length === 0) {
        players.forEach((p, pi) => { if (pi !== idx) p.score += p.hand.reduce((s, c) => s + c.value, 0); });
        if (state.gameId === "romme") {
          const freshDeck = buildRommeDeck(makeRng(state.round * 617 + 5));
          players.forEach((p) => { p.hand = freshDeck.splice(0, 13); p.melded = false; });
          return pushLog({ ...state, round: state.round + 1, players, deck: freshDeck, discard: [freshDeck.pop()!], tableMelds: [], turnIndex: idx, phaseLabel: "Draw" }, `${actor.name} went out! Round ${state.round + 1} dealt.`);
        }
        const freshDeck = buildPhase10Deck(makeRng(state.round * 641 + 9));
        players.forEach((p) => { p.hand = freshDeck.splice(0, 10); p.melded = false; });
        return pushLog({ ...state, round: state.round + 1, players, deck: freshDeck, discard: [freshDeck.pop()!], turnIndex: idx, phaseLabel: "Draw" }, `${actor.name} won Round ${state.round}!`);
      }
      return pushLog({ ...state, players, deck, discard, turnIndex: nextTurn, round: nextTurn === 0 ? state.round + 1 : state.round, phaseLabel: "Draw" }, `R${state.round} · ${actor.name} discarded ${card.label}`);
    }
  }
  return state;
}
