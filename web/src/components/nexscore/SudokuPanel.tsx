// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useState } from "react";
import { Lightbulb, Share2, Sparkles } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  SUDOKU_VARIANT_META,
  decodeSudokuHash,
  encodeSudokuHash,
  findSudokuConflicts,
  generateSudoku,
  getSudokuHint,
  isDiagonalCell,
  isHyperCell,
} from "../../lib/nexscore/sudoku";
import type { SudokuMode, SudokuTheme, SudokuVariant } from "../../lib/nexscore/types";

const THEME_STYLES: Record<SudokuTheme, string> = {
  glass: "border-sky-400/25 bg-surface/60 text-text",
  paper: "border-amber-700/30 bg-amber-50 text-zinc-900",
  neon: "border-fuchsia-400/40 bg-zinc-950 text-fuchsia-200",
  forest: "border-emerald-400/30 bg-emerald-950/70 text-emerald-100",
};

const MODES: Array<{ id: SudokuMode; label: string }> = [
  { id: "casual", label: "Casual" },
  { id: "timed", label: "Timed" },
  { id: "zen", label: "Zen" },
];

const VARIANTS: SudokuVariant[] = ["standard", "diagonal", "hyper", "mini6x6"];
const THEMES: SudokuTheme[] = ["glass", "paper", "neon", "forest"];

