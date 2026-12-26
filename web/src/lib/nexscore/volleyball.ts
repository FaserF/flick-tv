// SPDX-License-Identifier: GPL-3.0-only
import type {
  VolleyballHandSignal,
  VolleyballMatchState,
  VolleyballPdfPayload,
  VolleyballRulePreset,
} from "./types";

export interface VolleyballRulesConfig {
  label: string;
  rulesetCode: "DVV" | "BVV" | "Beach";
  setsToWin: number;
  maxSets: number;
  playAllSets?: boolean;
  pointsPerSet: number;
  decidingSetPoints: number;
  maxTimeoutsPerSet: number;
  beachSwitchInterval?: number;
  beachDecidingSwitchInterval?: number;
  indoorDecidingSwitchPoint?: number;
}

export const VOLLEYBALL_RULES: Record<VolleyballRulePreset, VolleyballRulesConfig> = {
  dvv: {
    label: "DVV (Indoor Bo5)",
    rulesetCode: "DVV",
    setsToWin: 3,
    maxSets: 5,
    pointsPerSet: 25,
    decidingSetPoints: 15,
    maxTimeoutsPerSet: 2,
    indoorDecidingSwitchPoint: 8,
  },
  bvv: {
    label: "BVV (3×25 All Sets)",
    rulesetCode: "BVV",
    setsToWin: 3,
    maxSets: 3,
    playAllSets: true,
    pointsPerSet: 25,
    decidingSetPoints: 25,
    maxTimeoutsPerSet: 2,
    indoorDecidingSwitchPoint: 13,
  },
  beach: {
    label: "Beach (2v2)",
    rulesetCode: "Beach",
    setsToWin: 2,
    maxSets: 3,
    pointsPerSet: 21,
    decidingSetPoints: 15,
    maxTimeoutsPerSet: 1,
    beachSwitchInterval: 7,
    beachDecidingSwitchInterval: 5,
  },
};

export const VOLLEYBALL_HAND_SIGNALS: VolleyballHandSignal[] = [
  { id: 1, titleEn: "Authorization to Serve", titleDe: "Aufschlagfreigabe", gesture: "Extend arm to indicate direction of service", referee: "first" },
  { id: 2, titleEn: "Team to Serve", titleDe: "Aufschlagendes Team", gesture: "Extend arm to the side of the team serving", referee: "first" },
  { id: 3, titleEn: "Change of Courts", titleDe: "Seitenwechsel", gesture: "Raise forearms front and back, twist around body", referee: "both" },
  { id: 4, titleEn: "Time-Out", titleDe: "Auszeit", gesture: "Place palm over fingers of other hand forming a T", referee: "both" },
  { id: 5, titleEn: "Substitution", titleDe: "Spielerwechsel", gesture: "Circular motion of forearms around each other", referee: "both" },
  { id: 6, titleEn: "Misconduct Warning", titleDe: "Verwarnung (Gelbe Karte)", gesture: "Show yellow card for warning", referee: "first" },
  { id: 7, titleEn: "Misconduct Penalty", titleDe: "Bestrafung (Rote Karte)", gesture: "Show red card for penalty point", referee: "first" },
  { id: 8, titleEn: "Expulsion", titleDe: "Hinausstellung", gesture: "Show red and yellow cards jointly", referee: "first" },
  { id: 9, titleEn: "Disqualification", titleDe: "Disqualifikation", gesture: "Show red and yellow cards separately", referee: "first" },
  { id: 10, titleEn: "End of Set / Match", titleDe: "Satz- / Spielende", gesture: "Cross forearms in front of the chest, hands open", referee: "first" },
  { id: 11, titleEn: "Ball Not Tossed", titleDe: "Nicht geworfener Ball", gesture: "Lift extended arm, palm upward", referee: "first" },
  { id: 12, titleEn: "Double Contact", titleDe: "Doppelberührung", gesture: "Raise two fingers spread open", referee: "first" },
  { id: 13, titleEn: "Four Hits", titleDe: "Vier Berührungen", gesture: "Raise four fingers spread open", referee: "first" },
  { id: 14, titleEn: "Ball In / Out", titleDe: "Ball im Feld / Aus", gesture: "Point arm & fingers toward floor (in) or raise vertically (out)", referee: "both" },
];

export function createVolleyballMatch(preset: VolleyballRulePreset = "dvv"): VolleyballMatchState {
  return {
    preset,
    teamA: preset === "beach" ? "Pair A" : "Team A",
    teamB: preset === "beach" ? "Pair B" : "Team B",
    rosterA: [],
    rosterB: [],
    pointsA: 0,
    pointsB: 0,
    setsA: 0,
    setsB: 0,
    setHistory: [],
    timeoutsA: 0,
    timeoutsB: 0,
    serving: "A",
    sidesSwapped: false,
    earlyFinished: false,
    captainStrokesA: [],
    captainStrokesB: [],
    refereeStrokes: [],
  };
}

export function isMatchOver(match: VolleyballMatchState): boolean {
  if (match.earlyFinished) return true;
  const rules = VOLLEYBALL_RULES[match.preset];
  if (rules.playAllSets) return match.setHistory.length >= rules.maxSets;
  return match.setsA >= rules.setsToWin || match.setsB >= rules.setsToWin;
}

