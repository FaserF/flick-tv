// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useMemo, useState } from "react";
import { createPortal } from "react-dom";
import { BarChart3, Calendar, HelpCircle, Lightbulb, Pencil, PlusSquare, Redo2, Share2, Sparkles, Undo2, X } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  SUDOKU_VARIANT_META,
  createCustomSudokuPuzzle,
  decodeSudokuHash,
  decodeSudokuShareCode,
  difficultyToLevel,
  encodeSudokuHash,
  encodeSudokuShareCode,
  findSudokuConflicts,
  generateDailySudoku,
  generateSudoku,
  getSudokuHint,
  isDiagonalCell,
  isHyperCell,
  loadCampaignProgress,
  loadSudokuStats,
  recordCampaignWin,
  recordSudokuResult,
  type SudokuCampaignLevel,
  type SudokuPuzzle,
  type SudokuStats,
} from "../../lib/nexscore/sudoku";
import type { SyncedSudokuClaim } from "../../lib/nexscore/syncEngine";
import type { SudokuDifficulty, SudokuMode, SudokuMultiplayerMode, SudokuTheme, SudokuVariant } from "../../lib/nexscore/types";
import { SudokuModesBar } from "./SudokuModesBar";

const THEME_STYLES: Record<SudokuTheme, string> = {
  aether: "border-sky-400/30 bg-surface/60 text-text",
  zen: "border-emerald-400/30 bg-emerald-950/60 text-emerald-100",
  midnight: "border-indigo-400/30 bg-slate-950 text-slate-100", // @allow-hardcoded-dark: intentional dark Sudoku board theme
  cyberpunk: "border-fuchsia-400/45 bg-zinc-950 text-fuchsia-200", // @allow-hardcoded-dark: intentional dark Sudoku board theme
};

const MODES: Array<{ id: SudokuMode; label: string }> = [
  { id: "classic", label: "Classic" },
  { id: "zen", label: "Zen" },
  { id: "timeAttack", label: "Time Attack" },
];
const DIFFS: SudokuDifficulty[] = ["easy", "medium", "hard", "expert"];
const VARIANTS: SudokuVariant[] = ["standard", "diagonal", "hyper", "mini6x6"];
const THEMES: SudokuTheme[] = ["aether", "zen", "midnight", "cyberpunk"];
const TIME_ATTACK_SEC = 300;
const MAX_MISTAKES = 3;

