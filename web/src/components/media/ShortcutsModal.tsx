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
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm">
      <div className="w-full max-w-sm space-y-3 rounded-2xl border border-white/15 bg-[#101018] p-5 text-xs text-zinc-100 shadow-2xl">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-sm font-semibold"><Keyboard className="h-4 w-4 text-emerald-400" /> Keyboard Shortcuts</h3>
          <button type="button" onClick={onClose} aria-label="Close shortcuts" className="rounded p-1 hover:bg-white/10"><X className="h-4 w-4" /></button>
        </div>
        <div className="space-y-1.5">
          {SHORTCUTS.map(([key, label]) => (
            <div key={key} className="flex items-center justify-between rounded-lg bg-white/5 px-3 py-2">
              <span className="text-zinc-300">{label}</span>
              <kbd className="rounded bg-white/15 px-2 py-0.5 font-mono text-[11px] font-semibold text-white">{key}</kbd>
            </div>
          ))}
        </div>
      </div>
    </div>
  );
}
