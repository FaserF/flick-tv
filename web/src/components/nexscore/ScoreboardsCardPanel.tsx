// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Redo2, RotateCcw, Undo2 } from "lucide-react";
import {
  scorePhase10Round,
  scoreRommeHand,
  scoreSchafkopfHand,
  scoreWizardRound,
  type SchafkopfGameType,
} from "../../lib/nexscore/engines";
import type { NexScorePlayer, ScoreboardId } from "../../lib/nexscore/types";

const ARSCHLOCH_ROLES = [
  { id: "president", label: "President (+2)", pts: 2, swap: "Receives 2 best cards from Asshole." },
  { id: "vice_president", label: "Vice-President (+1)", pts: 1, swap: "Receives 1 best card from Vice-Asshole." },
  { id: "neutral", label: "Neutral (0)", pts: 0, swap: "No card exchange." },
  { id: "vice_asshole", label: "Vice-Asshole (-1)", pts: -1, swap: "Gives 1 best card to Vice-President." },
  { id: "asshole", label: "Asshole (-2)", pts: -2, swap: "Gives 2 best cards to President." },
] as const;

interface CardSnapshot {
  totals: Record<string, number>;
  phases: Record<string, number>;
  history: Array<{ round: number; label: string; deltas: Record<string, number> }>;
}

