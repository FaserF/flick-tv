// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { Activity, Play, Plus, RefreshCw, SlidersHorizontal, Sparkles, Trash2 } from "lucide-react";
import { apiJson } from "../lib/api";
import {
  BUILTIN_ROUTINE_PRESETS,
  ROUTINE_CATEGORIES,
  filterRoutines,
  generateOfflineRule,
  summarizeRule,
  type RoutineRule,
} from "./routines/routineModel";
import { RoutineVisualEditor } from "./routines/RoutineVisualEditor";

type StudioTab = "routines" | "templates" | "activity";

export function RoutineStudioView() {
  const [rules, setRules] = useState<RoutineRule[]>(BUILTIN_ROUTINE_PRESETS);
  const [tab, setTab] = useState<StudioTab>("routines");
  const [category, setCategory] = useState<string>("all");
  const [editing, setEditing] = useState<RoutineRule | null>(null);
  const [revision, setRevision] = useState<number>(0);
  const [syncing, setSyncing] = useState(false);
  const [statusMsg, setStatusMsg] = useState("");
  const [aiPrompt, setAiPrompt] = useState("");
  const [aiBusy, setAiBusy] = useState(false);
  const [activityLog, setActivityLog] = useState<string[]>([]);

  const pullSync = useCallback(async () => {
    setSyncing(true);
    try {
      const res = await apiJson<{ ok?: boolean; revision?: number; version?: number; routines?: RoutineRule[] }>(
        "/api/v1/launcher/routines/sync",
      );
      const rev = Number(res.revision ?? res.version ?? 0);
      if (Array.isArray(res.routines) && res.routines.length > 0) {
        setRules(res.routines);
        setRevision(rev);
        setStatusMsg(`Synced r${rev} (${res.routines.length} routines)`);
      }
    } catch {
      setStatusMsg("Local mode — Fleet Hub unreachable");
    } finally {
      setSyncing(false);
    }
  }, []);

  const pushSync = useCallback(
    async (nextRules: RoutineRule[]) => {
      setSyncing(true);
      try {
        const res = await apiJson<{ ok?: boolean; revision?: number }>("/api/v1/launcher/routines/sync", {
          method: "PUT",
          body: JSON.stringify({
            schema_version: 2,
            device_id: "web_pwa",
            base_revision: revision,
            force: true,
            rule_count: nextRules.length,
            routines: nextRules,
          }),
        });
        const nextRev = Number(res.revision ?? revision + 1);
        setRevision(nextRev);
        setStatusMsg(`Fleet synced r${nextRev}`);
      } catch {
        setStatusMsg("Saved locally (offline)");
      } finally {
        setSyncing(false);
      }
    },
    [revision],
  );

  useEffect(() => {
    void pullSync();
  }, [pullSync]);

  const visibleRules = useMemo(() => filterRoutines(rules, category), [rules, category]);

  const handleGenerate = async () => {
    const clean = aiPrompt.trim();
    if (!clean) return;
    setAiBusy(true);
    try {
      const res = await apiJson<{ rule?: RoutineRule; routine?: RoutineRule; source?: string }>(
        "/api/v1/launcher/routines/generate",
        { method: "POST", body: JSON.stringify({ prompt: clean }) },
      );
      const nextRule = res.rule ?? res.routine ?? generateOfflineRule(clean);
      setStatusMsg(`Drafted via ${res.source ?? "hermes"}`);
      setEditing(nextRule);
    } catch {
      setStatusMsg("Drafted via smart preset fallback");
      setEditing(generateOfflineRule(clean));
    } finally {
      setAiBusy(false);
      setAiPrompt("");
    }
  };

  const handleRun = async (rule: RoutineRule) => {
    try {
      await apiJson("/api/v1/launcher/routines/trigger", {
        method: "POST",
        body: JSON.stringify({ routine_id: rule.id, rule }),
      });
      const entry = `Triggered: ${rule.name}`;
      setStatusMsg(entry);
      setActivityLog((prev) => [entry, ...prev].slice(0, 30));
    } catch {
      const entry = `Queued locally: ${rule.name}`;
      setStatusMsg(entry);
      setActivityLog((prev) => [entry, ...prev].slice(0, 30));
    }
  };

  const saveRule = (updated: RoutineRule) => {
    const exists = rules.some((r) => r.id === updated.id);
    const next = exists ? rules.map((r) => (r.id === updated.id ? updated : r)) : [...rules, updated];
    setRules(next);
    setEditing(null);
    void pushSync(next);
  };

  if (editing) {
    return <RoutineVisualEditor rule={editing} onSave={saveRule} onCancel={() => setEditing(null)} />;
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <h1 className="text-xl font-semibold text-[var(--faserf-text)]">Routine Studio</h1>
          <p className="text-xs text-[var(--faserf-text-muted)]">
            {rules.filter((r) => r.enabled).length}/{rules.length} active · Fleet Sync r{revision}
          </p>
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => void pushSync(rules)}
            disabled={syncing}
            className="inline-flex min-h-[44px] items-center gap-1.5 whitespace-nowrap rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3.5 text-xs font-medium text-[var(--faserf-text)]"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${syncing ? "faserf-nonlinear-spin" : ""}`} /> Sync Fleet
          </button>
          <button
            type="button"
            onClick={() =>
              setEditing({
                v: 2,
                id: `custom_${Date.now()}`,
                name: "New Routine",
                description: "",
                domain: "LAUNCHER",
                enabled: true,
                tags: [],
                triggers: [{ t: "tile", slot: 1 }],
                conditions: [],
                actions: [{ t: "notice", m: "Routine active" }],
                exit_actions: [],
              })
            }
            className="inline-flex min-h-[44px] items-center gap-1.5 whitespace-nowrap rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)]"
          >
            <Plus className="h-4 w-4" /> New Routine
          </button>
        </div>
      </div>

      {statusMsg && (
        <div className="text-xs font-medium text-[var(--faserf-accent)]" role="status">
          {statusMsg}
        </div>
      )}

      <div className="flex gap-2 overflow-x-auto pb-1" role="tablist" aria-label="Routine Studio views">
        {(
          [
            { id: "routines", label: `Routines (${rules.filter((r) => r.enabled).length})`, icon: SlidersHorizontal },
            { id: "templates", label: `Templates (${BUILTIN_ROUTINE_PRESETS.length})`, icon: Sparkles },
            { id: "activity", label: "Activity", icon: Activity },
          ] as const
        ).map(({ id, label, icon: Icon }) => (
          <button
            key={id}
            type="button"
            role="tab"
            aria-selected={tab === id}
            onClick={() => setTab(id)}
            className={`inline-flex min-h-[44px] shrink-0 items-center gap-1.5 whitespace-nowrap rounded-full border px-4 text-xs font-semibold transition ${
              tab === id
                ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)]/15 text-[var(--faserf-accent)]"
                : "border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"
            }`}
          >
            <Icon className="h-3.5 w-3.5" /> {label}
          </button>
        ))}
      </div>

      {tab === "routines" && (
        <div className="space-y-3">
          <div className="flex gap-2 overflow-x-auto pb-1" aria-label="Routine category filters">
            {ROUTINE_CATEGORIES.map((cat) => (
              <button
                key={cat.id}
                type="button"
                aria-pressed={category === cat.id}
                onClick={() => setCategory(cat.id)}
                className={`min-h-[40px] shrink-0 whitespace-nowrap rounded-full border px-3.5 text-xs font-medium transition ${
                  category === cat.id
                    ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)]/15 text-[var(--faserf-accent)]"
                    : "border-[var(--faserf-border)] bg-[var(--faserf-surface)] text-[var(--faserf-text-muted)]"
                }`}
              >
                {cat.label}
              </button>
            ))}
          </div>

          <div className="grid grid-cols-1 gap-3 lg:grid-cols-2">
            {visibleRules.map((rule) => (
              <div
                key={rule.id}
                className="rounded-[var(--faserf-radius-lg,18px)] border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4 backdrop-blur-md"
              >
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="truncate text-sm font-semibold text-[var(--faserf-text)]">{rule.name}</div>
                    <div className="mt-1 line-clamp-2 text-xs text-[var(--faserf-text-muted)]">{summarizeRule(rule)}</div>
                  </div>
                  <input
                    type="checkbox"
                    aria-label={`Toggle ${rule.name}`}
                    checked={rule.enabled}
                    onChange={(e) => {
                      const next = rules.map((r) => (r.id === rule.id ? { ...r, enabled: e.target.checked } : r));
                      setRules(next);
                      void pushSync(next);
                    }}
                    className="mt-1 h-4 w-4 shrink-0 accent-[var(--faserf-accent)]"
                  />
                </div>
                <div className="mt-3 flex flex-wrap gap-2">
                  <button
                    type="button"
                    onClick={() => void handleRun(rule)}
                    className="inline-flex min-h-[40px] items-center gap-1.5 whitespace-nowrap rounded-full bg-[var(--faserf-accent)]/15 px-3 text-xs font-semibold text-[var(--faserf-accent)]"
                  >
                    <Play className="h-3.5 w-3.5" /> Run
                  </button>
                  <button
                    type="button"
                    onClick={() => setEditing(rule)}
                    className="inline-flex min-h-[40px] items-center gap-1.5 whitespace-nowrap rounded-full border border-[var(--faserf-border)] px-3 text-xs font-medium text-[var(--faserf-text)]"
                  >
                    Edit Steps
                  </button>
                  {!rule.is_preset && (
                    <button
                      type="button"
                      onClick={() => {
                        const next = rules.filter((r) => r.id !== rule.id);
                        setRules(next);
                        void pushSync(next);
                      }}
                      className="inline-flex min-h-[40px] items-center gap-1 whitespace-nowrap rounded-full px-3 text-xs text-[var(--faserf-err)]"
                    >
                      <Trash2 className="h-3.5 w-3.5" /> Delete
                    </button>
                  )}
                </div>
              </div>
            ))}
          </div>
        </div>
      )}

      {tab === "templates" && (
        <div className="space-y-4">
          <div className="rounded-[var(--faserf-radius-lg,18px)] border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4">
            <div className="mb-2 flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
              <Sparkles className="h-4 w-4 text-[var(--faserf-accent)]" /> Hermes AI Routine Generator
            </div>
            <div className="flex flex-col gap-2 sm:flex-row">
              <input
                type="text"
                value={aiPrompt}
                onChange={(e) => setAiPrompt(e.target.value)}
                placeholder="e.g. Cinema movie night with Ambilight and dim lights"
                className="min-h-[44px] flex-1 rounded-xl border border-[var(--faserf-border)] bg-transparent px-3 text-sm text-[var(--faserf-text)]"
              />
              <button
                type="button"
                disabled={!aiPrompt.trim() || aiBusy}
                onClick={() => void handleGenerate()}
                className="min-h-[44px] shrink-0 whitespace-nowrap rounded-xl bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
              >
                {aiBusy ? "Drafting…" : "Draft Routine"}
              </button>
            </div>
          </div>

          <div className="grid grid-cols-1 gap-3 lg:grid-cols-2">
            {BUILTIN_ROUTINE_PRESETS.map((preset) => {
              const installed = rules.some((r) => r.id === preset.id);
              return (
                <div
                  key={preset.id}
                  className="rounded-[var(--faserf-radius-lg,18px)] border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4"
                >
                  <div className="text-sm font-semibold text-[var(--faserf-text)]">{preset.name}</div>
                  <p className="mt-1 text-xs text-[var(--faserf-text-muted)]">{preset.description}</p>
                  <div className="mt-3 flex gap-2">
                    <button
                      type="button"
                      onClick={() => {
                        const next = installed ? rules : [...rules, { ...preset, enabled: true }];
                        setRules(next);
                        setStatusMsg(`Installed: ${preset.name}`);
                        void pushSync(next);
                      }}
                      className="min-h-[40px] whitespace-nowrap rounded-full bg-[var(--faserf-accent)]/15 px-3.5 text-xs font-semibold text-[var(--faserf-accent)]"
                    >
                      {installed ? "Installed" : "Install"}
                    </button>
                    <button
                      type="button"
                      onClick={() => setEditing(preset)}
                      className="min-h-[40px] whitespace-nowrap rounded-full border border-[var(--faserf-border)] px-3.5 text-xs font-medium text-[var(--faserf-text)]"
                    >
                      Customize
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {tab === "activity" && (
        <div className="space-y-2">
          {activityLog.length === 0 ? (
            <div className="rounded-[var(--faserf-radius-lg,18px)] border border-[var(--faserf-border)] bg-[var(--faserf-surface)] p-4 text-xs text-[var(--faserf-text-muted)]">
              No routine executions recorded yet.
            </div>
          ) : (
            activityLog.map((entry, idx) => (
              <div
                key={`${entry}-${idx}`}
                className="rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3.5 py-2.5 text-xs text-[var(--faserf-text)]"
              >
                {entry}
              </div>
            ))
          )}
        </div>
      )}
    </div>
  );
}
