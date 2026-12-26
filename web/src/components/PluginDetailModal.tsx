// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { createPortal } from "react-dom";
import { Bug, Code2, Copy, ExternalLink, FileText, History, Smartphone, X } from "lucide-react";
import {
  buildPluginAppLink,
  buildPluginDocsUrl,
  buildPluginMyLink,
  buildPluginSourceUrl,
  buildPluginStoreUrl,
  type SyncedPluginItem,
} from "../lib/pluginsApi";

export function PluginDetailModal({
  plugin,
  onClose,
}: {
  plugin: SyncedPluginItem;
  onClose: () => void;
}) {
  const [tab, setTab] = useState<"overview" | "changelog">("overview");
  const [copied, setCopied] = useState(false);

  const meta = plugin.catalog_meta;
  const storeUrl = meta?.store_url || buildPluginStoreUrl(plugin.id);
  const docsUrl = meta?.docs_url || buildPluginDocsUrl(plugin.id);
  const sourceUrl = meta?.source_url || plugin.repo_url || buildPluginSourceUrl(plugin.id);
  const issuesUrl = meta?.issues_url || `https://github.com/FaserF/smarthome-launcher/issues/new?title=%5BPlugin%3A+${encodeURIComponent(plugin.id)}%5D+&labels=plugin`;
  const myUrl = meta?.my_url || buildPluginMyLink(plugin.id);
  const appLink = meta?.app_link || buildPluginAppLink(plugin.id);
  const changelog = meta?.changelog ?? [];

  const handleCopyMyLink = async () => {
    try {
      await navigator.clipboard.writeText(myUrl);
      setCopied(true);
      window.setTimeout(() => setCopied(false), 1500);
    } catch {
      // Clipboard unavailable
    }
  };

  return createPortal(
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm"
      role="dialog"
      aria-modal="true"
      aria-label={`${plugin.name} details`}
    >
      <div className="max-h-[88vh] w-full max-w-2xl overflow-y-auto rounded-2xl border border-border bg-surface p-5 shadow-2xl space-y-4">
        <div className="flex items-start justify-between gap-3">
          <div>
            <div className="flex flex-wrap items-center gap-2">
              <h3 className="text-lg font-bold text-text">{plugin.name}</h3>
              <span className="rounded bg-surface-2 px-2 py-0.5 font-mono text-xs text-text-muted">v{plugin.version}</span>
              {meta?.updated_at && (
                <span className="rounded bg-accent-soft px-2 py-0.5 text-xs font-medium text-accent-text">
                  Updated {meta.updated_at}
                </span>
              )}
            </div>
            {plugin.description && <p className="mt-1 text-sm text-text-muted">{plugin.description}</p>}
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close"
            className="rounded-xl p-1.5 text-text-muted hover:bg-surface-2 hover:text-text"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="flex flex-wrap gap-2">
          <a
            href={storeUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-white"
          >
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
            Web Store
          </a>
          <a
            href={appLink}
            className="inline-flex items-center gap-1.5 rounded-xl bg-accent-soft px-3 py-1.5 text-xs font-semibold text-accent-text ring-1 ring-accent/30"
          >
            <Smartphone className="h-3.5 w-3.5" aria-hidden="true" />
            Open in Native App
          </a>
          <a
            href={docsUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 rounded-xl bg-surface-2 px-3 py-1.5 text-xs font-semibold text-text"
          >
            <FileText className="h-3.5 w-3.5" aria-hidden="true" />
            Docs
          </a>
          <a
            href={sourceUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 rounded-xl bg-surface-2 px-3 py-1.5 text-xs font-semibold text-text"
          >
            <Code2 className="h-3.5 w-3.5" aria-hidden="true" />
            Source
          </a>
          <a
            href={issuesUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="inline-flex items-center gap-1.5 rounded-xl bg-surface-2 px-3 py-1.5 text-xs font-semibold text-text"
          >
            <Bug className="h-3.5 w-3.5" aria-hidden="true" />
            Issue
          </a>
          <button
            type="button"
            onClick={handleCopyMyLink}
            className="inline-flex items-center gap-1.5 rounded-xl bg-surface-2 px-3 py-1.5 text-xs font-semibold text-text"
          >
            <Copy className="h-3.5 w-3.5" aria-hidden="true" />
            {copied ? "Copied!" : "Copy /my/ Link"}
          </button>
        </div>

        <div className="flex gap-2 border-b border-border pb-2">
          <button
            type="button"
            onClick={() => setTab("overview")}
            className={`rounded-lg px-3 py-1 text-xs font-semibold ${tab === "overview" ? "bg-accent-soft text-accent-text" : "text-text-muted hover:text-text"}`}
          >
            Overview &amp; Docs
          </button>
          <button
            type="button"
            onClick={() => setTab("changelog")}
            className={`inline-flex items-center gap-1 rounded-lg px-3 py-1 text-xs font-semibold ${tab === "changelog" ? "bg-accent-soft text-accent-text" : "text-text-muted hover:text-text"}`}
          >
            <History className="h-3.5 w-3.5" aria-hidden="true" />
            Changelog ({changelog.length})
          </button>
        </div>

        {tab === "overview" ? (
          <div className="space-y-3 text-sm text-text-muted">
            {meta?.docs_markdown ? (
              <pre className="whitespace-pre-wrap rounded-xl border border-border bg-bg p-3 font-sans text-xs leading-relaxed text-text">
                {meta.docs_markdown}
              </pre>
            ) : (
              <p className="text-xs">
                Open the <a href={docsUrl} target="_blank" rel="noopener noreferrer" className="text-accent-text underline">full documentation</a> or <a href={storeUrl} target="_blank" rel="noopener noreferrer" className="text-accent-text underline">live Marketplace page</a> for configuration schemas and guides.
              </p>
            )}
          </div>
        ) : (
          <div className="space-y-2">
            {changelog.length === 0 ? (
              <p className="text-xs text-text-muted">No cached git changelog entries available yet.</p>
            ) : (
              <ul className="space-y-1.5">
                {changelog.map((c) => (
                  <li key={c.sha} className="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-bg p-2.5 text-xs">
                    <span className="font-mono text-text-subtle">{c.date}</span>
                    <span className="rounded bg-surface-2 px-1.5 py-0.5 font-mono uppercase text-accent-text">{c.type}</span>
                    <span className="flex-1 text-text">{c.subject}</span>
                    {c.commit_url && (
                      <a href={c.commit_url} target="_blank" rel="noopener noreferrer" className="font-mono text-accent-text underline">
                        {c.short_sha}
                      </a>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}
      </div>
    </div>,
    document.body,
  );
}
