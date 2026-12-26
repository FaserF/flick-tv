import { useCallback, useEffect, useState } from "react";
import { Cpu, Play, RefreshCw, RotateCcw, Send, Sparkles, Square, Terminal } from "lucide-react";
import { apiJson } from "../lib/api";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";

type AntigravityTab = "sessions" | "fleet" | "node";

type AgyExecutionMode =
  | "standard"
  | "plan"
  | "fswarm"
  | "swarm_review"
  | "deep_review"
  | "goal"
  | "relay_omniroute"
  | "relay_agx"
  | "relay_paseo";

const EXECUTION_MODES: ReadonlyArray<{ id: AgyExecutionMode; label: string; prefix: string }> = [
  { id: "standard", label: "Standard", prefix: "" },
  { id: "plan", label: "Plan", prefix: "/plan" },
  { id: "fswarm", label: "FSwarm", prefix: "/fswarm" },
  { id: "swarm_review", label: "Swarm Review", prefix: "/swarm-review" },
  { id: "deep_review", label: "Deep Sharded", prefix: "/deep-review" },
  { id: "goal", label: "Goal", prefix: "/goal" },
  { id: "relay_omniroute", label: "Relay: OmniRoute", prefix: "/relay-omniroute" },
  { id: "relay_agx", label: "Relay: AGX", prefix: "/relay-agx" },
  { id: "relay_paseo", label: "Relay: Paseo", prefix: "/relay-paseo" },
];

function applyExecutionModePrefix(rawPrompt: string, mode: AgyExecutionMode): string {
  const trimmed = rawPrompt.trim();
  if (!trimmed) return "";
  const spec = EXECUTION_MODES.find((m) => m.id === mode);
  if (!spec || !spec.prefix) return trimmed;
  if (trimmed === spec.prefix || trimmed.startsWith(`${spec.prefix} `)) return trimmed;
  return `${spec.prefix} ${trimmed}`;
}

function formatErr(err: unknown): string {
  return err instanceof Error && err.message ? err.message : String(err || "Unknown error");
}

interface AgyNode {
  id: string;
  name: string;
  state: string;
  online: boolean;
  gemini5hPct?: number;
  activeAccount?: string;
  cliVersion?: string;
}

interface AgyAccount {
  email: string;
  tierLabel: string;
  effectivePct?: number;
  isActive?: boolean;
}

interface PaseoWorker {
  id: string;
  title: string;
  status: string;
  node?: string;
  repo?: string;
}

interface AgySessionSummary {
  id: string;
  title: string;
  node?: string;
  status?: string;
}

function normalizeQuotas(raw: unknown): { nodes: AgyNode[]; accounts: AgyAccount[] } {
  const root = (raw && typeof raw === "object" ? raw : {}) as Record<string, unknown>;
  const activeGlobal = typeof root.active_account === "string" ? root.active_account : "";
  const nodes: AgyNode[] = [];
  if (root.nodes && typeof root.nodes === "object" && !Array.isArray(root.nodes)) {
    for (const [key, val] of Object.entries(root.nodes as Record<string, Record<string, unknown>>)) {
      const online = Boolean(val.online ?? val.state !== "offline");
      nodes.push({
        id: key,
        name: String(val.remote_name ?? val.name ?? key),
        state: String(val.state ?? (online ? "idle" : "offline")),
        online,
        gemini5hPct: typeof val.gemini_5h_pct === "number" ? val.gemini_5h_pct : undefined,
        activeAccount: String(val.active_account ?? activeGlobal),
        cliVersion: typeof val.cli_version === "string" ? val.cli_version : undefined,
      });
    }
  }
  const rawAcc = Array.isArray(root.accounts) ? (root.accounts as Array<Record<string, unknown>>) : [];
  const accounts: AgyAccount[] = rawAcc
    .filter((a) => typeof a.email === "string" && a.email)
    .map((a) => ({
      email: String(a.email),
      tierLabel: String(a.tier_label ?? a.plan_tier ?? "Unknown"),
      effectivePct: typeof a.effective_pct === "number" ? a.effective_pct : typeof a.gemini_5h_pct === "number" ? a.gemini_5h_pct : undefined,
      isActive: Boolean(a.is_active ?? (activeGlobal && a.email === activeGlobal)),
    }));
  return { nodes, accounts };
}

