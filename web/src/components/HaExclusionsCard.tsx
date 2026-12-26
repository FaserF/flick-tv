import { useEffect, useState } from "react";
import { Plus, RefreshCw, Trash2 } from "lucide-react";
import { apiFetch } from "../lib/api";

interface ExclusionsPayload {
  excluded_entities: string[];
  excluded_patterns: string[];
}

async function fetchExclusions(): Promise<ExclusionsPayload> {
  const res = await apiFetch("/api/smarthome/exclusions", { credentials: "include" });
  if (!res.ok) throw new Error("Failed loading exclusions");
  const data = (await res.json()) as Partial<ExclusionsPayload>;
  return {
    excluded_entities: Array.isArray(data.excluded_entities) ? data.excluded_entities : [],
    excluded_patterns: Array.isArray(data.excluded_patterns) ? data.excluded_patterns : [],
  };
}

async function saveExclusions(payload: ExclusionsPayload): Promise<ExclusionsPayload> {
  const res = await apiFetch("/api/smarthome/exclusions", {
    method: "PUT",
    credentials: "include",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(payload),
  });
  if (!res.ok) throw new Error("Failed saving exclusions");
  const data = (await res.json()) as Partial<ExclusionsPayload>;
  return {
    excluded_entities: Array.isArray(data.excluded_entities) ? data.excluded_entities : payload.excluded_entities,
    excluded_patterns: Array.isArray(data.excluded_patterns) ? data.excluded_patterns : payload.excluded_patterns,
  };
}

/** Manages exact HA entity IDs and `*`/`?` glob exclusion patterns synced to Hub & clients. */
export function HaExclusionsCard() {
  const [entities, setEntities] = useState<string[]>([]);
  const [patterns, setPatterns] = useState<string[]>([]);
  const [draft, setDraft] = useState("");
  const [status, setStatus] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    fetchExclusions()
      .then((d) => {
        setEntities(d.excluded_entities);
        setPatterns(d.excluded_patterns);
      })
      .catch(() => setStatus("Offline — unable to load exclusions"));
  }, []);

  const persist = async (nextEntities: string[], nextPatterns: string[]) => {
    setBusy(true);
    try {
      const saved = await saveExclusions({ excluded_entities: nextEntities, excluded_patterns: nextPatterns });
      setEntities(saved.excluded_entities);
      setPatterns(saved.excluded_patterns);
      setStatus("Saved & synced");
    } catch {
      setStatus("Failed saving exclusions");
    } finally {
      setBusy(false);
    }
  };

  const handleAdd = () => {
    const clean = draft.trim().toLowerCase();
    if (!clean) return;
    const isGlob = clean.includes("*") || clean.includes("?");
    const nextEntities = isGlob ? entities : Array.from(new Set([...entities, clean])).sort();
    const nextPatterns = isGlob ? Array.from(new Set([...patterns, clean])).sort() : patterns;
    setDraft("");
    void persist(nextEntities, nextPatterns);
  };

  const handleRemove = (item: string, isGlob: boolean) => {
    const nextEntities = isGlob ? entities : entities.filter((e) => e !== item);
    const nextPatterns = isGlob ? patterns.filter((p) => p !== item) : patterns;
    void persist(nextEntities, nextPatterns);
  };

  const items = [
    ...patterns.map((p) => ({ value: p, isGlob: true })),
    ...entities.map((e) => ({ value: e, isGlob: false })),
  ];

  return (
    <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-3" aria-label="Home Assistant Exclusions">
      <div className="flex items-center justify-between gap-2">
        <div>
          <h2 className="text-sm font-semibold text-text">Home Assistant Entity Exclusions</h2>
          <p className="text-xs text-text-muted">
            Hide exact entity IDs or glob patterns (<code>switch.*_route_*</code>, <code>*.mcp_*</code>) across Launcher, Search, Web Hub &amp; Hermes.
          </p>
        </div>
        <button
          type="button"
          disabled={busy}
          onClick={() => void persist(entities, patterns)}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-2.5 py-1.5 text-xs text-text hover:bg-surface-2 disabled:opacity-50"
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Sync</span>
        </button>
      </div>

      <div className="flex gap-2">
        <input
          type="text"
          value={draft}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter") handleAdd();
          }}
          placeholder="switch.*_route_* or switch.noisy_entity"
          className="flex-1 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs text-text placeholder:text-text-muted"
        />
        <button
          type="button"
          disabled={busy || !draft.trim()}
          onClick={handleAdd}
          className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
        >
          <Plus className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Add</span>
        </button>
      </div>

      {status && <p className="text-xs text-accent-text">{status}</p>}

      {items.length === 0 ? (
        <p className="text-xs text-text-muted">No custom exclusions configured. User-hidden HA entities are excluded automatically.</p>
      ) : (
        <ul className="max-h-56 space-y-1.5 overflow-y-auto">
          {items.map((item) => (
            <li
              key={`${item.isGlob ? "g" : "e"}:${item.value}`}
              className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/40 px-3 py-1.5 text-xs"
            >
              <span className="font-mono text-text truncate">{item.value}</span>
              <button
                type="button"
                aria-label={`Remove ${item.value}`}
                onClick={() => handleRemove(item.value, item.isGlob)}
                className="rounded-lg p-1 text-rose-400 hover:bg-rose-500/10"
              >
                <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
