// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { AlertTriangle, FileDown, Hand, Redo2, RotateCcw, Undo2, X } from "lucide-react";
import { useI18n } from "../../i18n";
import { exportVolleyballPdf } from "../../lib/nexscore/api";
import {
  VOLLEYBALL_HAND_SIGNALS,
  VOLLEYBALL_RULES,
  applyVolleyballPoint,
  computeLeaguePoints,
  createVolleyballMatch,
  finishMatchEarly,
  getMatchWinner,
  shouldSwitchSides,
} from "../../lib/nexscore/volleyball";
import type { VolleyballMatchState, VolleyballRulePreset, VolleyballStroke } from "../../lib/nexscore/types";

function VectorSignaturePad({
  label,
  strokes,
  onChange,
}: {
  label: string;
  strokes: VolleyballStroke[];
  onChange: (next: VolleyballStroke[]) => void;
}) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const activeStroke = useRef<VolleyballStroke | null>(null);
  const drawing = useRef(false);

  const getPos = (e: React.PointerEvent<HTMLCanvasElement>): [number, number] => {
    const rect = e.currentTarget.getBoundingClientRect();
    return [Math.round((e.clientX - rect.left) * 10) / 10, Math.round((e.clientY - rect.top) * 10) / 10];
  };

  const handleDown = (e: React.PointerEvent<HTMLCanvasElement>) => {
    drawing.current = true;
    const pt = getPos(e);
    activeStroke.current = [pt];
    const ctx = canvasRef.current?.getContext("2d");
    if (!ctx) return;
    ctx.beginPath();
    ctx.moveTo(pt[0], pt[1]);
    const accent = typeof window !== "undefined"
      ? window.getComputedStyle(document.documentElement).getPropertyValue("--faserf-accent").trim()
      : "";
    ctx.strokeStyle = accent || "oklch(0.72 0.14 235)";
    ctx.lineWidth = 2;
    ctx.lineCap = "round";
  };

  const handleMove = (e: React.PointerEvent<HTMLCanvasElement>) => {
    if (!drawing.current || !activeStroke.current) return;
    const pt = getPos(e);
    activeStroke.current.push(pt);
    const ctx = canvasRef.current?.getContext("2d");
    if (!ctx) return;
    ctx.lineTo(pt[0], pt[1]);
    ctx.stroke();
  };

  const handleUp = () => {
    if (!drawing.current) return;
    drawing.current = false;
    if (activeStroke.current && activeStroke.current.length > 0) {
      onChange([...strokes, activeStroke.current]);
    }
    activeStroke.current = null;
  };

  const clear = () => {
    const canvas = canvasRef.current;
    const ctx = canvas?.getContext("2d");
    if (canvas && ctx) ctx.clearRect(0, 0, canvas.width, canvas.height);
    onChange([]);
  };

  return (
    <div className="space-y-1.5 rounded-xl border border-border bg-bg/60 p-2.5">
      <div className="flex items-center justify-between text-[11px] text-text-muted">
        <span>{label} ({strokes.length})</span>
        <button type="button" onClick={clear} className="hover:text-text">Clear</button>
      </div>
      <canvas
        ref={canvasRef}
        width={220}
        height={68}
        aria-label={label}
        onPointerDown={handleDown}
        onPointerMove={handleMove}
        onPointerUp={handleUp}
        onPointerLeave={handleUp}
        className="w-full touch-none rounded-lg border border-dashed border-border bg-surface/60"
      />
    </div>
  );
}