function normalizeWorkers(raw: unknown): PaseoWorker[] {
  const arr = Array.isArray(raw)
    ? raw
    : ((raw as { agents?: unknown[]; workers?: unknown[] } | null)?.agents ??
      (raw as { workers?: unknown[] } | null)?.workers ??
      []);
  return (arr as Array<Record<string, unknown>>)
    .filter((w) => w && (w.id || w.agent_id))
    .map((w) => ({
      id: String(w.id ?? w.agent_id),
      title: String(w.title ?? w.task ?? w.id),
      status: String(w.status ?? "running"),
      node: typeof w.node === "string" ? w.node : undefined,
      repo: typeof w.repo === "string" ? w.repo : undefined,
    }));
}

function normalizeSessions(raw: unknown): AgySessionSummary[] {
  const arr = Array.isArray(raw)
    ? raw
    : ((raw as { sessions?: unknown[]; agents?: unknown[] } | null)?.sessions ??
      (raw as { agents?: unknown[] } | null)?.agents ??
      []);
  return (arr as Array<Record<string, unknown>>)
    .filter((s) => s && (s.id || s.session_id))
    .map((s) => ({
      id: String(s.id ?? s.session_id),
      title: String(s.title ?? s.name ?? s.id),
      node: typeof s.node === "string" ? s.node : undefined,
      status: typeof s.status === "string" ? s.status : "idle",
    }));
}

