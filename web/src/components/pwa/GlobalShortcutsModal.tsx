import { useEffect, useMemo, useState } from "react";
import { createPortal } from "react-dom";
import { Keyboard, X } from "lucide-react";
import { ShortcutRegistry, formatShortcutKeycaps, type ShortcutDefinition } from "@faserf/pwa-core";

export const DEFAULT_PWA_SHORTCUTS: ShortcutDefinition[] = [
  { id: "help", category: "Global", label: "Keyboard Shortcuts", combo: "?", description: "Toggle this cheat sheet" },
  { id: "palette", category: "Global", label: "Command Palette", combo: "Ctrl+K", description: "Search views, media & actions" },
  { id: "notifications", category: "Global", label: "Notification Center", combo: "Ctrl+Alt+N", description: "Open unified notification drawer" },
  { id: "home", category: "Navigation", label: "Overview", combo: "Ctrl+Alt+H" },
  { id: "media", category: "Navigation", label: "Media Hub", combo: "Ctrl+Alt+M" },
  { id: "smarthome", category: "Navigation", label: "Smart Home", combo: "Ctrl+Alt+S" },
  { id: "settings", category: "Navigation", label: "Settings", combo: "Ctrl+," },
  { id: "play", category: "Media Player", label: "Play / Pause", combo: "Space" },
  { id: "seek-back", category: "Media Player", label: "Seek -10s", combo: "J" },
  { id: "seek-fwd", category: "Media Player", label: "Seek +10s", combo: "L" },
  { id: "mute", category: "Media Player", label: "Toggle Mute", combo: "M" },
  { id: "pip", category: "Media Player", label: "Picture-in-Picture", combo: "P" },
];

export function GlobalShortcutsModal({
  open,
  onClose,
  extraShortcuts = [],
}: {
  open: boolean;
  onClose: () => void;
  extraShortcuts?: ShortcutDefinition[];
}) {
  const [query, setQuery] = useState("");
  const grouped = useMemo(() => {
    const reg = new ShortcutRegistry();
    [...DEFAULT_PWA_SHORTCUTS, ...extraShortcuts].forEach((s) => reg.register(s));
    const matches = reg.search(query);
    const out: Record<string, ShortcutDefinition[]> = {};
    matches.forEach((m) => {
      (out[m.category] ??= []).push(m);
    });
    return out;
  }, [extraShortcuts, query]);

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  if (!open || typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Keyboard Shortcuts"
      onClick={onClose}
      className="fixed inset-0 z-[9999] flex items-center justify-center bg-black/60 p-4 backdrop-blur-md"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-lg space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] p-6 shadow-2xl"
      >
        <div className="flex items-center justify-between gap-3">
          <div className="flex items-center gap-2.5">
            <div className="grid h-9 w-9 place-items-center rounded-xl bg-[var(--faserf-accent)]/15 text-[var(--faserf-accent)]">
              <Keyboard className="h-4.5 w-4.5" aria-hidden="true" />
            </div>
            <div>
              <h2 className="text-base font-bold text-text">Keyboard Shortcuts</h2>
              <p className="text-xs text-text-muted">Quick access controls across Smart Home Launcher</p>
            </div>
          </div>
          <button
            type="button"
            aria-label="Close shortcuts modal"
            onClick={onClose}
            className="rounded-lg p-1.5 text-text-muted hover:bg-surface-2 hover:text-text"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <input
          type="search"
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Filter shortcuts..."
          className="w-full rounded-xl border border-border bg-bg/60 px-3.5 py-2 text-xs text-text outline-none focus:border-[var(--faserf-accent)]"
        />

        <div className="max-h-[360px] space-y-4 overflow-y-auto pr-1">
          {Object.entries(grouped).map(([category, rows]) => (
            <div key={category} className="space-y-1.5">
              <h3 className="text-[11px] font-semibold uppercase tracking-wide text-[var(--faserf-accent)]">
                {category}
              </h3>
              <div className="divide-y divide-border/50">
                {rows.map((row) => (
                  <div key={row.id} className="flex items-center justify-between gap-3 py-2">
                    <div className="min-w-0">
                      <div className="text-xs font-semibold text-text">{row.label}</div>
                      {row.description && <div className="text-[11px] text-text-muted">{row.description}</div>}
                    </div>
                    <div className="flex shrink-0 items-center gap-1">
                      {formatShortcutKeycaps(row.combo).map((cap) => (
                        <kbd
                          key={`${row.id}-${cap}`}
                          className="rounded-md border border-border bg-bg px-2 py-0.5 font-mono text-[11px] font-semibold text-text-muted"
                        >
                          {cap}
                        </kbd>
                      ))}
                    </div>
                  </div>
                ))}
              </div>
            </div>
          ))}
        </div>
      </div>
    </div>,
    document.body,
  );
}
