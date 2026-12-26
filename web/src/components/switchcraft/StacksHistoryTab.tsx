// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Plus, Trash2 } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  deleteSwitchCraftStack,
  fetchStacksAndHistory,
  saveSwitchCraftStack,
  type SwitchCraftHistoryItem,
  type SwitchCraftStack,
} from "../../lib/switchcraftApi";

export function StacksHistoryTab({ disabled = false }: { disabled?: boolean }) {
  const { t } = useI18n();
  const [stacks, setStacks] = useState<SwitchCraftStack[]>([]);
  const [history, setHistory] = useState<SwitchCraftHistoryItem[]>([]);
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [appIdsRaw, setAppIdsRaw] = useState("");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    setBusy(true);
    try {
      const res = await fetchStacksAndHistory();
      setStacks(res.stacks);
      setHistory(res.history);
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  }, [t]);

  useEffect(() => {
    if (disabled) return;
    void load();
  }, [disabled, load]);

  const handleSave = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!name.trim() || disabled) return;
    const app_ids = appIdsRaw
      .split(",")
      .map((s) => s.trim())
      .filter(Boolean);
    setBusy(true);
    try {
      const created = await saveSwitchCraftStack({
        name: name.trim(),
        description: description.trim() || undefined,
        app_ids,
      });
      setStacks((prev) => [created, ...prev]);
      setName("");
      setDescription("");
      setAppIdsRaw("");
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleDelete = async (id: string) => {
    setBusy(true);
    try {
      await deleteSwitchCraftStack(id);
      setStacks((prev) => prev.filter((s) => s.id !== id));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-4">
      <form onSubmit={(e) => void handleSave(e)} className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2.5">
        <h3 className="text-xs font-semibold text-text">{t("switchcraft.stacks_create")}</h3>
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
          <input value={name} onChange={(e) => setName(e.target.value)} disabled={disabled} placeholder={t("switchcraft.stack_name")} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
          <input value={appIdsRaw} onChange={(e) => setAppIdsRaw(e.target.value)} disabled={disabled} placeholder="7zip.7zip, Mozilla.Firefox" className="rounded-xl border border-border bg-bg/70 px-3 py-2 font-mono text-xs text-text" />
          <input value={description} onChange={(e) => setDescription(e.target.value)} disabled={disabled} placeholder={t("switchcraft.stack_desc")} className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text" />
        </div>
        <button type="submit" disabled={disabled || busy || !name.trim()} className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3.5 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
          <Plus className="h-3.5 w-3.5" aria-hidden="true" />
          {t("switchcraft.add")}
        </button>
      </form>

      {notice && <p className="text-xs font-medium text-accent-text">{notice}</p>}

      <section className="space-y-2">
        <h3 className="text-xs font-semibold text-text">{t("switchcraft.stacks_list")} ({stacks.length})</h3>
        {stacks.length === 0 ? (
          <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
        ) : (
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {stacks.map((s) => (
              <div key={s.id} className="flex items-start justify-between gap-2 rounded-xl border border-border bg-surface/50 p-3">
                <div className="min-w-0">
                  <div className="truncate text-xs font-semibold text-text">{s.name}</div>
                  {s.description && <p className="text-[11px] text-text-muted">{s.description}</p>}
                  <div className="mt-1.5 flex flex-wrap gap-1">
                    {s.app_ids.map((id) => (
                      <span key={id} className="rounded bg-surface-2 px-1.5 py-0.5 font-mono text-[10px] text-text-muted">{id}</span>
                    ))}
                  </div>
                </div>
                <button
                  type="button"
                  disabled={disabled || busy}
                  onClick={() => void handleDelete(s.id)}
                  aria-label={t("handoff.delete")}
                  className="rounded-lg border border-rose-500/25 bg-rose-950/40 p-1 text-err hover:bg-rose-900/50"
                >
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </div>
            ))}
          </div>
        )}
      </section>

      <section className="space-y-2 border-t border-border pt-3">
        <h3 className="text-xs font-semibold text-text">{t("switchcraft.history_list")} ({history.length})</h3>
        {history.length === 0 ? (
          <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
        ) : (
          <ul className="space-y-1.5">
            {history.map((h) => (
              <li key={h.id} className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                <span className="font-medium text-text">{h.filename}</span>
                <div className="flex items-center gap-2">
                  <span className="rounded bg-sky-500/15 px-1.5 py-0.5 font-mono text-[10px] text-accent-text">{h.engine}</span>
                  <span className="font-mono text-[10px] text-text-subtle">{h.created_at.slice(0, 16).replace("T", " ")}</span>
                </div>
              </li>
            ))}
          </ul>
        )}
      </section>
    </div>
  );
}