export function getMatchWinner(match: VolleyballMatchState): string | null {
  if (!isMatchOver(match)) return null;
  if (match.setsA > match.setsB) return match.teamA;
  if (match.setsB > match.setsA) return match.teamB;
  if (match.pointsA > match.pointsB) return match.teamA;
  if (match.pointsB > match.pointsA) return match.teamB;
  return "Draw";
}

export function computeLeaguePoints(match: VolleyballMatchState): { a: number; b: number } {
  if (match.preset === "beach") {
    return match.setsA > match.setsB ? { a: 2, b: 0 } : match.setsB > match.setsA ? { a: 0, b: 2 } : { a: 1, b: 1 };
  }
  const { setsA, setsB } = match;
  if (setsA === setsB) return { a: 1, b: 1 };
  if (setsA > setsB) return setsB >= 2 ? { a: 2, b: 1 } : { a: 3, b: 0 };
  return setsA >= 2 ? { a: 1, b: 2 } : { a: 0, b: 3 };
}

export function finishMatchEarly(match: VolleyballMatchState): VolleyballMatchState {
  const history =
    match.pointsA > 0 || match.pointsB > 0
      ? [...match.setHistory, { a: match.pointsA, b: match.pointsB, timeoutsA: match.timeoutsA, timeoutsB: match.timeoutsB }]
      : match.setHistory;
  return {
    ...match,
    setHistory: history,
    setsA: match.pointsA > match.pointsB ? match.setsA + 1 : match.setsA,
    setsB: match.pointsB > match.pointsA ? match.setsB + 1 : match.setsB,
    earlyFinished: true,
  };
}

export function isDecidingSet(match: VolleyballMatchState): boolean {
  const rules = VOLLEYBALL_RULES[match.preset];
  if (rules.playAllSets) return match.setHistory.length === rules.maxSets - 1;
  return match.setsA === rules.setsToWin - 1 && match.setsB === rules.setsToWin - 1;
}

export function shouldSwitchSides(match: VolleyballMatchState): { switchNow: boolean; reason: string } {
  const rules = VOLLEYBALL_RULES[match.preset];
  const total = match.pointsA + match.pointsB;
  const deciding = isDecidingSet(match);
  if (match.preset === "beach") {
    const interval = deciding ? rules.beachDecidingSwitchInterval ?? 5 : rules.beachSwitchInterval ?? 7;
    if (total > 0 && total % interval === 0) {
      return { switchNow: true, reason: `Beach rule: switch sides every ${interval} points (${total} total).` };
    }
    return { switchNow: false, reason: "" };
  }
  const target = rules.indoorDecidingSwitchPoint ?? 8;
  if (deciding && (match.pointsA === target || match.pointsB === target) && Math.min(match.pointsA, match.pointsB) < target) {
    return { switchNow: true, reason: `${rules.label} final set: switch sides at ${target} points.` };
  }
  return { switchNow: false, reason: "" };
}

export function applyVolleyballPoint(match: VolleyballMatchState, team: "A" | "B"): VolleyballMatchState {
  const rules = VOLLEYBALL_RULES[match.preset];
  if (isMatchOver(match)) return match;
  const deciding = isDecidingSet(match);
  const target = deciding ? rules.decidingSetPoints : rules.pointsPerSet;
  const nextA = team === "A" ? match.pointsA + 1 : match.pointsA;
  const nextB = team === "B" ? match.pointsB + 1 : match.pointsB;
  const aWon = nextA >= target && nextA - nextB >= 2;
  const bWon = nextB >= target && nextB - nextA >= 2;
  if (aWon || bWon) {
    return {
      ...match,
      pointsA: 0,
      pointsB: 0,
      setsA: aWon ? match.setsA + 1 : match.setsA,
      setsB: bWon ? match.setsB + 1 : match.setsB,
      setHistory: [...match.setHistory, { a: nextA, b: nextB, timeoutsA: match.timeoutsA, timeoutsB: match.timeoutsB }],
      timeoutsA: 0,
      timeoutsB: 0,
      serving: team,
      sidesSwapped: !match.sidesSwapped,
    };
  }
  return { ...match, pointsA: nextA, pointsB: nextB, serving: team };
}

export function buildVolleyballPdfPayload(match: VolleyballMatchState): VolleyballPdfPayload {
  const rules = VOLLEYBALL_RULES[match.preset];
  const sets = match.setHistory.map((s, idx) => ({
    set_number: idx + 1,
    score_a: s.a,
    score_b: s.b,
    timeouts_a: s.timeoutsA ?? 0,
    timeouts_b: s.timeoutsB ?? 0,
  }));
  if (sets.length === 0 && (match.pointsA > 0 || match.pointsB > 0)) {
    sets.push({
      set_number: 1,
      score_a: match.pointsA,
      score_b: match.pointsB,
      timeouts_a: match.timeoutsA,
      timeouts_b: match.timeoutsB,
    });
  }
  return {
    ruleset: rules.rulesetCode,
    team_a: match.teamA,
    team_b: match.teamB,
    sets,
    summary: {
      timeouts_a: sets.reduce((sum, s) => sum + s.timeouts_a, 0),
      timeouts_b: sets.reduce((sum, s) => sum + s.timeouts_b, 0),
      first_server: match.serving === "A" ? match.teamA : match.teamB,
    },
    signatures: {
      captain_a: match.captainStrokesA,
      captain_b: match.captainStrokesB,
      referee: match.refereeStrokes,
    },
  };
}
