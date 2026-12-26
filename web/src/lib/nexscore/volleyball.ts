// SPDX-License-Identifier: GPL-3.0-only
import type { VolleyballHandSignal, VolleyballMatchState, VolleyballRulePreset } from "./types";

export interface VolleyballRulesConfig {
  label: string;
  setsToWin: number;
  maxSets: number;
  pointsPerSet: number;
  decidingSetPoints: number;
  maxTimeoutsPerSet: number;
  beachSwitchInterval?: number;
  beachDecidingSwitchInterval?: number;
  indoorDecidingSwitchPoint?: number;
}

export const VOLLEYBALL_RULES: Record<VolleyballRulePreset, VolleyballRulesConfig> = {
  dvv: {
    label: "DVV (Indoor)",
    setsToWin: 3,
    maxSets: 5,
    pointsPerSet: 25,
    decidingSetPoints: 15,
    maxTimeoutsPerSet: 2,
    indoorDecidingSwitchPoint: 8,
  },
  bvv: {
    label: "BVV (Regional)",
    setsToWin: 2,
    maxSets: 3,
    pointsPerSet: 25,
    decidingSetPoints: 15,
    maxTimeoutsPerSet: 2,
    indoorDecidingSwitchPoint: 8,
  },
  beach: {
    label: "Beach (2v2)",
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
    teamA: "Team A",
    teamB: "Team B",
    pointsA: 0,
    pointsB: 0,
    setsA: 0,
    setsB: 0,
    setHistory: [],
    timeoutsA: 0,
    timeoutsB: 0,
    serving: "A",
    sidesSwapped: false,
    captainSigA: "",
    captainSigB: "",
    refereeSig: "",
  };
}

export function isDecidingSet(match: VolleyballMatchState): boolean {
  const rules = VOLLEYBALL_RULES[match.preset];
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
    return { switchNow: true, reason: `${rules.label} deciding set: switch sides at ${target} points.` };
  }
  return { switchNow: false, reason: "" };
}

export function applyVolleyballPoint(match: VolleyballMatchState, team: "A" | "B"): VolleyballMatchState {
  const rules = VOLLEYBALL_RULES[match.preset];
  if (match.setsA >= rules.setsToWin || match.setsB >= rules.setsToWin) {
    return match;
  }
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
      setHistory: [...match.setHistory, { a: nextA, b: nextB }],
      timeoutsA: 0,
      timeoutsB: 0,
      serving: team,
      sidesSwapped: !match.sidesSwapped,
    };
  }

  return {
    ...match,
    pointsA: nextA,
    pointsB: nextB,
    serving: team,
  };
}
