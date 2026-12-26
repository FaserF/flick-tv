// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Dices, Redo2, RotateCcw, Undo2 } from "lucide-react";
import {
  KNIFFEL_CATEGORIES,
  applyDartsThrow,
  calcKniffelScorecard,
  calcThreeDartAverage,
  getDartsCheckout,
  scoreQwixxRow,
  scoreQwixxTotal,
  type DartsFinishType,
  type DartsStartType,
  type KniffelCategoryId,
  type QwixxVariant,
} from "../../lib/nexscore/engines";
import type { NexScorePlayer, ScoreboardId } from "../../lib/nexscore/types";

type QwixxColor = "red" | "yellow" | "green" | "blue";
interface QwixxSheet {
  marks: Record<QwixxColor, number[]>;
  locked: Record<QwixxColor, boolean>;
  misthrows: boolean[];
}

const QWIXX_ROWS_CLASSIC: Array<{ id: QwixxColor; nums: number[]; cls: string }> = [
  { id: "red", nums: [2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], cls: "bg-rose-500/20 text-err border-rose-400/40" },
  { id: "yellow", nums: [2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12], cls: "bg-amber-500/20 text-warn border-amber-400/40" },
  { id: "green", nums: [12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2], cls: "bg-emerald-500/20 text-ok border-emerald-400/40" },
  { id: "blue", nums: [12, 11, 10, 9, 8, 7, 6, 5, 4, 3, 2], cls: "bg-sky-500/20 text-accent-text border-sky-400/40" },
];

const MIXED_NUMS: Record<QwixxColor, number[]> = {
  red: [10, 6, 2, 8, 3, 4, 12, 5, 9, 7, 11],
  yellow: [9, 12, 4, 6, 7, 2, 11, 3, 5, 8, 10],
  green: [8, 2, 10, 12, 6, 9, 7, 4, 11, 3, 5],
  blue: [7, 10, 3, 8, 12, 5, 2, 11, 6, 9, 4],
};

const emptySheet = (): QwixxSheet => ({
  marks: { red: [], yellow: [], green: [], blue: [] },
  locked: { red: false, yellow: false, green: false, blue: false },
  misthrows: [false, false, false, false],
});