export function SudokuPanel({
  coopClaims = {},
  onSendClaim,
  onStatsSync,
}: {
  coopClaims?: Record<number, SyncedSudokuClaim>;
  onSendClaim?: (claim: { cell: number; row?: number; col?: number; value?: number | null }) => void;
  onStatsSync?: (stats: SudokuStats) => void;
}) {
  const { t } = useI18n();
  const initialFromHash = useMemo(
    () => (typeof window !== "undefined" ? decodeSudokuHash(window.location.hash) : null),
    [],
  );

  const [variant, setVariant] = useState<SudokuVariant>(initialFromHash?.variant ?? "standard");
  const [difficulty, setDifficulty] = useState<SudokuDifficulty>("easy");
  const [level, setLevel] = useState<number>(initialFromHash?.level ?? 1);
  const [customPuzzle, setCustomPuzzle] = useState<SudokuPuzzle | null>(null);
  const [seedOverride, setSeedOverride] = useState<number | undefined>(initialFromHash?.seed);
  const [mode, setMode] = useState<SudokuMode>("classic");
  const [mpMode, setMpMode] = useState<SudokuMultiplayerMode>("solo");
  const [campaignOpen, setCampaignOpen] = useState(false);
  const [activeCampaignLvl, setActiveCampaignLvl] = useState<number | null>(null);
  const [completedLevels, setCompletedLevels] = useState<number[]>(() => loadCampaignProgress());
  const [botScore, setBotScore] = useState(0);
  const [humanScore, setHumanScore] = useState(0);
  const [theme, setTheme] = useState<SudokuTheme>("aether");
  const [selected, setSelected] = useState<number | null>(null);
  const [notesMode, setNotesMode] = useState(false);
  const [notes, setNotes] = useState<Record<number, number[]>>({});
  const [mistakes, setMistakes] = useState(0);
  const [elapsed, setElapsed] = useState(0);
  const [hintMsg, setHintMsg] = useState<string | null>(null);
  const [shareMsg, setShareMsg] = useState<string | null>(null);
  const [shareInput, setShareInput] = useState("");
  const [creatorOpen, setCreatorOpen] = useState(false);
  const [creatorGrid, setCreatorGrid] = useState<number[]>([]);
  const [tutorialOpen, setTutorialOpen] = useState(false);
  const [showStats, setShowStats] = useState(false);
  const [stats, setStats] = useState<SudokuStats>(() => loadSudokuStats());
  const [recordedKey, setRecordedKey] = useState<string | null>(null);

  const generated = useMemo(
    () => generateSudoku(variant, level, seedOverride, seedOverride ? undefined : difficulty),
    [variant, level, seedOverride, difficulty],
  );
  const puzzle = customPuzzle ?? generated;

  const [board, setBoard] = useState<number[]>(() => [...puzzle.givens]);
  const [undoStack, setUndoStack] = useState<number[][]>([]);
  const [redoStack, setRedoStack] = useState<number[][]>([]);

  useEffect(() => {
    setBoard([...puzzle.givens]);
    setNotes({});
    setUndoStack([]);
    setRedoStack([]);
    setMistakes(0);
    setElapsed(0);
    setSelected(null);
    setHintMsg(null);
    setRecordedKey(null);
  }, [puzzle]);

  const conflicts = useMemo(() => findSudokuConflicts([...board], puzzle), [board, puzzle]);
  const solved = !creatorOpen && board.length === puzzle.solution.length && board.every((v, i) => v !== 0 && v === puzzle.solution[i]);
  const failedClassic = mode === "classic" && mistakes >= MAX_MISTAKES;
  const timedOut = mode === "timeAttack" && elapsed >= TIME_ATTACK_SEC;
  const gameOver = !solved && (failedClassic || timedOut);

  useEffect(() => {
    if (creatorOpen || solved || gameOver || mode === "zen") return;
    const id = window.setInterval(() => setElapsed((s) => s + 1), 1000);
    return () => window.clearInterval(id);
  }, [creatorOpen, mode, solved, gameOver, puzzle]);

  useEffect(() => {
    const key = `${puzzle.variant}:${puzzle.seed}:${solved ? "w" : gameOver ? "l" : ""}`;
    if ((solved || gameOver) && recordedKey !== key) {
      const nextStats = recordSudokuResult(solved, elapsed);
      setStats(nextStats);
      onStatsSync?.(nextStats);
      if (solved && activeCampaignLvl !== null) {
        setCompletedLevels(recordCampaignWin(activeCampaignLvl));
      }
      setRecordedKey(key);
    }
  }, [solved, gameOver, puzzle, elapsed, recordedKey, activeCampaignLvl, onStatsSync]);

  // Apply incoming Co-op claims onto the board
  useEffect(() => {
    if (mpMode !== "coop") return;
    const entries = Object.values(coopClaims);
    if (entries.length === 0) return;
    setBoard((prev) => {
      let changed = false;
      const next = [...prev];
      for (const c of entries) {
        if (!c.release && c.cell >= 0 && c.cell < next.length && typeof c.value === "number" && puzzle.givens[c.cell] === 0 && next[c.cell] !== c.value) {
          next[c.cell] = c.value;
          changed = true;
        }
      }
      return changed ? next : prev;
    });
  }, [coopClaims, mpMode, puzzle]);

  // Vs-Bots periodic fill when enabled
  useEffect(() => {
    if (mpMode !== "vs_bots" || solved || gameOver || creatorOpen) return;
    const id = window.setInterval(() => {
      setBotScore((b) => b + 1);
    }, 9000);
    return () => window.clearInterval(id);
  }, [mpMode, solved, gameOver, creatorOpen]);

  const setCellValue = (val: number) => {
    if (selected === null) return;
    if (creatorOpen) {
      setCreatorGrid((prev) => prev.map((c, idx) => (idx === selected ? val : c)));
      return;
    }
    if (gameOver || solved || puzzle.givens[selected] !== 0) return;
    if (notesMode && val > 0) {
      setNotes((prev) => {
        const cur = prev[selected] ?? [];
        const next = cur.includes(val) ? cur.filter((x) => x !== val) : [...cur, val].sort((a, b) => a - b);
        return { ...prev, [selected]: next };
      });
      return;
    }
    setUndoStack((u) => [...u, board]);
    setRedoStack([]);
    setBoard((prev) => prev.map((c, idx) => (idx === selected ? val : c)));
    if (mpMode === "coop" && val > 0) {
      onSendClaim?.({ cell: selected, row: Math.floor(selected / puzzle.size), col: selected % puzzle.size, value: val });
    }
    if (val > 0 && puzzle.solution[selected] === val && mpMode === "vs_bots") {
      setHumanScore((h) => h + 1);
    }
    if (val > 0 && puzzle.solution[selected] !== val && mode === "classic") {
      setMistakes((m) => m + 1);
    }
    if (val > 0) {
      setNotes((prev) => {
        const copy = { ...prev };
        delete copy[selected];
        return copy;
      });
    }
  };

  const handleUndo = () => {
    const prev = undoStack[undoStack.length - 1];
    if (!prev) return;
    setUndoStack((u) => u.slice(0, -1));
    setRedoStack((r) => [...r, board]);
    setBoard(prev);
  };

  const handleRedo = () => {
    const next = redoStack[redoStack.length - 1];
    if (!next) return;
    setRedoStack((r) => r.slice(0, -1));
    setUndoStack((u) => [...u, board]);
    setBoard(next);
  };

  const handleHint = () => {
    if (creatorOpen || solved || gameOver) return;
    const hint = getSudokuHint([...board], puzzle);
    if (!hint) return;
    setUndoStack((u) => [...u, board]);
    setRedoStack([]);
    setSelected(hint.index);
    setBoard((prev) => prev.map((c, idx) => (idx === hint.index ? hint.value : c)));
    setHintMsg(hint.reason);
  };

  const handleDaily = () => {
    const daily = generateDailySudoku(variant);
    setCustomPuzzle(daily);
    setSeedOverride(daily.seed);
    setCreatorOpen(false);
    setShareMsg(`Daily Sudoku loaded (${encodeSudokuShareCode(variant, daily.level, daily.seed)})`);
  };

  const handleToggleCreator = () => {
    if (!creatorOpen) {
      const size = SUDOKU_VARIANT_META[variant].size;
      setCreatorGrid(new Array<number>(size * size).fill(0));
      setCreatorOpen(true);
      setHintMsg("Enter givens and click Play Custom.");
    } else {
      setCreatorOpen(false);
      setHintMsg(null);
    }
  };

  const handleApplyCustom = () => {
    const built = createCustomSudokuPuzzle(variant, creatorGrid);
    if (!built) {
      setHintMsg("Invalid or unsolvable custom board — check conflicts.");
      return;
    }
    setCustomPuzzle(built);
    setCreatorOpen(false);
    setHintMsg("Custom Sudoku validated and ready!");
  };

  const handleShare = () => {
    const code = encodeSudokuShareCode(variant, puzzle.level, puzzle.seed);
    const hash = encodeSudokuHash(variant, puzzle.level, puzzle.seed);
    if (typeof window !== "undefined") {
      try {
        window.history.replaceState(null, "", hash);
      } catch {
        // ignore
      }
      void navigator?.clipboard?.writeText?.(code).catch(() => {});
    }
    setShareMsg(`Code: ${code} (${t("nexscore.sudoku_shared", { hash })})`);
  };

  const handleImportCode = () => {
    const parsed = decodeSudokuShareCode(shareInput);
    if (!parsed) {
      setShareMsg("Invalid share code (expected NEX-S-1-XXXX or #sudoku=…).");
      return;
    }
    setCustomPuzzle(null);
    setVariant(parsed.variant);
    setLevel(parsed.level);
    setSeedOverride(parsed.seed);
    setShareMsg(`Loaded ${parsed.variant} seed ${parsed.seed}.`);
    setShareInput("");
  };

  const displaySeconds = mode === "timeAttack" ? Math.max(0, TIME_ATTACK_SEC - elapsed) : elapsed;
  const activeGrid = creatorOpen ? creatorGrid : board;

  const handleSelectCampaign = (lvl: SudokuCampaignLevel) => {
    setCustomPuzzle(null);
    setSeedOverride(lvl.level * 1237 + lvl.variant.length * 91);
    setVariant(lvl.variant);
    setDifficulty(lvl.difficulty);
    setLevel(Math.min(20, lvl.level));
    setActiveCampaignLvl(lvl.level);
    setCampaignOpen(false);
    setHintMsg(`Campaign ${lvl.level}/21: ${lvl.name}`);
  };

  return (
    <div className="space-y-3">
      <SudokuModesBar
        mpMode={mpMode}
        onMpModeChange={(m) => { setMpMode(m); setBotScore(0); setHumanScore(0); }}
        campaignOpen={campaignOpen}
        onToggleCampaign={() => setCampaignOpen((o) => !o)}
        completedLevels={completedLevels}
        onSelectCampaignLevel={handleSelectCampaign}
        botScore={botScore}
        humanScore={humanScore}
        coopClaimsCount={Object.keys(coopClaims).length}
      />
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5" role="tablist" aria-label="Sudoku variants">
          {VARIANTS.map((v) => (
            <button
              key={v} role="tab" type="button" aria-selected={variant === v}
              onClick={() => { setCustomPuzzle(null); setSeedOverride(undefined); setCreatorOpen(false); setVariant(v); }}
              className={`rounded-xl px-3 py-1.5 text-xs font-semibold transition ${variant === v ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-surface/60 text-text-muted hover:text-text"}`}
            >
              {SUDOKU_VARIANT_META[v].label}
            </button>
          ))}
        </div>
        <div className="flex flex-wrap items-center gap-1">
          {MODES.map((m) => (
            <button key={m.id} type="button" aria-pressed={mode === m.id} onClick={() => setMode(m.id)}
              className={`rounded-lg px-2 py-1 text-[11px] font-medium ${mode === m.id ? "bg-emerald-500/20 text-ok ring-1 ring-emerald-400/30" : "border border-border bg-bg/70 text-text-muted"}`}>
              {m.label}
            </button>
          ))}
          {THEMES.map((th) => (
            <button key={th} type="button" aria-pressed={theme === th} onClick={() => setTheme(th)}
              className={`rounded-lg px-2 py-1 text-[11px] capitalize ${theme === th ? "bg-violet-500/25 text-violet-200 ring-1 ring-violet-400/40" : "border border-border bg-bg/70 text-text-muted"}`}>
              {th}
            </button>
          ))}
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-1.5 rounded-2xl border border-border bg-surface/50 px-3 py-2 text-xs">
        <select aria-label="Difficulty" value={difficulty}
          onChange={(e) => { const d = e.target.value as SudokuDifficulty; setCustomPuzzle(null); setSeedOverride(undefined); setDifficulty(d); setLevel(difficultyToLevel(d)); }}
          className="rounded-lg border border-border bg-bg px-2 py-1 text-text capitalize">
          {DIFFS.map((d) => <option key={d} value={d}>{d}</option>)}
        </select>
        {mode === "classic" && <span className="rounded-lg bg-bg/70 px-2 py-1 font-mono text-text">Mistakes: {mistakes}/{MAX_MISTAKES}</span>}
        {mode !== "zen" && (
          <span className="rounded-lg bg-bg/70 px-2 py-1 font-mono text-text">
            {String(Math.floor(displaySeconds / 60)).padStart(2, "0")}:{String(displaySeconds % 60).padStart(2, "0")}
          </span>
        )}
        <button type="button" aria-pressed={notesMode} onClick={() => setNotesMode((n) => !n)}
          className={`inline-flex items-center gap-1 rounded-lg px-2 py-1 font-medium ${notesMode ? "bg-sky-500/25 text-accent-text ring-1 ring-sky-400/40" : "border border-border bg-bg/70 text-text-muted"}`}>
          <Pencil className="h-3.5 w-3.5" aria-hidden="true" /> Notes
        </button>
        <button type="button" onClick={handleUndo} disabled={undoStack.length === 0} aria-label="Undo" className="rounded-lg border border-border bg-bg/70 p-1 text-text disabled:opacity-40"><Undo2 className="h-3.5 w-3.5" /></button>
        <button type="button" onClick={handleRedo} disabled={redoStack.length === 0} aria-label="Redo" className="rounded-lg border border-border bg-bg/70 p-1 text-text disabled:opacity-40"><Redo2 className="h-3.5 w-3.5" /></button>
        <button type="button" onClick={handleHint} className="inline-flex items-center gap-1 rounded-lg bg-amber-500/20 px-2.5 py-1 font-semibold text-warn ring-1 ring-amber-400/30"><Lightbulb className="h-3.5 w-3.5" /> {t("nexscore.sudoku_hint")}</button>
        <button type="button" onClick={handleDaily} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2 py-1 text-text"><Calendar className="h-3.5 w-3.5" /> Daily</button>
        <button type="button" aria-pressed={creatorOpen} onClick={handleToggleCreator} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2 py-1 text-text"><PlusSquare className="h-3.5 w-3.5" /> Creator</button>
        <button type="button" onClick={() => setShowStats((s) => !s)} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2 py-1 text-text"><BarChart3 className="h-3.5 w-3.5" /> Stats</button>
        <button type="button" onClick={() => setTutorialOpen(true)} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2 py-1 text-text"><HelpCircle className="h-3.5 w-3.5" /> Tutorial</button>
      </div>

      <div className="flex flex-wrap items-center gap-2 text-xs">
        <button type="button" onClick={handleShare} className="inline-flex items-center gap-1 rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-text"><Share2 className="h-3.5 w-3.5" /> Export Share Code</button>
        <input value={shareInput} onChange={(e) => setShareInput(e.target.value)} placeholder="Import NEX-S-1-XXXX…" aria-label="Share code input" className="rounded-lg border border-border bg-bg/70 px-2.5 py-1 font-mono text-text" />
        <button type="button" onClick={handleImportCode} className="rounded-lg bg-sky-500/20 px-2.5 py-1 font-semibold text-accent-text">Load Code</button>
        {creatorOpen && <button type="button" onClick={handleApplyCustom} className="ml-auto rounded-lg bg-emerald-500 px-3 py-1 font-semibold text-on-accent">Play Custom</button>}
      </div>

      {showStats && (
        <div className="grid grid-cols-4 gap-2 rounded-xl border border-border bg-surface/50 p-2.5 text-center text-xs">
          <div><div className="text-text-muted">Played</div><div className="font-mono font-bold text-text">{stats.played}</div></div>
          <div><div className="text-text-muted">Won</div><div className="font-mono font-bold text-ok">{stats.won}</div></div>
          <div><div className="text-text-muted">Streak</div><div className="font-mono font-bold text-accent-text">{stats.streak}</div></div>
          <div><div className="text-text-muted">Best</div><div className="font-mono font-bold text-text">{stats.bestTimeSec !== null ? `${stats.bestTimeSec}s` : "—"}</div></div>
        </div>
      )}
      {hintMsg && <div className="rounded-xl border border-amber-400/30 bg-amber-500/10 px-3 py-1.5 text-xs text-warn">{hintMsg}</div>}
      {shareMsg && <div className="rounded-xl border border-sky-400/30 bg-sky-500/10 px-3 py-1.5 font-mono text-xs text-accent-text">{shareMsg}</div>}
      {solved && <div className="flex items-center gap-2 rounded-xl border border-emerald-400/40 bg-emerald-500/15 px-3 py-2 text-xs font-semibold text-ok"><Sparkles className="h-4 w-4" /> Puzzle solved!</div>}
      {gameOver && (
        <div className="flex items-center justify-between rounded-xl border border-rose-500/40 bg-rose-950/40 px-3 py-2 text-xs font-semibold text-err">
          <span>{timedOut ? "Time's Up! Game Over." : `Game Over — ${MAX_MISTAKES} mistakes reached.`}</span>
          <button type="button" onClick={() => { setBoard([...puzzle.givens]); setMistakes(0); setElapsed(0); setRecordedKey(null); }} className="rounded-lg bg-rose-500 px-2.5 py-1 text-white">Retry</button>
        </div>
      )}

      <div className={`mx-auto max-w-md rounded-2xl border p-3 ${THEME_STYLES[theme]}`}>
        <div className="grid gap-0.5" style={{ gridTemplateColumns: `repeat(${puzzle.size}, minmax(0, 1fr))` }} role="grid" aria-label={`Sudoku ${variant} board`}>
          {activeGrid.map((val, idx) => {
            const row = Math.floor(idx / puzzle.size);
            const col = idx % puzzle.size;
            const given = !creatorOpen && puzzle.givens[idx] !== 0;
            const isSel = selected === idx;
            const hasConflict = !creatorOpen && conflicts.has(idx);
            const diagTint = variant === "diagonal" && isDiagonalCell(row, col, puzzle.size);
            const hyperTint = variant === "hyper" && isHyperCell(row, col);
            const thickRight = (col + 1) % puzzle.boxCols === 0 && col !== puzzle.size - 1;
            const thickBottom = (row + 1) % puzzle.boxRows === 0 && row !== puzzle.size - 1;
            const cellNotes = notes[idx] ?? [];
            return (
              <button key={idx} type="button" onClick={() => setSelected(idx)}
                className={`aspect-square rounded font-mono text-sm transition ${thickRight ? "mr-1" : ""} ${thickBottom ? "mb-1" : ""} ${hasConflict ? "bg-rose-500/30 font-bold text-rose-200 ring-1 ring-rose-400" : isSel ? "bg-sky-500/35 font-bold ring-2 ring-sky-400" : diagTint || hyperTint ? "bg-sky-500/15" : "bg-black/15 hover:bg-black/25"} ${given ? "font-bold opacity-100" : "opacity-90"}`}>
                {val > 0 ? val : cellNotes.length > 0 ? <span className="block text-[8px] leading-tight text-accent-text">{cellNotes.join("")}</span> : ""}
              </button>
            );
          })}
        </div>
        <div className="mt-3 flex flex-wrap justify-center gap-1.5">
          {Array.from({ length: puzzle.size }, (_, i) => i + 1).map((n) => (
            <button key={n} type="button" onClick={() => setCellValue(n)} className="h-8 w-8 rounded-lg border border-current/25 bg-black/15 font-mono text-xs font-semibold hover:bg-sky-500/30">{n}</button>
          ))}
          <button type="button" onClick={() => setCellValue(0)} className="h-8 rounded-lg border border-current/25 bg-black/15 px-2.5 text-xs hover:bg-rose-500/20">Clear</button>
        </div>
      </div>

      {tutorialOpen && typeof document !== "undefined" && createPortal(
        <div role="dialog" aria-modal="true" aria-label="Sudoku Tutorial" className="fixed inset-0 z-50 grid place-items-center bg-black/60 p-4 backdrop-blur-sm">
          <div className="w-full max-w-md space-y-2 rounded-2xl border border-border bg-bg p-5 text-xs shadow-2xl">
            <div className="flex items-center justify-between"><h3 className="text-sm font-semibold text-text">Sudoku Rules & Modes</h3><button type="button" aria-label="Close" onClick={() => setTutorialOpen(false)}><X className="h-4 w-4" /></button></div>
            <p className="text-text-muted">Fill every row, column, and region with unique digits (1–9, or 1–6 in Mini).</p>
            <ul className="list-disc space-y-1 pl-4 text-text-muted">
              <li><b>Diagonal (X):</b> both main diagonals must contain 1–9.</li>
              <li><b>Hyper (Windoku):</b> four extra shaded 3×3 windows must contain 1–9.</li>
              <li><b>Notes:</b> toggle pencil marks for candidate digits.</li>
              <li><b>Hints:</b> finds NAKED_SINGLE, HIDDEN_ROW/COL/BLOCK, or reveals a cell.</li>
            </ul>
          </div>
        </div>,
        document.body,
      )}
    </div>
  );
}
