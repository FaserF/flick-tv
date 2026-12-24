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
  if (!open) return null;
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-overlay p-4 backdrop-blur-sm">
      <div className="w-full max-w-sm space-y-3 rounded-2xl border border-border-strong bg-[#101018] p-5 text-xs text-text shadow-2xl">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-sm font-semibold"><Keyboard className="h-4 w-4 text-emerald-400" /> Keyboard Shortcuts</h3>
          <button type="button" onClick={onClose} aria-label="Close shortcuts" className="rounded p-1 hover:bg-surface-2"><X className="h-4 w-4" /></button>
        </div>
        <div className="space-y-1.5">
          {SHORTCUTS.map(([key, label]) => (
            <div key={key} className="flex items-center justify-between rounded-lg bg-surface-2/70 px-3 py-2">
              <span className="text-text-muted">{label}</span>
              <kbd className="rounded bg-surface-3/80 px-2 py-0.5 font-mono text-[11px] font-semibold text-text">{key}</kbd>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
