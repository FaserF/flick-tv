// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { RotateCcw } from "lucide-react";
import {
  KNIFFEL_CATEGORIES,
  applyDartsThrow,
  calcKniffelScorecard,
  getDartsCheckout,
  scoreQwixxRow,
  scoreQwixxTotal,
  type KniffelCategoryId,
} from "../../lib/nexscore/engines";
import type { NexScorePlayer, ScoreboardId } from "../../lib/nexscore/types";

type QwixxColor = "red" | "yellow" | "green" | "blue";
const QWIXX_ROWS: Array<{ id: QwixxColor; nums: number[]; cls: string }> = [
  { id: "red", nums: [2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], cls: "bg-rose-500/20 text-rose-200 border-rose-400/40" },
  { id: "yellow", nums: [2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], cls: "bg-amber-500/20 text-amber-200 border-amber-400/40" },
  { id: "green", nums: [12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2], cls: "bg-emerald-500/20 text-emerald-200 border-emerald-400/40" },
  { id: "blue", nums: [12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2], cls: "bg-sky-500/20 text-sky-200 border-sky-400/40" },
];

export function ScoreboardsDiceMiscPanel({
  active,
  roster,
  totals,
  onTotalsChange,
  dartStart,
  dartScores,
  onDartChange,
}: {
  active: Extract<ScoreboardId, "qwixx" | "kniffel" | "darts" | "generic">;
  roster: NexScorePlayer[];
  totals: Record<string, number>;
  onTotalsChange: (next: Record<string, number>) => void;
  dartStart: 301 | 501;
  dartScores: Record<string, number>;
  onDartChange: (start: 301 | 501, scores: Record<string, number>) => void;
}) {
  // Qwixx state
  const [qxMarks, setQxMarks] = useState<Record<QwixxColor, number[]>>({ red: [], yellow: [], green: [], blue: [] });
  const [qxLocked, setQxLocked] = useState<Record<QwixxColor, boolean>>({ red: false, yellow: false, green: false, blue: false });
  const [qxMisthrows, setQxMisthrows] = useState<boolean[]>([false, false, false, false]);

  // Kniffel 13-cat scorecards
  const [kniffelCards, setKniffelCards] = useState<Record<string, Partial<Record<KniffelCategoryId, number>>>>({});

  // Darts S/D/T + numeric
  const [dartInput, setDartInput] = useState("60");
  const [dartMult, setDartMult] = useState<1 | 2 | 3>(1);
  const [dartBase, setDartBase] = useState(20);
  const [dartNote, setDartNote] = useState<string | null>(null);

  // Generic
  const [genDelta, setGenDelta] = useState(10);
  const [genTarget, setGenTarget] = useState(100);
  const [genLowest, setGenLowest] = useState(false);
  const [genLog, setGenLog] = useState<string[]>([]);

  const toggleQwixx = (color: QwixxColor, num: number) => {
    setQxMarks((prev) => {
      const has = prev[color].includes(num);
      const next = has ? prev[color].filter((x) => x !== num) : [...prev[color], num];
      const updated = { ...prev, [color]: next };
      const mis = qxMisthrows.filter(Boolean).length;
      const counts = QWIXX_ROWS.map((r) => updated[r.id].length + (qxLocked[r.id] ? 1 : 0));
      onTotalsChange({ ...totals, [roster[0]?.id ?? "p-1"]: scoreQwixxTotal(counts, mis) });
      return updated;
    });
  };

  const toggleLock = (color: QwixxColor) => {
    if (qxMarks[color].length < 5 && !qxLocked[color]) return;
    setQxLocked((prev) => {
      const next = { ...prev, [color]: !prev[color] };
      const mis = qxMisthrows.filter(Boolean).length;
      const counts = QWIXX_ROWS.map((r) => qxMarks[r.id].length + (next[r.id] ? 1 : 0));
      onTotalsChange({ ...totals, [roster[0]?.id ?? "p-1"]: scoreQwixxTotal(counts, mis) });
      return next;
    });
  };

  const toggleMisthrow = (idx: number) => {
    setQxMisthrows((prev) => {
      const next = prev.map((v, i) => (i === idx ? !v : v));
      const mis = next.filter(Boolean).length;
      const counts = QWIXX_ROWS.map((r) => qxMarks[r.id].length + (qxLocked[r.id] ? 1 : 0));
      onTotalsChange({ ...totals, [roster[0]?.id ?? "p-1"]: scoreQwixxTotal(counts, mis) });
      return next;
    });
  };

  const updateKniffel = (pid: string, cat: KniffelCategoryId, val: string) => {
    const parsed = val === "" ? undefined : Math.max(0, Number(val) || 0);
    setKniffelCards((prev) => {
      const card = { ...(prev[pid] ?? {}) };
      if (parsed === undefined) delete card[cat];
      else card[cat] = parsed;
      const next = { ...prev, [pid]: card };
      onTotalsChange({ ...totals, [pid]: calcKniffelScorecard(card).total });
      return next;
    });
  };

  const throwDarts = (pid: string, amount: number) => {
    const cur = dartScores[pid] ?? dartStart;
    const res = applyDartsThrow(cur, amount, true);
    onDartChange(dartStart, { ...dartScores, [pid]: res.next });
    setDartNote(res.bust ? "BUST! Score unchanged (double-out rule)." : res.finished ? "Checkout! Leg finished." : null);
  };

  const applyGeneric = (pid: string, name: string, mult = 1) => {
    const delta = genDelta * mult;
    const nextVal = (totals[pid] ?? 0) + delta;
    onTotalsChange({ ...totals, [pid]: nextVal });
    setGenLog((l) => [`${name}: ${delta >= 0 ? "+" : ""}${delta} → ${nextVal}`, ...l].slice(0, 8));
  };

  if (active === "qwixx") {
    const misCount = qxMisthrows.filter(Boolean).length;
    const rowScores = QWIXX_ROWS.map((r) => scoreQwixxRow(qxMarks[r.id].length + (qxLocked[r.id] ? 1 : 0)));
    const grand = rowScores.reduce((a, b) => a + b, 0) - misCount * 5;
    return (
      <div className="space-y-3 text-xs">
        {QWIXX_ROWS.map((row, rIdx) => (
          <div key={row.id} className="flex flex-wrap items-center gap-1">
            {row.nums.map((num) => {
              const marked = qxMarks[row.id].includes(num);
              return (
                <button key={num} type="button" aria-pressed={marked} onClick={() => toggleQwixx(row.id, num)}
                  className={`h-8 w-8 rounded-lg border font-mono font-bold ${marked ? "border-emerald-400 bg-emerald-500/40 text-white" : row.cls}`}>
                  {marked ? "X" : num}
                </button>
              );
            })}
            <button type="button" disabled={qxMarks[row.id].length < 5 && !qxLocked[row.id]} onClick={() => toggleLock(row.id)}
              className={`rounded-lg border px-2 py-1 font-semibold ${qxLocked[row.id] ? "border-amber-400 bg-amber-500/30 text-warn" : "border-border bg-bg/70 text-text-muted disabled:opacity-40"}`}>
              {qxLocked[row.id] ? "Locked" : "Lock"}
            </button>
            <span className="ml-auto font-mono font-bold text-text">{rowScores[rIdx]}</span>
          </div>
        ))}
        <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
          <span className="text-text-muted">Misthrows (-5):</span>
          {qxMisthrows.map((m, i) => (
            <button key={i} type="button" aria-pressed={m} aria-label={`Misthrow ${i + 1}`} onClick={() => toggleMisthrow(i)}
              className={`h-7 w-7 rounded border font-mono font-bold ${m ? "border-rose-400 bg-rose-500/30 text-rose-200" : "border-border bg-bg text-text-muted"}`}>
              {m ? "X" : i + 1}
            </button>
          ))}
          <span className="ml-auto font-mono text-base font-bold text-accent-text">Total: {grand}</span>
        </div>
      </div>
    );
  }

  if (active === "kniffel") {
    return (
      <div className="overflow-x-auto text-xs">
        <table className="w-full text-left font-mono">
          <thead><tr className="text-text-muted"><th className="px-2 py-1 font-sans">Category</th>{roster.map((p) => <th key={p.id} className="px-2 py-1">{p.name}</th>)}</tr></thead>
          <tbody>
            {KNIFFEL_CATEGORIES.map((cat) => (
              <tr key={cat.id} className="border-t border-border/60">
                <td className="px-2 py-1 font-sans text-text">{cat.label}</td>
                {roster.map((p) => (
                  <td key={p.id} className="px-1 py-0.5">
                    <input type="number" min={0} aria-label={`${p.name} ${cat.id}`} value={kniffelCards[p.id]?.[cat.id] ?? ""}
                      onChange={(e) => updateKniffel(p.id, cat.id, e.target.value)}
                      className="w-16 rounded border border-border bg-bg/70 px-1.5 py-0.5 text-text" />
                  </td>
                ))}
              </tr>
            ))}
            <tr className="border-t border-border font-bold text-accent-text">
              <td className="px-2 py-1 font-sans">Bonus (+35 @63)</td>
              {roster.map((p) => { const s = calcKniffelScorecard(kniffelCards[p.id] ?? {}); return <td key={p.id} className="px-2 py-1">{s.upperSum} (+{s.upperBonus})</td>; })}
            </tr>
            <tr className="border-t border-border font-bold text-ok">
              <td className="px-2 py-1 font-sans">Total</td>
              {roster.map((p) => <td key={p.id} className="px-2 py-1">{calcKniffelScorecard(kniffelCards[p.id] ?? {}).total}</td>)}
            </tr>
          </tbody>
        </table>
      </div>
    );
  }

  if (active === "darts") {
    const dartVal = dartBase * dartMult;
    return (
      <div className="space-y-3 text-xs">
        <div className="flex flex-wrap items-center gap-2">
          {([301, 501] as const).map((start) => (
            <button key={start} type="button" aria-pressed={dartStart === start}
              onClick={() => { onDartChange(start, Object.fromEntries(roster.map((p) => [p.id, start]))); setDartNote(null); }}
              className={`rounded-xl px-3 py-1.5 font-semibold ${dartStart === start ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-bg/70 text-text-muted"}`}>{start}</button>
          ))}
          <div className="inline-flex overflow-hidden rounded-lg border border-border">
            {([1, 2, 3] as const).map((m) => (
              <button key={m} type="button" aria-pressed={dartMult === m} onClick={() => setDartMult(m)}
                className={`px-2 py-1 font-bold ${dartMult === m ? "bg-sky-500/30 text-accent-text" : "bg-bg/70 text-text-muted"}`}>{m === 1 ? "S" : m === 2 ? "D" : "T"}</button>
            ))}
          </div>
          <select aria-label="Dart segment" value={dartBase} onChange={(e) => setDartBase(Number(e.target.value))} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
            {Array.from({ length: 20 }, (_, i) => 20 - i).map((n) => <option key={n} value={n}>{n}</option>)}
            <option value={25}>Bull (25/50)</option>
          </select>
          <input type="number" min={0} max={180} value={dartInput} aria-label="Throw score" onChange={(e) => setDartInput(e.target.value)}
            className="w-20 rounded-xl border border-border bg-bg/70 px-2.5 py-1 font-mono text-text" />
          {dartNote && <span className="font-medium text-warn">{dartNote}</span>}
        </div>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {roster.map((p) => {
            const rem = dartScores[p.id] ?? dartStart;
            const checkout = getDartsCheckout(rem);
            return (
              <div key={p.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 p-3">
                <div>
                  <div className="font-semibold text-text">{p.name}</div>
                  <div className="font-mono text-2xl font-bold text-text">{rem}</div>
                  {checkout && <div className="text-[11px] font-medium text-ok">Checkout: {checkout}</div>}
                </div>
                <div className="flex gap-1.5">
                  <button type="button" onClick={() => throwDarts(p.id, dartBase === 25 && dartMult === 3 ? 50 : dartVal)} className="rounded-lg bg-sky-500/20 px-2.5 py-1.5 font-semibold text-accent-text">-{dartBase === 25 && dartMult === 3 ? 50 : dartVal}</button>
                  <button type="button" onClick={() => throwDarts(p.id, Math.max(0, Math.min(180, Number(dartInput) || 0)))} className="rounded-lg bg-emerald-500 px-2.5 py-1.5 font-semibold text-on-accent">-{dartInput || 0}</button>
                </div>
              </div>
            );
          })}
        </div>
      </div>
    );
  }

  // Generic scoreboard
  const ranked = [...roster].sort((a, b) => (genLowest ? (totals[a.id] ?? 0) - (totals[b.id] ?? 0) : (totals[b.id] ?? 0) - (totals[a.id] ?? 0)));
  const leader = ranked[0];
  return (
    <div className="space-y-3 text-xs">
      <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
        <label className="inline-flex items-center gap-1 text-text-muted">Delta<input type="number" value={genDelta} onChange={(e) => setGenDelta(Number(e.target.value) || 0)} className="w-16 rounded border border-border bg-bg px-1.5 py-1 font-mono text-text" /></label>
        <label className="inline-flex items-center gap-1 text-text-muted">Target<input type="number" value={genTarget} onChange={(e) => setGenTarget(Number(e.target.value) || 0)} className="w-16 rounded border border-border bg-bg px-1.5 py-1 font-mono text-text" /></label>
        <label className="inline-flex items-center gap-1.5 text-text-muted"><input type="checkbox" checked={genLowest} onChange={(e) => setGenLowest(e.target.checked)} /> Lowest wins</label>
        <button type="button" onClick={() => { onTotalsChange(Object.fromEntries(roster.map((p) => [p.id, 0]))); setGenLog([]); }} className="ml-auto inline-flex items-center gap-1 rounded border border-border px-2 py-1 text-text-muted"><RotateCcw className="h-3 w-3" /> Reset</button>
      </div>
      <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
        {roster.map((p) => (
          <div key={p.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
            <div>
              <div className="font-semibold text-text">{p.name} {leader?.id === p.id && <span className="text-[10px] text-ok">LEAD</span>}</div>
              <div className="font-mono text-2xl font-bold text-text">{totals[p.id] ?? 0}</div>
              {genTarget > 0 && (totals[p.id] ?? 0) >= genTarget && <div className="text-[10px] text-ok">Target reached!</div>}
            </div>
            <div className="flex gap-1.5">
              <button type="button" onClick={() => applyGeneric(p.id, p.name, 1)} className="rounded-lg bg-emerald-500 px-2.5 py-1.5 font-semibold text-on-accent">+{genDelta}</button>
              <button type="button" onClick={() => applyGeneric(p.id, p.name, -1)} className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-text-muted">-{genDelta}</button>
            </div>
          </div>
        ))}
      </div>
      {genLog.length > 0 && <ul className="space-y-0.5 rounded-xl border border-border bg-bg/60 p-2 font-mono text-[11px] text-text-muted">{genLog.map((l, i) => <li key={i}>{l}</li>)}</ul>}
    </div>
  );
}
