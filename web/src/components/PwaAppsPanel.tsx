import React, { useState } from "react";
import { createPortal } from "react-dom";
import { ExternalLink, Globe, Plus, Trash2, X } from "lucide-react";
import { useI18n } from "../i18n";
import {
  PWA_STARTER_TEMPLATES,
  isValidPwaUrl,
  removePwaApp,
  upsertPwaApp,
  visiblePwaApps,
  type PwaAppEntry,
  type PwaStarterTemplate,
} from "../lib/pwaAppsApi";

export interface PwaAppsPanelProps {
  active: boolean;
  installed: boolean;
  apps: PwaAppEntry[];
  onAppsChange: (apps: PwaAppEntry[]) => void;
  onEnableOrReinstall?: () => void;
}

export function PwaAppsPanel({
  active,
  installed,
  apps,
  onAppsChange,
  onEnableOrReinstall,
}: PwaAppsPanelProps) {
  const { t } = useI18n();
  const [name, setName] = useState("");
  const [url, setUrl] = useState("");
  const [selectedTemplate, setSelectedTemplate] = useState<PwaStarterTemplate | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [launched, setLaunched] = useState<PwaAppEntry | null>(null);

  if (!active || !installed) {
    return (
      <section className="rounded-2xl border border-dashed border-border bg-surface/40 p-5 space-y-2">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h2 className="text-sm font-semibold text-text">{t("plugins.pwa_title")}</h2>
            <p className="text-xs text-text-muted">
              {installed ? t("plugins.pwa_disabled_hint") : t("plugins.pwa_uninstalled_hint")}
            </p>
          </div>
          {onEnableOrReinstall && (
            <button
              type="button"
              onClick={onEnableOrReinstall}
              className="rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400"
            >
              {installed ? t("plugins.toggle_enable") : t("plugins.reinstall")}
            </button>
          )}
        </div>
      </section>
    );
  }

  const handleSelectTemplate = (tpl: PwaStarterTemplate) => {
    setSelectedTemplate(tpl);
    setName(tpl.name);
    setUrl("");
    setError(null);
  };

  const handleAdd = (e: React.FormEvent) => {
    e.preventDefault();
    if (!isValidPwaUrl(url)) {
      setError(t("plugins.pwa_invalid_url"));
      return;
    }
    try {
      const next = upsertPwaApp(name, url, {
        templateId: selectedTemplate?.id,
        icon: selectedTemplate?.icon,
      });
      onAppsChange(next);
      setName("");
      setUrl("");
      setSelectedTemplate(null);
      setError(null);
    } catch {
      setError(t("plugins.pwa_invalid_url"));
    }
  };

  const handleRemove = (id: string) => {
    const next = removePwaApp(id);
    onAppsChange(next);
    if (launched?.id === id) setLaunched(null);
  };

  const activeApps = visiblePwaApps(apps);

  return (
    <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h2 className="text-sm font-semibold text-text flex items-center gap-1.5">
            <Globe className="h-4 w-4 text-accent-text" aria-hidden="true" />
            {t("plugins.pwa_title")}
          </h2>
          <p className="text-xs text-text-muted">{t("plugins.pwa_subtitle")}</p>
        </div>
      </div>

      <div className="flex flex-wrap gap-2">
        {PWA_STARTER_TEMPLATES.map((tpl) => (
          <button
            key={tpl.id}
            type="button"
            onClick={() => handleSelectTemplate(tpl)}
            className={`rounded-xl px-2.5 py-1.5 text-xs font-medium transition ${
              selectedTemplate?.id === tpl.id
                ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                : "border border-border bg-bg/60 text-text-muted hover:text-text"
            }`}
          >
            <span className="mr-1" aria-hidden="true">{tpl.icon}</span>
            {tpl.name}
          </button>
        ))}
      </div>

      <form onSubmit={handleAdd} className="flex flex-wrap gap-2">
        <input
          value={name}
          onChange={(e) => setName(e.target.value)}
          placeholder={t("plugins.pwa_name_placeholder")}
          aria-label={t("plugins.pwa_name_placeholder")}
          className="min-w-[140px] rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text placeholder-zinc-500"
        />
        <input
          value={url}
          onChange={(e) => {
            setUrl(e.target.value);
            if (error) setError(null);
          }}
          placeholder={selectedTemplate?.placeholderUrl ?? t("plugins.pwa_url_placeholder")}
          aria-label={t("plugins.pwa_url_placeholder")}
          className="min-w-[220px] flex-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text placeholder-zinc-500"
        />
        <button
          type="submit"
          className="inline-flex items-center gap-1 rounded-xl bg-emerald-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-emerald-400"
        >
          <Plus className="h-3.5 w-3.5" aria-hidden="true" />
          {t("plugins.pwa_add")}
        </button>
      </form>
      {error && <p className="text-xs text-err">{error}</p>}

      {activeApps.length === 0 ? (
        <p className="text-xs text-text-muted">{t("plugins.pwa_empty")}</p>
      ) : (
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {activeApps.map((app) => (
            <div
              key={app.id}
              className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2.5"
            >
              <div className="min-w-0">
                <div className="truncate text-xs font-semibold text-text">
                  {app.icon ? `${app.icon} ` : ""}{app.name}
                </div>
                <div className="truncate font-mono text-[10px] text-text-muted">{app.url}</div>
              </div>
              <div className="flex shrink-0 items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setLaunched(app)}
                  className="rounded-lg bg-sky-500/20 px-2.5 py-1 text-xs font-medium text-accent-text hover:bg-sky-500/30"
                >
                  {t("plugins.pwa_launch")}
                </button>
                <a
                  href={app.url}
                  target="_blank"
                  rel="noopener noreferrer"
                  aria-label={t("plugins.pwa_open_tab")}
                  className="rounded-lg border border-border p-1 text-text-muted hover:text-text"
                >
                  <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
                </a>
                <button
                  type="button"
                  onClick={() => handleRemove(app.id)}
                  aria-label={t("plugins.pwa_remove")}
                  className="rounded-lg border border-rose-500/25 bg-rose-950/40 p-1 text-err hover:bg-rose-900/50"
                >
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </div>
            </div>
          ))}
        </div>
      )}

      {launched && typeof document !== "undefined" && createPortal(
        <div
          role="dialog"
          aria-modal="true"
          aria-label={launched.name}
          className="fixed inset-0 z-50 flex flex-col bg-bg/95 p-4 backdrop-blur"
        >
          <div className="mb-3 flex items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="truncate text-sm font-semibold text-text">{launched.name}</div>
              <div className="truncate font-mono text-[11px] text-text-muted">{launched.url}</div>
            </div>
            <div className="flex items-center gap-2">
              <a
                href={launched.url}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex items-center gap-1 rounded-xl border border-border bg-surface px-3 py-1.5 text-xs text-text hover:bg-surface-2"
              >
                <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
                {t("plugins.pwa_open_tab")}
              </a>
              <button
                type="button"
                onClick={() => setLaunched(null)}
                aria-label={t("handoff.close")}
                className="rounded-xl border border-border bg-surface p-1.5 text-text hover:bg-surface-2"
              >
                <X className="h-4 w-4" aria-hidden="true" />
              </button>
            </div>
          </div>
          <iframe
            src={launched.url}
            title={launched.name}
            sandbox="allow-scripts allow-same-origin allow-forms allow-popups"
            className="flex-1 rounded-2xl border border-border bg-white"
          />
        </div>,
        document.body,
      )}
    </section>
  );
}