interface DiceMiscSnapshot {
  totals: Record<string, number>;
  dartScores: Record<string, number>;
  qxSheets: Record<string, QwixxSheet>;
  kniffelCards: Record<string, Partial<Record<KniffelCategoryId, number>>>;
}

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
  const [undoStack, setUndoStack] = useState<DiceMiscSnapshot[]>([]);
  const [redoStack, setRedoStack] = useState<DiceMiscSnapshot[]>([]);

  // Qwixx per-player tabbed sheets + variant
  const [qxVariant, setQxVariant] = useState<QwixxVariant>("classic");
  const [qxActivePid, setQxActivePid] = useState<string>(roster[0]?.id ?? "");
  const [qxSheets, setQxSheets] = useState<Record<string, QwixxSheet>>({});

  // Kniffel 13-cat scorecards + bonus Yahtzee + dice roller helper
  const [kniffelCards, setKniffelCards] = useState<Record<string, Partial<Record<KniffelCategoryId, number>>>>({});
  const [bonusYahtzees, setBonusYahtzees] = useState<Record<string, number>>({});
  const [helperDice, setHelperDice] = useState<number[]>([1, 2, 3, 4, 5]);

  // Darts S/D/T + finish/start type + 3-dart avg tracking
  const [dartInput, setDartInput] = useState("60");
  const [dartMult, setDartMult] = useState<1 | 2 | 3>(1);
  const [dartBase, setDartBase] = useState(20);
  const [dartStartType, setDartStartType] = useState<DartsStartType>("straight_in");
  const [dartFinishType, setDartFinishType] = useState<DartsFinishType>("double_out");
  const [dartStats, setDartStats] = useState<Record<string, { scored: number; darts: number }>>({});
  const [dartNote, setDartNote] = useState<string | null>(null);

  // Generic
  const [genDelta, setGenDelta] = useState(10);
  const [genTarget, setGenTarget] = useState(100);
  const [genLowest, setGenLowest] = useState(false);
  const [genLog, setGenLog] = useState<string[]>([]);

  const pushSnap = () => {
    setUndoStack((u) => [...u.slice(-19), { totals, dartScores, qxSheets, kniffelCards }]);
    setRedoStack([]);
  };

  const handleUndo = () => {
    const snap = undoStack[undoStack.length - 1];
    if (!snap) return;
    setUndoStack((u) => u.slice(0, -1));
    setRedoStack((r) => [...r, { totals, dartScores, qxSheets, kniffelCards }]);
    onTotalsChange(snap.totals);
    onDartChange(dartStart, snap.dartScores);
    setQxSheets(snap.qxSheets);
    setKniffelCards(snap.kniffelCards);
  };

  const handleRedo = () => {
    const snap = redoStack[redoStack.length - 1];
    if (!snap) return;
    setRedoStack((r) => r.slice(0, -1));
    setUndoStack((u) => [...u, { totals, dartScores, qxSheets, kniffelCards }]);
    onTotalsChange(snap.totals);
    onDartChange(dartStart, snap.dartScores);
    setQxSheets(snap.qxSheets);
    setKniffelCards(snap.kniffelCards);
  };

  const activeQxId = roster.some((p) => p.id === qxActivePid) ? qxActivePid : (roster[0]?.id ?? "p-1");
  const sheet = qxSheets[activeQxId] ?? emptySheet();
  const rows = QWIXX_ROWS_CLASSIC.map((r) => ({ ...r, nums: qxVariant === "mixedNumbers" ? MIXED_NUMS[r.id] : r.nums }));

  const updateSheet = (nextSheet: QwixxSheet) => {
    pushSnap();
    const mis = nextSheet.misthrows.filter(Boolean).length;
    const counts = rows.map((r) => nextSheet.marks[r.id].length + (nextSheet.locked[r.id] ? 1 : 0));
    setQxSheets((prev) => ({ ...prev, [activeQxId]: nextSheet }));
    onTotalsChange({ ...totals, [activeQxId]: scoreQwixxTotal(counts, mis) });
  };

  const updateKniffel = (pid: string, cat: KniffelCategoryId, val: string) => {
    pushSnap();
    const parsed = val === "" ? undefined : Math.max(0, Number(val) || 0);
    setKniffelCards((prev) => {
      const card = { ...(prev[pid] ?? {}) };
      if (parsed === undefined) delete card[cat];
      else card[cat] = parsed;
      onTotalsChange({ ...totals, [pid]: calcKniffelScorecard(card, bonusYahtzees[pid] ?? 0).total });
      return { ...prev, [pid]: card };
    });
  };

  const throwDarts = (pid: string, amount: number, dartsCount: number, isDoubleOrTriple: boolean) => {
    pushSnap();
    const cur = dartScores[pid] ?? dartStart;
    const res = applyDartsThrow(cur, amount, dartFinishType, isDoubleOrTriple);
    onDartChange(dartStart, { ...dartScores, [pid]: res.next });
    if (!res.bust) {
      setDartStats((prev) => {
        const st = prev[pid] ?? { scored: 0, darts: 0 };
        return { ...prev, [pid]: { scored: st.scored + amount, darts: st.darts + dartsCount } };
      });
    }
    setDartNote(res.bust ? `BUST! (${dartFinishType})` : res.finished ? "Checkout! Leg finished." : null);
  };

  const undoRedoBar = (
    <div className="flex items-center gap-1.5">
      <button type="button" onClick={handleUndo} disabled={undoStack.length === 0} aria-label="Undo" className="rounded-lg border border-border bg-bg/70 p-1.5 text-text disabled:opacity-40"><Undo2 className="h-3.5 w-3.5" /></button>
      <button type="button" onClick={handleRedo} disabled={redoStack.length === 0} aria-label="Redo" className="rounded-lg border border-border bg-bg/70 p-1.5 text-text disabled:opacity-40"><Redo2 className="h-3.5 w-3.5" /></button>
    </div>
  );

  if (active === "qwixx") {
    const misCount = sheet.misthrows.filter(Boolean).length;
    const rowScores = rows.map((r) => scoreQwixxRow(sheet.marks[r.id].length + (sheet.locked[r.id] ? 1 : 0)));
    const grand = rowScores.reduce((a, b) => a + b, 0) - misCount * 5;
    return (
      <div className="space-y-3 text-xs">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex flex-wrap gap-1" role="tablist" aria-label="Qwixx player sheets">
            {roster.map((p) => (
              <button key={p.id} role="tab" type="button" aria-selected={activeQxId === p.id} onClick={() => setQxActivePid(p.id)}
                className={`rounded-lg px-2.5 py-1 font-semibold ${activeQxId === p.id ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-bg/60 text-text-muted"}`}>
                {p.name} ({totals[p.id] ?? 0})
              </button>
            ))}
          </div>
          <div className="flex items-center gap-2">
            {undoRedoBar}
            <select aria-label="Qwixx variant" value={qxVariant} onChange={(e) => setQxVariant(e.target.value as QwixxVariant)} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
              <option value="classic">Classic</option><option value="mixedColors">Mixed Colors</option><option value="mixedNumbers">Mixed Numbers</option>
            </select>
          </div>
        </div>
        {rows.map((row, rIdx) => (
          <div key={row.id} className="flex flex-wrap items-center gap-1">
            {row.nums.map((num, cIdx) => {
              const marked = sheet.marks[row.id].includes(num);
              const altCls = qxVariant === "mixedColors" ? QWIXX_ROWS_CLASSIC[(rIdx + Math.floor(cIdx / 3)) % 4].cls : row.cls;
              return (
                <button key={num} type="button" aria-pressed={marked}
                  onClick={() => updateSheet({ ...sheet, marks: { ...sheet.marks, [row.id]: marked ? sheet.marks[row.id].filter((x) => x !== num) : [...sheet.marks[row.id], num] } })}
                  className={`h-8 w-8 rounded-lg border font-mono font-bold ${marked ? "border-emerald-400 bg-emerald-500/35 text-text" : altCls}`}>
                  {marked ? "X" : num}
                </button>
              );
            })}
            <button type="button" disabled={sheet.marks[row.id].length < 5 && !sheet.locked[row.id]}
              onClick={() => updateSheet({ ...sheet, locked: { ...sheet.locked, [row.id]: !sheet.locked[row.id] } })}
              className={`rounded-lg border px-2 py-1 font-semibold ${sheet.locked[row.id] ? "border-amber-400 bg-amber-500/30 text-warn" : "border-border bg-bg/70 text-text-muted disabled:opacity-40"}`}>
              {sheet.locked[row.id] ? "Locked (+1)" : "Lock"}
            </button>
            <span className="ml-auto font-mono font-bold text-text">{rowScores[rIdx]}</span>
          </div>
        ))}
        <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
          <span className="text-text-muted">Misthrows (-5):</span>
          {sheet.misthrows.map((m, i) => (
            <button key={i} type="button" aria-pressed={m} aria-label={`Misthrow ${i + 1}`}
              onClick={() => updateSheet({ ...sheet, misthrows: sheet.misthrows.map((v, idx) => (idx === i ? !v : v)) })}
              className={`h-7 w-7 rounded border font-mono font-bold ${m ? "border-rose-400 bg-rose-500/30 text-err" : "border-border bg-bg text-text-muted"}`}>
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
      <div className="space-y-2 text-xs">
        <div className="flex flex-wrap items-center justify-between gap-2">
          {undoRedoBar}
          <div className="flex items-center gap-1.5">
            {helperDice.map((d, i) => <span key={i} className="inline-flex h-7 w-7 items-center justify-center rounded-lg border border-border bg-bg font-mono font-bold text-text">{d}</span>)}
            <button type="button" onClick={() => setHelperDice(Array.from({ length: 5 }, () => 1 + Math.floor(Math.random() * 6)))} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-text"><Dices className="h-3.5 w-3.5" /> Roll Helper</button>
          </div>
        </div>
        <div className="overflow-x-auto">
          <table className="w-full text-left font-mono">
            <thead><tr className="text-text-muted"><th className="px-2 py-1 font-sans">Category</th>{roster.map((p) => <th key={p.id} className="px-2 py-1">{p.name}</th>)}</tr></thead>
            <tbody>
              {KNIFFEL_CATEGORIES.map((cat) => (
                <tr key={cat.id} className="border-t border-border/60">
                  <td className="px-2 py-1 font-sans text-text">{cat.label}</td>
                  {roster.map((p) => (
                    <td key={p.id} className="px-1 py-0.5"><input type="number" min={0} aria-label={`${p.name} ${cat.id}`} value={kniffelCards[p.id]?.[cat.id] ?? ""} onChange={(e) => updateKniffel(p.id, cat.id, e.target.value)} className="w-16 rounded border border-border bg-bg/70 px-1.5 py-0.5 text-text" /></td>
                  ))}
                </tr>
              ))}
              <tr className="border-t border-border/60">
                <td className="px-2 py-1 font-sans text-text">Bonus Yahtzee (+100)</td>
                {roster.map((p) => (
                  <td key={p.id} className="px-1 py-0.5">
                    <button type="button" onClick={() => {
                      const nextB = (bonusYahtzees[p.id] ?? 0) + 1;
                      setBonusYahtzees((b) => ({ ...b, [p.id]: nextB }));
                      onTotalsChange({ ...totals, [p.id]: calcKniffelScorecard(kniffelCards[p.id] ?? {}, nextB).total });
                    }} className="rounded bg-amber-500/20 px-2 py-0.5 text-[11px] font-semibold text-warn">+{bonusYahtzees[p.id] ?? 0}</button>
                  </td>
                ))}
              </tr>
              <tr className="border-t border-border font-bold text-accent-text">
                <td className="px-2 py-1 font-sans">Bonus (+35 @63)</td>
                {roster.map((p) => { const s = calcKniffelScorecard(kniffelCards[p.id] ?? {}, bonusYahtzees[p.id] ?? 0); return <td key={p.id} className="px-2 py-1">{s.upperSum} (+{s.upperBonus})</td>; })}
              </tr>
              <tr className="border-t border-border font-bold text-ok">
                <td className="px-2 py-1 font-sans">Total</td>
                {roster.map((p) => <td key={p.id} className="px-2 py-1">{calcKniffelScorecard(kniffelCards[p.id] ?? {}, bonusYahtzees[p.id] ?? 0).total}</td>)}
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    );
  }

  if (active === "darts") {
    const dartVal = dartBase === 25 && dartMult === 3 ? 50 : dartBase * dartMult;
    return (
      <div className="space-y-3 text-xs">
        <div className="flex flex-wrap items-center gap-2">
          {undoRedoBar}
          {([301, 501] as const).map((start) => (
            <button key={start} type="button" aria-pressed={dartStart === start} onClick={() => { onDartChange(start, Object.fromEntries(roster.map((p) => [p.id, start]))); setDartStats({}); setDartNote(null); }}
              className={`rounded-xl px-3 py-1.5 font-semibold ${dartStart === start ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-bg/70 text-text-muted"}`}>{start}</button>
          ))}
          <select aria-label="Start type" value={dartStartType} onChange={(e) => setDartStartType(e.target.value as DartsStartType)} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
            <option value="straight_in">Straight In</option><option value="double_in">Double In</option>
          </select>
          <select aria-label="Finish type" value={dartFinishType} onChange={(e) => setDartFinishType(e.target.value as DartsFinishType)} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
            <option value="double_out">Double Out</option><option value="straight_out">Straight Out</option><option value="master_out">Master Out</option>
          </select>
          <div className="inline-flex overflow-hidden rounded-lg border border-border">
            {([1, 2, 3] as const).map((m) => (
              <button key={m} type="button" aria-pressed={dartMult === m} onClick={() => setDartMult(m)} className={`px-2 py-1 font-bold ${dartMult === m ? "bg-sky-500/30 text-accent-text" : "bg-bg/70 text-text-muted"}`}>{m === 1 ? "S" : m === 2 ? "D" : "T"}</button>
            ))}
          </div>
          <select aria-label="Dart segment" value={dartBase} onChange={(e) => setDartBase(Number(e.target.value))} className="rounded-lg border border-border bg-bg px-2 py-1 text-text">
            {Array.from({ length: 20 }, (_, i) => 20 - i).map((n) => <option key={n} value={n}>{n}</option>)}<option value={25}>Bull (25/50)</option>
          </select>
          <input type="number" min={0} max={180} value={dartInput} aria-label="Throw score" onChange={(e) => setDartInput(e.target.value)} className="w-16 rounded-xl border border-border bg-bg/70 px-2 py-1 font-mono text-text" />
          {dartNote && <span className="font-medium text-warn">{dartNote}</span>}
        </div>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {roster.map((p) => {
            const rem = dartScores[p.id] ?? dartStart;
            const st = dartStats[p.id] ?? { scored: 0, darts: 0 };
            const checkout = getDartsCheckout(rem);
            return (
              <div key={p.id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 p-3">
                <div>
                  <div className="font-semibold text-text">{p.name}</div>
                  <div className="font-mono text-2xl font-bold text-text">{rem}</div>
                  <div className="text-[10px] text-text-muted">3-Dart Avg: <b className="font-mono text-text">{calcThreeDartAverage(st.scored, st.darts)}</b></div>
                  {checkout && <div className="text-[11px] font-medium text-ok">Checkout: {checkout}</div>}
                </div>
                <div className="flex gap-1.5">
                  <button type="button" onClick={() => throwDarts(p.id, dartVal, 1, dartMult >= 2 || dartVal === 50)} className="rounded-lg bg-sky-500/20 px-2.5 py-1.5 font-semibold text-accent-text">-{dartVal}</button>
                  <button type="button" onClick={() => throwDarts(p.id, Math.max(0, Math.min(180, Number(dartInput) || 0)), 3, true)} className="rounded-lg bg-emerald-500 px-2.5 py-1.5 font-semibold text-on-accent">-{dartInput || 0}</button>
                </div>
              </div>
            );
          })}
        </div>
      </div>
    );
  }

  const ranked = [...roster].sort((a, b) => (genLowest ? (totals[a.id] ?? 0) - (totals[b.id] ?? 0) : (totals[b.id] ?? 0) - (totals[a.id] ?? 0)));
  const leader = ranked[0];
  return (
    <div className="space-y-3 text-xs">
      <div className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-bg/60 p-2.5">
        {undoRedoBar}
        <label className="inline-flex items-center gap-1 text-text-muted">Delta<input type="number" value={genDelta} onChange={(e) => setGenDelta(Number(e.target.value) || 0)} className="w-16 rounded border border-border bg-bg px-1.5 py-1 font-mono text-text" /></label>
        <label className="inline-flex items-center gap-1 text-text-muted">Target<input type="number" value={genTarget} onChange={(e) => setGenTarget(Number(e.target.value) || 0)} className="w-16 rounded border border-border bg-bg px-1.5 py-1 font-mono text-text" /></label>
        <label className="inline-flex items-center gap-1.5 text-text-muted"><input type="checkbox" checked={genLowest} onChange={(e) => setGenLowest(e.target.checked)} /> Lowest wins</label>
        <button type="button" onClick={() => { pushSnap(); onTotalsChange(Object.fromEntries(roster.map((p) => [p.id, 0]))); setGenLog([]); }} className="ml-auto inline-flex items-center gap-1 rounded border border-border px-2 py-1 text-text-muted"><RotateCcw className="h-3 w-3" /> Reset</button>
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
              <button type="button" onClick={() => { pushSnap(); const n = (totals[p.id] ?? 0) + genDelta; onTotalsChange({ ...totals, [p.id]: n }); setGenLog((l) => [`${p.name}: +${genDelta} → ${n}`, ...l].slice(0, 8)); }} className="rounded-lg bg-emerald-500 px-2.5 py-1.5 font-semibold text-on-accent">+{genDelta}</button>
              <button type="button" onClick={() => { pushSnap(); const n = (totals[p.id] ?? 0) - genDelta; onTotalsChange({ ...totals, [p.id]: n }); setGenLog((l) => [`${p.name}: -${genDelta} → ${n}`, ...l].slice(0, 8)); }} className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-text-muted">-{genDelta}</button>
            </div>
          </div>
        ))}
      </div>
      {genLog.length > 0 && <ul className="space-y-0.5 rounded-xl border border-border bg-bg/60 p-2 font-mono text-[11px] text-text-muted">{genLog.map((l, i) => <li key={i}>{l}</li>)}</ul>}
    </div>
  );
}