export function SudokuPanel() {
  const { t } = useI18n();
  const initialFromHash = useMemo(
    () => (typeof window !== "undefined" ? decodeSudokuHash(window.location.hash) : null),
    [],
  );

  const [variant, setVariant] = useState<SudokuVariant>(initialFromHash?.variant ?? "standard");
  const [level, setLevel] = useState<number>(initialFromHash?.level ?? 1);
  const [seedOverride, setSeedOverride] = useState<number | undefined>(initialFromHash?.seed);
  const [mode, setMode] = useState<SudokuMode>("casual");
  const [theme, setTheme] = useState<SudokuTheme>("glass");
  const [selected, setSelected] = useState<number | null>(null);
  const [elapsed, setElapsed] = useState(0);
  const [hintMsg, setHintMsg] = useState<string | null>(null);
  const [shareMsg, setShareMsg] = useState<string | null>(null);

  const puzzle = useMemo(() => generateSudoku(variant, level, seedOverride), [variant, level, seedOverride]);
  const [board, setBoard] = useState<number[]>(() => [...puzzle.givens]);

  useEffect(() => {
    setBoard([...puzzle.givens]);
    setSelected(null);
    setElapsed(0);
    setHintMsg(null);
  }, [puzzle]);

  useEffect(() => {
    if (mode !== "timed") return;
    const id = window.setInterval(() => setElapsed((s) => s + 1), 1000);
    return () => window.clearInterval(id);
  }, [mode, puzzle]);

  const conflicts = useMemo(() => findSudokuConflicts([...board], puzzle), [board, puzzle]);
  const solved = board.every((v, i) => v !== 0 && v === puzzle.solution[i]);

  const setCellValue = (val: number) => {
    if (selected === null || puzzle.givens[selected] !== 0) return;
    setBoard((prev) => prev.map((c, idx) => (idx === selected ? val : c)));
  };

  const handleHint = () => {
    const hint = getSudokuHint([...board], puzzle);
    if (!hint) {
      setHintMsg("Puzzle complete — no hints needed.");
      return;
    }
    setSelected(hint.index);
    setBoard((prev) => prev.map((c, idx) => (idx === hint.index ? hint.value : c)));
    setHintMsg(hint.reason);
  };

  const handleShare = () => {
    const hash = encodeSudokuHash(variant, level, puzzle.seed);
    if (typeof window !== "undefined") {
      try {
        window.history.replaceState(null, "", hash);
      } catch {
        // Ignore history restriction
      }
      if (navigator?.clipboard?.writeText) {
        void navigator.clipboard.writeText(`${window.location.origin}${window.location.pathname}${hash}`).catch(() => {});
      }
    }
    setShareMsg(t("nexscore.sudoku_shared", { hash }));
  };

  const handleSelectVariant = (next: SudokuVariant) => {
    setSeedOverride(undefined);
    setVariant(next);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5" role="tablist" aria-label="Sudoku variants">
          {VARIANTS.map((v) => (
            <button
              key={v}
              role="tab"
              type="button"
              aria-selected={variant === v}
              onClick={() => handleSelectVariant(v)}
              className={`rounded-xl px-3 py-1.5 text-xs font-semibold transition ${
                variant === v
                  ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                  : "border border-border bg-surface/60 text-text-muted hover:text-text"
              }`}
            >
              {SUDOKU_VARIANT_META[v].label}
            </button>
          ))}
        </div>

        <div className="flex flex-wrap items-center gap-1.5">
          {MODES.map((m) => (
            <button
              key={m.id}
              type="button"
              aria-pressed={mode === m.id}
              onClick={() => setMode(m.id)}
              className={`rounded-lg px-2 py-1 text-[11px] font-medium ${
                mode === m.id ? "bg-emerald-500/20 text-ok ring-1 ring-emerald-400/30" : "border border-border bg-bg/70 text-text-muted"
              }`}
            >
              {m.label}
            </button>
          ))}
          {THEMES.map((th) => (
            <button
              key={th}
              type="button"
              aria-pressed={theme === th}
              onClick={() => setTheme(th)}
              className={`rounded-lg px-2 py-1 text-[11px] capitalize ${
                theme === th ? "bg-violet-500/25 text-violet-200 ring-1 ring-violet-400/40" : "border border-border bg-bg/70 text-text-muted"
              }`}
            >
              {th}
            </button>
          ))}
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-2 rounded-2xl border border-border bg-surface/50 px-3 py-2 text-xs">
        <label className="inline-flex items-center gap-2 text-text-muted">
          <span>Campaign Level</span>
          <select
            aria-label="Campaign level"
            value={level}
            onChange={(e) => {
              setSeedOverride(undefined);
              setLevel(Number(e.target.value));
            }}
            className="rounded-lg border border-border bg-bg px-2 py-1 text-text"
          >
            {Array.from({ length: 20 }, (_, i) => i + 1).map((lv) => (
              <option key={lv} value={lv}>
                Level {lv} / 20
              </option>
            ))}
          </select>
        </label>
        {mode === "timed" && (
          <span className="rounded-lg bg-bg/70 px-2 py-1 font-mono text-text">
            {String(Math.floor(elapsed / 60)).padStart(2, "0")}:{String(elapsed % 60).padStart(2, "0")}
          </span>
        )}
        <button
          type="button"
          onClick={handleHint}
          className="inline-flex items-center gap-1 rounded-xl bg-amber-500/20 px-3 py-1 font-semibold text-warn ring-1 ring-amber-400/30 hover:bg-amber-500/30"
        >
          <Lightbulb className="h-3.5 w-3.5" aria-hidden="true" />
          {t("nexscore.sudoku_hint")}
        </button>
        <button
          type="button"
          onClick={handleShare}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1 text-text hover:bg-surface-2"
        >
          <Share2 className="h-3.5 w-3.5" aria-hidden="true" />
          Share Hash
        </button>
        <span className="ml-auto text-[11px] text-text-muted">{SUDOKU_VARIANT_META[variant].desc}</span>
      </div>

      {hintMsg && <div className="rounded-xl border border-amber-400/30 bg-amber-500/10 px-3 py-2 text-xs text-warn">{hintMsg}</div>}
      {shareMsg && <div className="rounded-xl border border-sky-400/30 bg-sky-500/10 px-3 py-2 font-mono text-xs text-accent-text">{shareMsg}</div>}
      {solved && (
        <div className="flex items-center gap-2 rounded-xl border border-emerald-400/40 bg-emerald-500/15 px-3 py-2 text-xs font-semibold text-ok">
          <Sparkles className="h-4 w-4" aria-hidden="true" />
          Level {level} solved!
        </div>
      )}

      <div className={`mx-auto max-w-md rounded-2xl border p-3 ${THEME_STYLES[theme]}`}>
        <div
          className="grid gap-0.5"
          style={{ gridTemplateColumns: `repeat(${puzzle.size}, minmax(0, 1fr))` }}
          role="grid"
          aria-label={`Sudoku ${variant} board`}
        >
          {board.map((val, idx) => {
            const row = Math.floor(idx / puzzle.size);
            const col = idx % puzzle.size;
            const given = puzzle.givens[idx] !== 0;
            const isSel = selected === idx;
            const hasConflict = conflicts.has(idx);
            const diagTint = variant === "diagonal" && isDiagonalCell(row, col, puzzle.size);
            const hyperTint = variant === "hyper" && isHyperCell(row, col);
            const thickRight = (col + 1) % puzzle.boxCols === 0 && col !== puzzle.size - 1;
            const thickBottom = (row + 1) % puzzle.boxRows === 0 && row !== puzzle.size - 1;

            return (
              <button
                key={idx}
                type="button"
                onClick={() => setSelected(idx)}
                className={`aspect-square rounded text-sm font-mono transition ${
                  thickRight ? "mr-1" : ""
                } ${thickBottom ? "mb-1" : ""} ${
                  hasConflict
                    ? "bg-rose-500/30 font-bold text-rose-200 ring-1 ring-rose-400"
                    : isSel
                      ? "bg-sky-500/35 font-bold ring-2 ring-sky-400"
                      : diagTint || hyperTint
                        ? "bg-sky-500/15"
                        : "bg-black/10 hover:bg-black/20"
                } ${given ? "font-bold opacity-100" : "opacity-90"}`}
              >
                {val || ""}
              </button>
            );
          })}
        </div>

        <div className="mt-3 flex flex-wrap justify-center gap-1.5">
          {Array.from({ length: puzzle.size }, (_, i) => i + 1).map((n) => (
            <button
              key={n}
              type="button"
              onClick={() => setCellValue(n)}
              className="h-8 w-8 rounded-lg border border-current/25 bg-black/15 font-mono text-xs font-semibold hover:bg-sky-500/30"
            >
              {n}
            </button>
          ))}
          <button
            type="button"
            onClick={() => setCellValue(0)}
            className="h-8 rounded-lg border border-current/25 bg-black/15 px-2.5 text-xs hover:bg-rose-500/20"
          >
            Clear
          </button>
        </div>
      </div>
    </div>
  );
}
