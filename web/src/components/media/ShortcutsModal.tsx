import { useEffect, useId } from "react";
import { createPortal } from "react-dom";
import { X, Keyboard } from "lucide-react";

const SHORTCUTS: ReadonlyArray<[string, string]> = [
  ["Space", "Play / Pause"],
  ["J / L", "Seek backward / forward 10s"],
  ["N / P", "Next / Previous track"],
  ["M", "Mute / Unmute"],
  ["F", "Toggle Immersive Player"],
  ["?", "Show / Hide keyboard shortcuts"],
];

export function ShortcutsModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const titleId = useId();

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open || typeof document === "undefined") return null;
  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-[var(--faserf-overlay,rgba(0,0,0,0.6))] p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-sm space-y-3 rounded-2xl border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] p-5 text-xs text-[var(--faserf-text)] shadow-2xl"
      >
        <div className="flex items-center justify-between">
          <h3 id={titleId} className="flex items-center gap-2 text-sm font-semibold"><Keyboard className="h-4 w-4 text-emerald-400" /> Keyboard Shortcuts</h3>
          <button type="button" onClick={onClose} aria-label="Close shortcuts" className="rounded p-1 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"><X className="h-4 w-4" /></button>
        </div>
        <div className="space-y-1.5">
          {SHORTCUTS.map(([key, label]) => (
            <div key={key} className="flex items-center justify-between rounded-lg bg-[var(--faserf-surface-2)] px-3 py-2">
              <span className="text-[var(--faserf-text-muted)]">{label}</span>
              <kbd className="rounded bg-[var(--faserf-surface-3)] px-2 py-0.5 font-mono text-[11px] font-semibold text-[var(--faserf-text)]">{key}</kbd>
            </div>
          ))}
        </div>
      </div>
    </div>,
    document.body,
  );
}