export function VolleyballScoreboard({
  initialPreset = "dvv",
  onRecordResult,
}: {
  initialPreset?: VolleyballRulePreset;
  onRecordResult?: (scores: Record<string, number>) => void;
}) {
  const { t, lang } = useI18n();
  const [match, setMatch] = useState<VolleyballMatchState>(() => createVolleyballMatch(initialPreset));
  const [undoStack, setUndoStack] = useState<VolleyballMatchState[]>([]);
  const [redoStack, setRedoStack] = useState<VolleyballMatchState[]>([]);
  const [signalsOpen, setSignalsOpen] = useState(false);
  const [pdfNotice, setPdfNotice] = useState<string | null>(null);
  const [exporting, setExporting] = useState(false);

  useEffect(() => {
    setMatch(createVolleyballMatch(initialPreset));
    setUndoStack([]);
    setRedoStack([]);
    setPdfNotice(null);
  }, [initialPreset]);

  const rules = VOLLEYBALL_RULES[match.preset];
  const sideSwitch = shouldSwitchSides(match);
  const winner = getMatchWinner(match);
  const leaguePts = computeLeaguePoints(match);

  const commit = (next: VolleyballMatchState) => {
    setUndoStack((u) => [...u, match]);
    setRedoStack([]);
    setMatch(next);
  };

  const handleUndo = () => {
    const prev = undoStack[undoStack.length - 1];
    if (!prev) return;
    setUndoStack((u) => u.slice(0, -1));
    setRedoStack((r) => [...r, match]);
    setMatch(prev);
  };

  const handleRedo = () => {
    const next = redoStack[redoStack.length - 1];
    if (!next) return;
    setRedoStack((r) => r.slice(0, -1));
    setUndoStack((u) => [...u, match]);
    setMatch(next);
  };

  const switchPreset = (preset: VolleyballRulePreset) => {
    setUndoStack([]);
    setRedoStack([]);
    setMatch(createVolleyballMatch(preset));
    setPdfNotice(null);
  };

  const addPoint = (team: "A" | "B") => {
    commit(applyVolleyballPoint(match, team));
  };

  const takeTimeout = (team: "A" | "B") => {
    if (team === "A" && match.timeoutsA < rules.maxTimeoutsPerSet) {
      commit({ ...match, timeoutsA: match.timeoutsA + 1 });
    } else if (team === "B" && match.timeoutsB < rules.maxTimeoutsPerSet) {
      commit({ ...match, timeoutsB: match.timeoutsB + 1 });
    }
  };

  const handleExportPdf = async () => {
    setExporting(true);
    setPdfNotice(null);
    try {
      const res = await exportVolleyballPdf(match);
      setPdfNotice(t("nexscore.pdf_ready", { file: res.filename }));
    } catch {
      setPdfNotice(t("nexscore.pdf_offline"));
    } finally {
      setExporting(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5">
          {(["dvv", "bvv", "beach"] as VolleyballRulePreset[]).map((preset) => (
            <button
              key={preset} type="button" aria-pressed={match.preset === preset}
              onClick={() => switchPreset(preset)}
              className={`rounded-xl px-3 py-1.5 text-xs font-semibold transition ${
                match.preset === preset ? "bg-accent-soft text-accent-text ring-1 ring-accent/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"
              }`}
            >
              {VOLLEYBALL_RULES[preset].label}
            </button>
          ))}
        </div>
        <div className="flex flex-wrap gap-1.5">
          <button type="button" onClick={handleUndo} disabled={undoStack.length === 0} aria-label="Undo" className="rounded-xl border border-border bg-bg/70 p-1.5 text-text disabled:opacity-40"><Undo2 className="h-3.5 w-3.5" /></button>
          <button type="button" onClick={handleRedo} disabled={redoStack.length === 0} aria-label="Redo" className="rounded-xl border border-border bg-bg/70 p-1.5 text-text disabled:opacity-40"><Redo2 className="h-3.5 w-3.5" /></button>
          <button type="button" onClick={() => setSignalsOpen(true)} className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface-2">
            <Hand className="h-3.5 w-3.5" aria-hidden="true" /> {t("nexscore.hand_signals")} (14)
          </button>
          <button type="button" disabled={exporting} onClick={() => void handleExportPdf()} className="inline-flex items-center gap-1.5 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-accent-hover disabled:opacity-50">
            <FileDown className="h-3.5 w-3.5" aria-hidden="true" /> {exporting ? t("common.loading") : t("nexscore.export_pdf")}
          </button>
          <button type="button" onClick={() => switchPreset(match.preset)} aria-label="Reset match" className="rounded-xl border border-border bg-bg/70 p-1.5 text-text-muted hover:text-text">
            <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
          {!winner && (
            <button type="button" onClick={() => commit(finishMatchEarly(match))} className="rounded-xl border border-warn/35 bg-warn-soft px-2.5 py-1.5 text-[11px] font-medium text-warn">
              End Early
            </button>
          )}
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/50 px-3 py-1.5 text-[11px] text-text-muted">
        <span>League pts: <b className="font-mono text-text">{match.teamA} {leaguePts.a}</b> – <b className="font-mono text-text">{leaguePts.b} {match.teamB}</b></span>
        <div className="flex flex-wrap gap-2">
          <input
            value={(match.rosterA ?? []).join(", ")}
            aria-label="Team A roster"
            placeholder="Roster A (comma-sep)"
            onChange={(e) => setMatch((m) => ({ ...m, rosterA: e.target.value.split(",").map((x) => x.trim()).filter(Boolean) }))}
            className="w-36 rounded border border-border bg-surface px-1.5 py-0.5 text-[10px] text-text"
          />
          <input
            value={(match.rosterB ?? []).join(", ")}
            aria-label="Team B roster"
            placeholder="Roster B (comma-sep)"
            onChange={(e) => setMatch((m) => ({ ...m, rosterB: e.target.value.split(",").map((x) => x.trim()).filter(Boolean) }))}
            className="w-36 rounded border border-border bg-surface px-1.5 py-0.5 text-[10px] text-text"
          />
        </div>
      </div>

      {sideSwitch.switchNow && (
        <div data-side-switch="true" className="flex items-center gap-2 rounded-xl border border-warn/40 bg-warn-soft px-3 py-2 text-xs font-semibold text-warn">
          <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
          <span>{sideSwitch.reason}</span>
          <button type="button" onClick={() => commit({ ...match, sidesSwapped: !match.sidesSwapped })} className="ml-auto rounded-lg bg-warn-soft px-2 py-1 text-[11px] hover:bg-warn/30">Swap Courts</button>
        </div>
      )}
      {pdfNotice && <div className="rounded-xl border border-accent/30 bg-accent-soft px-3 py-2 text-xs text-accent-text">{pdfNotice}</div>}

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        {(["A", "B"] as const).map((side) => {
          const isA = side === "A";
          const name = isA ? match.teamA : match.teamB;
          const pts = isA ? match.pointsA : match.pointsB;
          const sets = isA ? match.setsA : match.setsB;
          const to = isA ? match.timeoutsA : match.timeoutsB;
          return (
            <div key={side} className="space-y-3 rounded-2xl border border-border bg-surface/60 p-4">
              <div className="flex items-center justify-between gap-2">
                <input value={name} aria-label={`Team ${side} name`}
                  onChange={(e) => setMatch((m) => (isA ? { ...m, teamA: e.target.value } : { ...m, teamB: e.target.value }))}
                  className="min-w-0 flex-1 rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-sm font-semibold text-text" />
                {match.serving === side && <span className="rounded-full bg-ok-soft px-2 py-0.5 text-[10px] font-semibold text-ok">SERVE</span>}
              </div>
              <div className="flex items-end justify-between">
                <div><div className="text-[11px] uppercase text-text-muted">Points</div><div className="font-mono text-4xl font-bold text-text">{pts}</div></div>
                <div className="text-right"><div className="text-[11px] uppercase text-text-muted">Sets ({rules.playAllSets ? "3×25" : `${rules.setsToWin} to win`})</div><div className="font-mono text-2xl font-semibold text-accent-text">{sets}</div></div>
              </div>
              <div className="flex gap-2">
                <button type="button" onClick={() => addPoint(side)} className="flex-1 rounded-xl bg-ok px-3 py-2 text-xs font-semibold text-on-accent hover:bg-ok/90">+1 {name}</button>
                <button type="button" disabled={to >= rules.maxTimeoutsPerSet} onClick={() => takeTimeout(side)} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text-muted hover:text-text disabled:opacity-40">
                  TO {to}/{rules.maxTimeoutsPerSet}
                </button>
              </div>
            </div>
          );
        })}
      </div>

      {match.setHistory.length > 0 && (
        <div className="flex flex-wrap items-center gap-2 text-xs text-text-muted">
          <span>Sets:</span>
          {match.setHistory.map((s, idx) => (
            <span key={idx} className="rounded-lg border border-border bg-bg/70 px-2 py-0.5 font-mono text-text">S{idx + 1}: {s.a}–{s.b}</span>
          ))}
          {winner && <span className="rounded-lg bg-ok-soft px-2 py-0.5 font-semibold text-ok">Winner: {winner}</span>}
          {winner && onRecordResult && (
            <button type="button" onClick={() => onRecordResult({ [match.teamA]: match.setsA, [match.teamB]: match.setsB })} className="ml-auto rounded-lg bg-accent-soft px-2.5 py-1 font-semibold text-accent-text">
              Save Match ({winner})
            </button>
          )}
        </div>
      )}

      <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
        <VectorSignaturePad label={t("nexscore.sig_captain_a")} strokes={match.captainStrokesA} onChange={(s) => setMatch((m) => ({ ...m, captainStrokesA: s }))} />
        <VectorSignaturePad label={t("nexscore.sig_captain_b")} strokes={match.captainStrokesB} onChange={(s) => setMatch((m) => ({ ...m, captainStrokesB: s }))} />
        <VectorSignaturePad label={t("nexscore.sig_referee")} strokes={match.refereeStrokes} onChange={(s) => setMatch((m) => ({ ...m, refereeStrokes: s }))} />
      </div>

      {signalsOpen && typeof document !== "undefined" && createPortal(
        <div role="dialog" aria-modal="true" aria-label={t("nexscore.hand_signals")} className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-sm">
          <div className="max-h-[85vh] w-full max-w-2xl overflow-y-auto rounded-2xl border border-border bg-bg p-5 shadow-2xl">
            <div className="mb-3 flex items-center justify-between">
              <h3 className="text-sm font-semibold text-text">{t("nexscore.hand_signals")} (14)</h3>
              <button type="button" aria-label="Close" onClick={() => setSignalsOpen(false)} className="rounded-lg border border-border p-1 text-text-muted hover:text-text"><X className="h-4 w-4" /></button>
            </div>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              {VOLLEYBALL_HAND_SIGNALS.map((sig) => (
                <div key={sig.id} className="rounded-xl border border-border bg-surface/60 p-3">
                  <div className="flex items-center justify-between gap-2">
                    <span className="text-xs font-semibold text-text">#{sig.id} {lang === "de" ? sig.titleDe : sig.titleEn}</span>
                    <span className="rounded bg-surface-2 px-1.5 py-0.5 text-[10px] uppercase text-text-muted">{sig.referee}</span>
                  </div>
                  <p className="mt-1 text-[11px] text-text-muted">{sig.gesture}</p>
                </div>
              ))}
            </div>
          </div>
        </div>,
        document.body,
      )}
    </div>
  );
}