export function AntigravityView({
  onHandoff,
}: {
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}) {
  const [tab, setTab] = useState<AntigravityTab>("sessions");
  const [nodes, setNodes] = useState<AgyNode[]>([]);
  const [accounts, setAccounts] = useState<AgyAccount[]>([]);
  const [workers, setWorkers] = useState<PaseoWorker[]>([]);
  const [sessions, setSessions] = useState<AgySessionSummary[]>([]);
  const [selectedSessionId, setSelectedSessionId] = useState<string | null>(null);
  const [draft, setDraft] = useState("");
  const [execMode, setExecMode] = useState<AgyExecutionMode>("standard");
  const [loading, setLoading] = useState(false);
  const [statusMsg, setStatusMsg] = useState("");

  const refresh = useCallback(async () => {
    setLoading(true);
    try {
      const [qRes, pRes, sRes] = await Promise.allSettled([
        apiJson<unknown>("/api/agy/quotas"),
        apiJson<unknown>("/api/paseo/agents"),
        apiJson<unknown>("/api/agents"),
      ]);
      if (qRes.status === "fulfilled") {
        const parsed = normalizeQuotas(qRes.value);
        setNodes(parsed.nodes);
        setAccounts(parsed.accounts);
      }
      if (pRes.status === "fulfilled") setWorkers(normalizeWorkers(pRes.value));
      if (sRes.status === "fulfilled") setSessions(normalizeSessions(sRes.value));
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refresh();
  }, [refresh]);

  const dispatchTask = async () => {
    const prompt = applyExecutionModePrefix(draft, execMode);
    if (!prompt) return;
    setDraft("");
    try {
      await apiJson("/api/hmas/dispatch", { method: "POST", body: JSON.stringify({ prompt }) });
      setStatusMsg("Task dispatched to Code Agents.");
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to dispatch task: ${formatErr(err)}`);
    }
  };

  const stopWorker = async (id: string) => {
    try {
      await apiJson(`/api/paseo/agents/${encodeURIComponent(id)}/stop`, { method: "POST", body: "{}" });
      setStatusMsg(`Stopped worker ${id}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to stop worker ${id}: ${formatErr(err)}`);
    }
  };

  const triggerNode = async (node: string, action: string) => {
    try {
      await apiJson(`/api/agy/nodes/${encodeURIComponent(node)}/${action}`, { method: "POST", body: "{}" });
      setStatusMsg(`Triggered ${action} on ${node}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to trigger ${action} on ${node}: ${formatErr(err)}`);
    }
  };

  const switchAccount = async (email: string, node?: string) => {
    try {
      const payload: Record<string, string> = { account: email, email };
      if (node) payload.node = node;
      await apiJson("/api/agy/switch", { method: "POST", body: JSON.stringify(payload) });
      setStatusMsg(`Switched active account to ${email}${node ? ` on ${node}` : ""}.`);
      await refresh();
    } catch (err) {
      setStatusMsg(`Failed to switch account to ${email}: ${formatErr(err)}`);
    }
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-3">
          <div className="flex h-10 w-10 items-center justify-center rounded-2xl border border-accent/30 bg-accent-soft text-accent-text">
            <Sparkles className="h-5 w-5" aria-hidden="true" />
          </div>
          <div>
            <h1 className="text-xl font-semibold text-text">Antigravity</h1>
            <p className="text-xs text-text-muted">
              {nodes.filter((n) => n.online).length}/{nodes.length} nodes online · {workers.length} Code Agent(s)
            </p>
          </div>
        </div>
        <div className="flex items-center gap-2">
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{ kind: "virtual_app", title: "Antigravity", virtual_app_id: "agents", virtual_app_route: "antigravity" }}
          />
          <button
            type="button"
            onClick={() => void refresh()}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs font-medium text-text hover:border-accent/40"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
            Refresh
          </button>
        </div>
      </div>

      <div className="flex gap-2 border-b border-border pb-2">
        {(
          [
            ["sessions", `Sessions (${sessions.length + workers.length})`],
            ["fleet", `Fleet (${nodes.length})`],
            ["node", "Node"],
          ] as const
        ).map(([id, label]) => (
          <button
            key={id}
            type="button"
            onClick={() => setTab(id)}
            className={`rounded-full px-4 py-1.5 text-xs font-semibold transition ${
              tab === id ? "bg-accent-soft text-accent-text ring-1 ring-accent/45" : "text-text-muted hover:bg-surface hover:text-text"
            }`}
          >
            {label}
          </button>
        ))}
      </div>

      {statusMsg && (
        <div className="rounded-xl border border-accent/25 bg-accent-soft px-3 py-2 text-xs text-accent-text">
          {statusMsg}
        </div>
      )}

      {tab === "sessions" && (
        <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
          <div className="space-y-2 rounded-2xl border border-border bg-surface p-4 lg:col-span-1">
            <h2 className="text-xs font-semibold uppercase tracking-wider text-text-muted">Sessions &amp; Workers</h2>
            {workers.map((w) => (
              <div key={`w-${w.id}`} className="flex items-center justify-between gap-2 rounded-xl border border-accent/25 bg-accent-soft px-3 py-2">
                <div className="min-w-0">
                  <p className="truncate text-xs font-semibold text-text">{w.title}</p>
                  <p className="text-[11px] text-text-muted">{w.status.toUpperCase()} {w.node ? `· ${w.node}` : ""}</p>
                </div>
                <button type="button" onClick={() => void stopWorker(w.id)} className="rounded-lg p-1.5 text-[var(--faserf-err)] hover:bg-rose-500/20" aria-label="Stop worker">
                  <Square className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </div>
            ))}
            {sessions.map((s) => (
              <button
                key={s.id}
                type="button"
                onClick={() => setSelectedSessionId(s.id)}
                className={`w-full rounded-xl border px-3 py-2 text-left transition ${
                  selectedSessionId === s.id ? "border-accent/50 bg-accent-soft" : "border-border bg-bg/40 hover:border-border"
                }`}
              >
                <p className="truncate text-xs font-semibold text-text">{s.title}</p>
                <p className="text-[11px] text-text-muted">{s.status ?? "idle"} {s.node ? `· ${s.node}` : ""}</p>
              </button>
            ))}
            {sessions.length === 0 && workers.length === 0 && (
              <p className="py-4 text-xs text-text-muted">No active sessions yet. Dispatch a task on the right.</p>
            )}
          </div>
          <div className="flex flex-col justify-between gap-4 rounded-2xl border border-border bg-surface p-4 lg:col-span-2">
            <div className="space-y-2">
              <h2 className="text-sm font-semibold text-text">
                {selectedSessionId ? `Session ${selectedSessionId}` : "Dispatch New Task"}
              </h2>
              <p className="text-xs text-text-muted">
                Tasks are automatically routed across healthy Antigravity nodes and Paseo Code Agents via Hermes Hub.
              </p>
            </div>
            <div className="space-y-2.5">
              <div className="flex flex-wrap gap-1.5" role="group" aria-label="Execution mode">
                {EXECUTION_MODES.map((mode) => (
                  <button
                    key={mode.id}
                    type="button"
                    aria-pressed={execMode === mode.id}
                    onClick={() => setExecMode(mode.id)}
                    className={`rounded-full border px-2.5 py-1 text-[11px] font-medium transition ${
                      execMode === mode.id
                        ? "border-accent bg-accent-soft text-accent-text"
                        : "border-border bg-bg/50 text-text-muted hover:border-accent/40 hover:text-text"
                    }`}
                  >
                    {mode.label}
                  </button>
                ))}
              </div>
              <div className="flex gap-2">
                <input
                  type="text"
                  value={draft}
                  onChange={(e) => setDraft(e.target.value)}
                  onKeyDown={(e) => { if (e.key === "Enter") void dispatchTask(); }}
                  placeholder="Ask Antigravity or dispatch a Code Agent task…"
                  className="flex-1 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs text-text placeholder:text-text-muted focus:border-accent focus:outline-none"
                />
                <button
                  type="button"
                  onClick={() => void dispatchTask()}
                  disabled={!draft.trim()}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-accent px-4 py-2 text-xs font-semibold text-white hover:opacity-90 disabled:opacity-40"
                >
                  <Send className="h-3.5 w-3.5" aria-hidden="true" />
                  Send
                </button>
              </div>
            </div>
          </div>
        </div>
      )}

      {tab === "fleet" && (
        <div className="space-y-4">
          {accounts.length > 0 && (
            <div className="rounded-2xl border border-accent/25 bg-accent-soft p-4">
              <h2 className="mb-2 text-xs font-semibold uppercase tracking-wider text-accent-text">Quota Accounts</h2>
              <div className="flex flex-wrap gap-2">
                {accounts.map((acc) => {
                  const targetNode = nodes.find((n) => n.activeAccount === acc.email)?.id ?? nodes.find((n) => n.online)?.id ?? nodes[0]?.id;
                  return (
                    <button
                      key={acc.email}
                      type="button"
                      onClick={() => void switchAccount(acc.email, targetNode)}
                      className={`rounded-xl border px-3 py-1.5 text-xs transition ${
                        acc.isActive ? "border-accent bg-accent/25 text-text" : "border-border bg-surface text-text-muted hover:text-text"
                      }`}
                    >
                      {acc.email} · {acc.tierLabel} ({Math.round(acc.effectivePct ?? 0)}%)
                    </button>
                  );
                })}
              </div>
            </div>
          )}
          <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
            {nodes.map((node) => {
              const pct = Math.max(0, Math.min(100, Math.round(node.gemini5hPct ?? 0)));
              return (
                <div key={node.id} className="space-y-3 rounded-2xl border border-border bg-surface p-4">
                  <div className="flex items-center justify-between gap-2">
                    <div>
                      <h3 className="text-sm font-semibold text-text">{node.name}</h3>
                      <p className="text-xs text-text-muted">{node.activeAccount || "No account"} {node.cliVersion ? `· v${node.cliVersion}` : ""}</p>
                    </div>
                    <span className={`rounded-full px-2.5 py-0.5 text-[11px] font-semibold ${node.online ? "bg-emerald-500/15 text-emerald-300" : "bg-slate-500/20 text-text-muted"}`}>
                      {node.state.toUpperCase()} · {pct}%
                    </span>
                  </div>
                  <div className="h-1.5 w-full overflow-hidden rounded-full bg-bg">
                    <div className="h-full rounded-full bg-accent" style={{ width: `${pct}%` }} />
                  </div>
                  <div className="flex gap-2">
                    <button type="button" onClick={() => void triggerNode(node.id, "start")} className="inline-flex flex-1 items-center justify-center gap-1 rounded-xl border border-border bg-bg/50 px-3 py-1.5 text-xs text-text hover:border-accent/40">
                      <Play className="h-3.5 w-3.5" aria-hidden="true" /> Wake
                    </button>
                    <button type="button" onClick={() => void triggerNode(node.id, "restart")} className="inline-flex flex-1 items-center justify-center gap-1 rounded-xl border border-border bg-bg/50 px-3 py-1.5 text-xs text-text hover:border-accent/40">
                      <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" /> Restart
                    </button>
                  </div>
                </div>
              );
            })}
          </div>
          {nodes.length === 0 && <p className="text-xs text-text-muted">No fleet nodes reported by Hermes Hub.</p>}
        </div>
      )}

      {tab === "node" && (
        <div className="rounded-2xl border border-border bg-surface p-5 space-y-3">
          <div className="flex items-center gap-2 text-text">
            <Cpu className="h-4 w-4 text-accent-text" aria-hidden="true" />
            <h2 className="text-sm font-semibold">Runtime &amp; Local Nodes</h2>
          </div>
          <p className="text-xs text-text-muted">
            Android 17+ AVF Debian node controls live natively on your Pixel phone. On Web, this surface connects directly to Hermes Hub (`/api/agy/quotas`, `/api/agents`, `/api/paseo/agents`).
          </p>
          <div className="flex items-center gap-2 rounded-xl border border-border bg-bg/50 px-3 py-2 text-xs text-text-muted">
            <Terminal className="h-4 w-4 text-accent-text" aria-hidden="true" />
            <span>{nodes.length} fleet node(s) · {workers.length} active Code Agent worker(s)</span>
          </div>
        </div>
      )}
    </div>
  );
}
