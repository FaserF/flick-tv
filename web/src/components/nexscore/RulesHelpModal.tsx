// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Download, HelpCircle, Upload, Volume2, X } from "lucide-react";
import { getRulesModalEntries } from "../../lib/nexscore/engines";
import { saveSfxPrefs, type SfxPrefs } from "../../lib/nexscore/sfx";

export function RulesHelpModal({
  open,
  onClose,
  sfxPrefs,
  onSfxChange,
  onExportBackup,
  onImportBackup,
}: {
  open: boolean;
  onClose: () => void;
  sfxPrefs: SfxPrefs;
  onSfxChange: (next: SfxPrefs) => void;
  onExportBackup: () => void;
  onImportBackup: (json: string) => boolean;
}) {
  const [importText, setImportText] = useState("");
  const [backupNotice, setBackupNotice] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  if (!open) return null;

  const entries = getRulesModalEntries();

  const toggleSfx = (key: keyof SfxPrefs) => {
    const next = { ...sfxPrefs, [key]: !sfxPrefs[key] };
    saveSfxPrefs(next);
    onSfxChange(next);
  };

  const handleImport = () => {
    const ok = onImportBackup(importText);
    setBackupNotice(ok ? "Backup imported successfully." : "Invalid backup JSON.");
    if (ok) setImportText("");
  };

  const content = (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="NexScore Rules, Audio & Backup"
      className="fixed inset-0 z-50 flex items-center justify-center bg-bg/80 p-4 backdrop-blur-sm"
    >
      <div className="max-h-[85vh] w-full max-w-2xl space-y-4 overflow-y-auto rounded-2xl border border-border bg-surface p-5 shadow-2xl">
        <div className="flex items-center justify-between">
          <h2 className="flex items-center gap-2 text-base font-semibold text-text">
            <HelpCircle className="h-4 w-4 text-accent-text" aria-hidden="true" />
            Rules, Audio &amp; Backup
          </h2>
          <button type="button" aria-label="Close help" onClick={onClose} className="rounded-lg p-1 text-text-muted hover:text-text">
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-2 rounded-xl border border-border bg-bg/60 p-3 text-xs">
          <div className="flex items-center gap-1.5 font-semibold text-text">
            <Volume2 className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            Sound Effects &amp; Haptics
          </div>
          <div className="flex flex-wrap gap-3 text-text-muted">
            {([
              ["master", "Master"],
              ["beep", "Beeps"],
              ["fanfare", "Fanfare"],
              ["other", "Ticks"],
              ["haptics", "Haptics"],
            ] as const).map(([key, label]) => (
              <label key={key} className="inline-flex items-center gap-1.5">
                <input type="checkbox" checked={sfxPrefs[key]} onChange={() => toggleSfx(key)} />
                <span>{label}</span>
              </label>
            ))}
          </div>
        </div>

        <div className="space-y-2 rounded-xl border border-border bg-bg/60 p-3 text-xs">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <span className="font-semibold text-text">JSON Backup Export / Import</span>
            <button type="button" onClick={onExportBackup} className="inline-flex items-center gap-1 rounded-lg bg-accent px-2.5 py-1 font-semibold text-on-accent hover:bg-accent-hover">
              <Download className="h-3.5 w-3.5" /> Export JSON
            </button>
          </div>
          <textarea
            value={importText}
            onChange={(e) => setImportText(e.target.value)}
            rows={3}
            placeholder="Paste nexscore.backup.v1 JSON here to restore…"
            aria-label="Backup JSON input"
            className="w-full rounded-lg border border-border bg-surface p-2 font-mono text-[11px] text-text"
          />
          <div className="flex items-center justify-between gap-2">
            <button type="button" onClick={handleImport} disabled={!importText.trim()} className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface px-2.5 py-1 font-medium text-text disabled:opacity-40">
              <Upload className="h-3.5 w-3.5" /> Import JSON
            </button>
            {backupNotice && <span className="text-accent-text">{backupNotice}</span>}
          </div>
        </div>

        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
          {entries.map((entry) => (
            <div key={entry.id} className="rounded-xl border border-border bg-bg/60 p-3 text-xs">
              <div className="font-semibold text-text">{entry.title}</div>
              <p className="mt-1 text-text-muted">{entry.rules}</p>
            </div>
          ))}
        </div>
      </div>
    </div>
  );

  if (typeof document !== "undefined") {
    return createPortal(content, document.body);
  }
  return content;
}
