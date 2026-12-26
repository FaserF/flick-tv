import { useCallback, useEffect, useState } from "react";
import { ExternalLink, RefreshCw, RotateCcw, SkipForward } from "lucide-react";
import {
  clearSkipUpdateItem,
  fetchManagedUpdateItems,
  fetchUpdateItemReleaseNotes,
  installManagedUpdateItem,
  refreshManagedUpdateItem,
  skipManagedUpdateItem,
  triggerUpdateEngineCheck,
  type ManagedUpdateItem,
} from "../lib/ecosystemApi";

export function UpdatesHubPanel() {
  const [items, setItems] = useState<ManagedUpdateItem[]>([]);
  const [selectedCat, setSelectedCat] = useState<string>("all");
  const [backupChoice, setBackupChoice] = useState<Record<string, boolean>>({});
  const [notes, setNotes] = useState<Record<string, string>>({});
  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const [loading, setLoading] = useState(false);
  const [feedback, setFeedback] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      const res = await fetchManagedUpdateItems();
      setItems(res.items ?? []);
    } catch {
      setItems([]);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const categories = Array.from(new Set(items.map((i) => i.category)));
  const visible = selectedCat === "all" ? items : items.filter((i) => i.category === selectedCat);

  const handleCheckAll = async () => {
    setLoading(true);
    try {
      const res = await triggerUpdateEngineCheck();
      setItems(res.items ?? []);
      setFeedback("Checked all update sources");
    } catch (err) {
      setFeedback(String(err));
    } finally {
      setLoading(false);
    }
  };

  const handleToggleNotes = async (item: ManagedUpdateItem) => {
    const next = !expanded[item.id];
    setExpanded((prev) => ({ ...prev, [item.id]: next }));
    if (next && !notes[item.id] && item.supports_release_notes) {
      try {
        const res = await fetchUpdateItemReleaseNotes(item.id);
        setNotes((prev) => ({ ...prev, [item.id]: res.release_notes || item.changelog_markdown || "" }));
      } catch {
        setNotes((prev) => ({ ...prev, [item.id]: item.changelog_markdown || "" }));
      }
    }
  };

  const handleInstall = async (item: ManagedUpdateItem) => {
    const backup = item.supports_backup ? (backupChoice[item.id] ?? true) : undefined;
    try {
      const res = await installManagedUpdateItem(item.id, backup);
      setFeedback(res.ok ? `Started update for ${item.title}` : res.error || "Update failed");
      void load();
    } catch (err) {
      setFeedback(String(err));
    }
  };

  return (
    <div className="space-y-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5">
          <button
            type="button"
            onClick={() => setSelectedCat("all")}
            className={`rounded-lg px-2.5 py-1 text-xs ${selectedCat === "all" ? "bg-accent text-on-accent" : "border border-border bg-bg/60 text-text-muted"}`}
          >
            All ({items.length})
          </button>
          {categories.map((cat) => (
            <button
              key={cat}
              type="button"
              onClick={() => setSelectedCat(cat)}
              className={`rounded-lg px-2.5 py-1 text-xs ${selectedCat === cat ? "bg-accent text-on-accent" : "border border-border bg-bg/60 text-text-muted"}`}
            >
              {cat.replace(/_/g, " ")}
            </button>
          ))}
        </div>
        <button
          type="button"
          disabled={loading}
          onClick={() => void handleCheckAll()}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2 disabled:opacity-50"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${loading ? "faserf-nonlinear-spin" : ""}`} />
          Check All
        </button>
      </div>

      {feedback && <p className="text-xs text-accent-text">{feedback}</p>}

      <ul className="space-y-2">
        {visible.map((item) => {
          const isOpen = !!expanded[item.id];
          const changelog = notes[item.id] || item.changelog_markdown;
          const bkp = backupChoice[item.id] ?? true;
          return (
            <li key={`${item.provider_id}:${item.id}`} className="rounded-xl border border-border bg-bg/60 p-3 space-y-2 text-xs">
              <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-2 min-w-0">
                  {item.icon_url && <img src={item.icon_url} alt="" className="h-6 w-6 rounded object-cover" />}
                  <div className="min-w-0">
                    <div className="font-medium text-text truncate">{item.title}</div>
                    <div className="text-text-muted font-mono">
                      {item.installed_version || "—"}
                      {item.has_update && item.latest_version ? ` → ${item.latest_version}` : ""}
                      {item.skipped_version ? ` · skipped ${item.skipped_version}` : ""}
                    </div>
                  </div>
                </div>
                <div className="flex items-center gap-1.5 shrink-0">
                  {item.release_url && (
                    <a
                      href={item.release_url}
                      target="_blank"
                      rel="noreferrer"
                      className="rounded-lg border border-border p-1 text-text-muted hover:text-text"
                      aria-label="Open release URL"
                    >
                      <ExternalLink className="h-3.5 w-3.5" />
                    </a>
                  )}
                  {item.has_update && item.supports_remote_trigger && (
                    <button
                      type="button"
                      onClick={() => void handleInstall(item)}
                      className="rounded-lg bg-amber-500 px-2.5 py-1 font-semibold text-on-accent hover:bg-amber-400"
                    >
                      Update
                    </button>
                  )}
                </div>
              </div>

              <div className="flex flex-wrap items-center gap-2">
                <span className="rounded bg-surface px-1.5 py-0.5 text-[10px] text-text-muted">{item.source_label || item.provider_id}</span>
                {item.supports_backup && item.has_update && (
                  <label className="inline-flex items-center gap-1 text-[11px] text-text-muted cursor-pointer">
                    <input
                      type="checkbox"
                      checked={bkp}
                      onChange={(e) => setBackupChoice((prev) => ({ ...prev, [item.id]: e.target.checked }))}
                    />
                    Backup
                  </label>
                )}
                {(changelog || item.supports_release_notes) && (
                  <button type="button" onClick={() => void handleToggleNotes(item)} className="text-[11px] text-accent-text hover:underline">
                    {isOpen ? "Hide Changelog" : "Changelog"}
                  </button>
                )}
                {item.supports_skip && item.has_update && (
                  <button
                    type="button"
                    onClick={() => void skipManagedUpdateItem(item.id).then(() => load())}
                    className="inline-flex items-center gap-1 text-[11px] text-text-muted hover:text-text"
                  >
                    <SkipForward className="h-3 w-3" /> Skip
                  </button>
                )}
                {item.supports_skip && item.skipped_version && (
                  <button
                    type="button"
                    onClick={() => void clearSkipUpdateItem(item.id).then(() => load())}
                    className="inline-flex items-center gap-1 text-[11px] text-text-muted hover:text-text"
                  >
                    <RotateCcw className="h-3 w-3" /> Clear Skip
                  </button>
                )}
                <button
                  type="button"
                  onClick={() => void refreshManagedUpdateItem(item.id).then(() => load())}
                  className="inline-flex items-center gap-1 text-[11px] text-text-muted hover:text-text"
                >
                  <RefreshCw className="h-3 w-3" /> Refresh
                </button>
              </div>

              {item.phase === "INSTALLING" && (
                <div className="h-1.5 w-full rounded bg-surface overflow-hidden">
                  <div className="h-full bg-accent transition-all" style={{ width: `${item.progress_pct ?? 40}%` }} />
                </div>
              )}

              {isOpen && changelog && (
                <pre className="max-h-48 overflow-auto whitespace-pre-wrap rounded-lg border border-border bg-surface/60 p-2 text-[11px] text-text-muted">
                  {changelog}
                </pre>
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
