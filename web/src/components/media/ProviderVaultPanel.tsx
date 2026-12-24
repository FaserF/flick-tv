import { useState } from "react";
import { Shield, Eye, EyeOff, Trash2 } from "lucide-react";
import type { VaultEntryView } from "../../media/mediaTypes";

export interface ProviderVaultPanelProps {
  entries: ReadonlyArray<VaultEntryView>;
  onSave: (provider: string, value: string) => Promise<void> | void;
  onDelete: (provider: string) => Promise<void> | void;
}

const LABELS: Record<string, string> = {
  spotify: "Spotify Session / Cookie",
  youtube_music: "YouTube Music Cookie",
  youtube_oauth: "YouTube Account (Cross-Device Sync)",
  lastfm: "Last.fm Session Key",
  listenbrainz: "ListenBrainz Token",
  maloja: "Maloja API Key",
  monochrome_flac: "Monochrome FLAC Relay Token",
  qbdlx_flac: "QBDLX FLAC Relay Token",
  jellyfin: "Jellyfin API Key",
  subsonic: "Subsonic / Navidrome Token",
};

const ALL_PROVIDERS = Object.keys(LABELS);

export function ProviderVaultPanel({ entries, onSave, onDelete }: ProviderVaultPanelProps) {
  const [editing, setEditing] = useState<string | null>(null);
  const [draft, setDraft] = useState("");
  const [revealed, setRevealed] = useState<Record<string, boolean>>({});

  const entryMap = new Map(entries.map((e) => [e.provider, e]));
  const merged: VaultEntryView[] = ALL_PROVIDERS.map(
    (provider) => entryMap.get(provider) ?? { provider, configured: false, preview: "" },
  );

  return (
    <section className="space-y-3 rounded-2xl border border-border bg-surface-2/70 p-4">
      <div className="flex items-center justify-between gap-2">
        <h3 className="flex items-center gap-2 text-sm font-semibold text-text">
          <Shield className="h-4 w-4 text-emerald-400" /> Encrypted Provider Vault
        </h3>
        <span className="text-[11px] text-text-muted">Masked by Spoiler Veil</span>
      </div>
      <div className="grid gap-3 md:grid-cols-2">
        {merged.map((entry) => {
          const isShown = revealed[entry.provider] === true;
          return (
            <div key={entry.provider} className="space-y-2 rounded-xl border border-border bg-overlay/50 p-3 text-xs">
              <div className="flex items-center justify-between">
                <span className="font-medium text-text">{LABELS[entry.provider] ?? entry.provider}</span>
                {entry.configured && (
                  <button
                    type="button"
                    aria-label={`Toggle reveal ${entry.provider}`}
                    onClick={() => setRevealed((p) => ({ ...p, [entry.provider]: !isShown }))}
                    className="text-text-muted hover:text-text"
                  >
                    {isShown ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                  </button>
                )}
              </div>
              {entry.configured && (
                <div className={`rounded-lg bg-surface-2/70 px-2.5 py-1.5 font-mono text-[11px] ${isShown ? "text-ok" : "blur-sm select-none text-text-muted"}`}>
                  {entry.preview || "••••••••••••"}
                </div>
              )}
              {editing === entry.provider ? (
                <div className="flex gap-2">
                  <input
                    type="password"
                    value={draft}
                    onChange={(e) => setDraft(e.target.value)}
                    placeholder="Paste token or cookie..."
                    className="min-w-0 flex-1 rounded-lg border border-border-strong bg-overlay/60 px-2.5 py-1.5 text-xs text-text"
                  />
                  <button
                    type="button"
                    onClick={() => {
                      if (!draft.trim()) return;
                      void onSave(entry.provider, draft.trim());
                      setDraft("");
                      setEditing(null);
                    }}
                    className="rounded-lg bg-emerald-500 px-3 py-1.5 font-semibold text-on-accent"
                  >
                    Save
                  </button>
                </div>
              ) : (
                <div className="flex items-center gap-2">
                  <button
                    type="button"
                    onClick={() => {
                      setEditing(entry.provider);
                      setDraft("");
                    }}
                    className="rounded-lg border border-border-strong px-2.5 py-1 font-medium text-text hover:bg-surface-2"
                  >
                    {entry.configured ? "Rotate" : "Add"}
                  </button>
                  {entry.configured && (
                    <button
                      type="button"
                      onClick={() => void onDelete(entry.provider)}
                      className="flex items-center gap-1 rounded-lg px-2 py-1 text-err hover:bg-rose-500/15"
                    >
                      <Trash2 className="h-3 w-3" /> Remove
                    </button>
                  )}
                </div>
              )}
            </div>
          );
        })}
      </div>
    </section>
  );
}