export function ScoreboardsCardPanel({
  active,
  roster,
  totals,
  onTotalsChange,
}: {
  active: Extract<ScoreboardId, "wizard" | "schafkopf" | "arschloch" | "phase10" | "romme">;
  roster: NexScorePlayer[];
  totals: Record<string, number>;
  onTotalsChange: (next: Record<string, number>) => void;
}) {
  const [undoStack, setUndoStack] = useState<CardSnapshot[]>([]);
  const [redoStack, setRedoStack] = useState<CardSnapshot[]>([]);
  const [history, setHistory] = useState<Array<{ round: number; label: string; deltas: Record<string, number> }>>([]);

  // Wizard per-player bids & tricks
  const [bids, setBids] = useState<Record<string, number>>(() => Object.fromEntries(roster.map((p) => [p.id, 1])));
  const [tricks, setTricks] = useState<Record<string, number>>(() => Object.fromEntries(roster.map((p) => [p.id, 1])));

  // Schafkopf 4P zero-sum
  const [skType, setSkType] = useState<SchafkopfGameType>("sauspiel");
  const [skDeclarer, setSkDeclarer] = useState<string>(roster[0]?.id ?? "");
  const [skPartner, setSkPartner] = useState<string>(roster[1]?.id ?? "");
  const [skWon, setSkWon] = useState(true);
  const [skSchneider, setSkSchneider] = useState(false);
  const [skSchwarz, setSkSchwarz] = useState(false);
  const [skLaufende, setSkLaufende] = useState(0);

  // Arschloch rank/role picker
  const [roles, setRoles] = useState<Record<string, string>>(() =>
    Object.fromEntries(roster.map((p, i) => [p.id, ARSCHLOCH_ROLES[Math.min(i, 4)].id])),
  );

  // Phase 10
  const [phases, setPhases] = useState<Record<string, number>>(() => Object.fromEntries(roster.map((p) => [p.id, 1])));
  const [p10Pts, setP10Pts] = useState<Record<string, number>>(() => Object.fromEntries(roster.map((p) => [p.id, 0])));
  const [p10Done, setP10Done] = useState<Record<string, boolean>>(() => Object.fromEntries(roster.map((p) => [p.id, false])));

  // Romme
  const [rommePts, setRommePts] = useState<Record<string, number>>(() => Object.fromEntries(roster.map((p) => [p.id, 0])));
  const [handRomme, setHandRomme] = useState(false);

  const commit = (nextTotals: Record<string, number>, nextPhases: Record<string, number>, label: string, deltas: Record<string, number>) => {
    setUndoStack((u) => [...u, { totals, phases, history }]);
    setRedoStack([]);
    onTotalsChange(nextTotals);
    setPhases(nextPhases);
    setHistory((h) => [{ round: h.length + 1, label, deltas }, ...h].slice(0, 12));
  };

  const handleUndo = () => {
    const snap = undoStack[undoStack.length - 1];
    if (!snap) return;
    setUndoStack((u) => u.slice(0, -1));
    setRedoStack((r) => [...r, { totals, phases, history }]);
    onTotalsChange(snap.totals);
    setPhases(snap.phases);
    setHistory(snap.history);
  };

  const handleRedo = () => {
    const snap = redoStack[redoStack.length - 1];
    if (!snap) return;
    setRedoStack((r) => r.slice(0, -1));
    setUndoStack((u) => [...u, { totals, phases, history }]);
    onTotalsChange(snap.totals);
    setPhases(snap.phases);
    setHistory(snap.history);
  };

  const handleReset = () => {
    onTotalsChange(Object.fromEntries(roster.map((p) => [p.id, 0])));
    setPhases(Object.fromEntries(roster.map((p) => [p.id, 1])));
    setHistory([]);
    setUndoStack([]);
    setRedoStack([]);
  };

  const recordWizard = () => {
    const deltas: Record<string, number> = {};
    const next = { ...totals };
    for (const p of roster) {
      const d = scoreWizardRound(bids[p.id] ?? 0, tricks[p.id] ?? 0);
      deltas[p.id] = d;
      next[p.id] = (next[p.id] ?? 0) + d;
    }
    commit(next, phases, "Wizard round", deltas);
  };

  const recordSchafkopf = () => {
    const unit = scoreSchafkopfHand(skType, skWon, skSchneider, skSchwarz, skLaufende);
    const deltas: Record<string, number> = {};
    const next = { ...totals };
    const p4 = roster.slice(0, 4);
    const isPartnerGame = skType === "sauspiel" && skPartner && skPartner !== skDeclarer;
    for (const p of p4) {
      let d = 0;
      if (skType === "ramsch") {
        d = p.id === skDeclarer ? -unit * Math.max(1, p4.length - 1) : unit;
      } else if (isPartnerGame) {
        d = p.id === skDeclarer || p.id === skPartner ? unit : -unit;
      } else {
        d = p.id === skDeclarer ? unit * (p4.length - 1) : -unit;
      }
      deltas[p.id] = d;
      next[p.id] = (next[p.id] ?? 0) + d;
    }
    commit(next, phases, `${skType} (${skWon ? "won" : "lost"})`, deltas);
  };

  const recordArschloch = () => {
    const deltas: Record<string, number> = {};
    const next = { ...totals };
    for (const p of roster) {
      const def = ARSCHLOCH_ROLES.find((r) => r.id === roles[p.id]) ?? ARSCHLOCH_ROLES[2];
      deltas[p.id] = def.pts;
      next[p.id] = (next[p.id] ?? 0) + def.pts;
    }
    commit(next, phases, "Arschloch round", deltas);
  };

  const recordPhase10 = () => {
    const deltas: Record<string, number> = {};
    const next = { ...totals };
    const nextPhases = { ...phases };
    for (const p of roster) {
      const res = scorePhase10Round(p10Pts[p.id] ?? 0, Boolean(p10Done[p.id]));
      deltas[p.id] = res.points;
      next[p.id] = (next[p.id] ?? 0) + res.points;
      nextPhases[p.id] = Math.min(10, (nextPhases[p.id] ?? 1) + res.phaseDelta);
    }
    commit(next, nextPhases, "Phase 10 round", deltas);
    setP10Done(Object.fromEntries(roster.map((p) => [p.id, false])));
  };

  const recordRomme = () => {
    const deltas: Record<string, number> = {};
    const next = { ...totals };
    for (const p of roster) {
      const d = scoreRommeHand(rommePts[p.id] ?? 0, handRomme);
      deltas[p.id] = d;
      next[p.id] = (next[p.id] ?? 0) + d;
    }
    commit(next, phases, handRomme ? "Rommé (Hand ×2)" : "Rommé round", deltas);
  };

  return (
    <div className="space-y-3 text-xs">
      <div className="flex flex-wrap items-center gap-1.5">
        <button type="button" onClick={handleUndo} disabled={undoStack.length === 0} aria-label="Undo round" className="rounded-lg border border-border bg-bg/70 p-1.5 text-text disabled:opacity-40"><Undo2 className="h-3.5 w-3.5" /></button>
        <button type="button" onClick={handleRedo} disabled={redoStack.length === 0} aria-label="Redo round" className="rounded-lg border border-border bg-bg/70 p-1.5 text-text disabled:opacity-40"><Redo2 className="h-3.5 w-3.5" /></button>
        <button type="button" onClick={handleReset} className="ml-auto inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-text-muted hover:text-text"><RotateCcw className="h-3 w-3" /> Reset</button>
      </div>

      {active === "wizard" && (
        <div className="space-y-2">
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {roster.map((p) => (
              <div key={p.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
                <div><div className="font-semibold text-text">{p.name}</div><div className="font-mono text-lg font-bold text-accent-text">{totals[p.id] ?? 0}</div></div>
                <div className="flex items-center gap-1.5">
                  <label className="text-[10px] text-text-muted">Bid<input type="number" min={0} max={20} aria-label={`${p.name} bid`} value={bids[p.id] ?? 0} onChange={(e) => setBids((b) => ({ ...b, [p.id]: Number(e.target.value) }))} className="ml-1 w-12 rounded border border-border bg-bg px-1.5 py-1 font-mono text-text" /></label>
                  <label className="text-[10px] text-text-muted">Trk<input type="number" min={0} max={20} aria-label={`${p.name} tricks`} value={tricks[p.id] ?? 0} onChange={(e) => setTricks((t) => ({ ...t, [p.id]: Number(e.target.value) }))} className="ml-1 w-12 rounded border border-border bg-bg px-1.5 py-1 font-mono text-text" /></label>
                </div>
              </div>
            ))}
          </div>
          <button type="button" onClick={recordWizard} className="rounded-xl bg-sky-500 px-3.5 py-2 font-semibold text-on-accent">Record Wizard Round</button>
        </div>
      )}

      {active === "schafkopf" && (
        <div className="space-y-2">
          <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
            <select aria-label="Contract type" value={skType} onChange={(e) => setSkType(e.target.value as SchafkopfGameType)} className="rounded border border-border bg-bg px-2 py-1 text-text">
              <option value="sauspiel">Sauspiel (10)</option><option value="wenz">Wenz (20)</option><option value="geier">Geier (20)</option><option value="solo">Solo (50)</option><option value="ramsch">Ramsch</option>
            </select>
            <select aria-label="Declarer" value={skDeclarer} onChange={(e) => setSkDeclarer(e.target.value)} className="rounded border border-border bg-bg px-2 py-1 text-text">
              {roster.map((p) => <option key={p.id} value={p.id}>Declarer: {p.name}</option>)}
            </select>
            {skType === "sauspiel" && (
              <select aria-label="Partner" value={skPartner} onChange={(e) => setSkPartner(e.target.value)} className="rounded border border-border bg-bg px-2 py-1 text-text">
                {roster.filter((p) => p.id !== skDeclarer).map((p) => <option key={p.id} value={p.id}>Partner: {p.name}</option>)}
              </select>
            )}
            <label className="inline-flex items-center gap-1 text-text-muted"><input type="checkbox" checked={skWon} onChange={(e) => setSkWon(e.target.checked)} /> Won</label>
            <label className="inline-flex items-center gap-1 text-text-muted"><input type="checkbox" checked={skSchneider} onChange={(e) => setSkSchneider(e.target.checked)} /> Schneider</label>
            <label className="inline-flex items-center gap-1 text-text-muted"><input type="checkbox" checked={skSchwarz} onChange={(e) => setSkSchwarz(e.target.checked)} /> Schwarz</label>
            <label className="inline-flex items-center gap-1 text-text-muted">Laufende<input type="number" min={0} max={8} value={skLaufende} onChange={(e) => setSkLaufende(Number(e.target.value))} className="w-12 rounded border border-border bg-bg px-1 py-0.5 font-mono text-text" /></label>
          </div>
          <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
            {roster.slice(0, 4).map((p) => (
              <div key={p.id} className="rounded-xl border border-border bg-bg/60 p-2.5 text-center">
                <div className="font-semibold text-text">{p.name}</div>
                <div className={`font-mono text-xl font-bold ${(totals[p.id] ?? 0) >= 0 ? "text-ok" : "text-err"}`}>{totals[p.id] ?? 0}</div>
              </div>
            ))}
          </div>
          <button type="button" onClick={recordSchafkopf} className="rounded-xl bg-sky-500 px-3.5 py-2 font-semibold text-on-accent">Apply Hand (Zero-Sum)</button>
        </div>
      )}

      {active === "arschloch" && (
        <div className="space-y-2">
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {roster.map((p) => {
              const role = ARSCHLOCH_ROLES.find((r) => r.id === roles[p.id]) ?? ARSCHLOCH_ROLES[2];
              return (
                <div key={p.id} className="space-y-1 rounded-xl border border-border bg-bg/60 p-2.5">
                  <div className="flex items-center justify-between">
                    <span className="font-semibold text-text">{p.name}</span>
                    <span className="font-mono font-bold text-accent-text">{totals[p.id] ?? 0} pts</span>
                  </div>
                  <select aria-label={`${p.name} role`} value={role.id} onChange={(e) => setRoles((r) => ({ ...r, [p.id]: e.target.value }))} className="w-full rounded border border-border bg-bg px-2 py-1 text-text">
                    {ARSCHLOCH_ROLES.map((r) => <option key={r.id} value={r.id}>{r.label}</option>)}
                  </select>
                  <p className="text-[10px] text-text-muted">{role.swap}</p>
                </div>
              );
            })}
          </div>
          <button type="button" onClick={recordArschloch} className="rounded-xl bg-sky-500 px-3.5 py-2 font-semibold text-on-accent">Record Ranks</button>
        </div>
      )}

      {active === "phase10" && (
        <div className="space-y-2">
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {roster.map((p) => (
              <div key={p.id} className="space-y-1.5 rounded-xl border border-border bg-bg/60 p-2.5">
                <div className="flex items-center justify-between">
                  <span className="font-semibold text-text">{p.name}</span>
                  <span className="rounded bg-sky-500/20 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-accent-text">Phase {phases[p.id] ?? 1}/10</span>
                </div>
                <div className="flex items-center gap-2">
                  <span className="font-mono text-lg font-bold text-text">{totals[p.id] ?? 0} pts</span>
                  <input type="number" min={0} aria-label={`${p.name} card points`} value={p10Pts[p.id] ?? 0} onChange={(e) => setP10Pts((x) => ({ ...x, [p.id]: Number(e.target.value) }))} className="ml-auto w-16 rounded border border-border bg-bg px-1.5 py-1 font-mono text-text" />
                  <label className="inline-flex items-center gap-1 text-[11px] text-text-muted">
                    <input type="checkbox" aria-label={`${p.name} phase done`} checked={Boolean(p10Done[p.id])} onChange={(e) => setP10Done((x) => ({ ...x, [p.id]: e.target.checked }))} /> Done
                  </label>
                </div>
              </div>
            ))}
          </div>
          <button type="button" onClick={recordPhase10} className="rounded-xl bg-sky-500 px-3.5 py-2 font-semibold text-on-accent">Record Phase 10 Round</button>
        </div>
      )}

      {active === "romme" && (
        <div className="space-y-2">
          <label className="inline-flex items-center gap-1.5 text-text-muted"><input type="checkbox" checked={handRomme} onChange={(e) => setHandRomme(e.target.checked)} /> Hand-Rommé (×2 leftover points)</label>
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {roster.map((p) => (
              <div key={p.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
                <div><div className="font-semibold text-text">{p.name}</div><div className="font-mono text-lg font-bold text-text">{totals[p.id] ?? 0}</div></div>
                <input type="number" min={0} aria-label={`${p.name} leftover`} value={rommePts[p.id] ?? 0} onChange={(e) => setRommePts((x) => ({ ...x, [p.id]: Number(e.target.value) }))} className="w-20 rounded border border-border bg-bg px-2 py-1 font-mono text-text" />
              </div>
            ))}
          </div>
          <button type="button" onClick={recordRomme} className="rounded-xl bg-sky-500 px-3.5 py-2 font-semibold text-on-accent">Record Rommé Round</button>
        </div>
      )}

      {history.length > 0 && (
        <div className="overflow-x-auto rounded-xl border border-border bg-bg/60 p-2">
          <table className="w-full text-left font-mono text-[11px]">
            <thead><tr className="text-text-muted"><th className="px-2 py-1">Rd</th><th className="px-2 py-1">Event</th>{roster.map((p) => <th key={p.id} className="px-2 py-1">{p.name}</th>)}</tr></thead>
            <tbody>
              {history.map((h) => (
                <tr key={h.round} className="border-t border-border/60"><td className="px-2 py-1">{h.round}</td><td className="px-2 py-1 font-sans">{h.label}</td>{roster.map((p) => <td key={p.id} className="px-2 py-1">{(h.deltas[p.id] ?? 0) >= 0 ? `+${h.deltas[p.id] ?? 0}` : h.deltas[p.id]}</td>)}</tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </div>
  );
}
