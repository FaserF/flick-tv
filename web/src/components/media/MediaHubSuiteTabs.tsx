import { useEffect, useState } from "react";
import { Compass, KeyRound, Library, PlaySquare, Radio, Search, Shield, Sliders } from "lucide-react";
import { useOptionalMediaPlayer } from "../../media/MediaPlayerContext";
import { deleteVaultEntry, fetchVaultEntries, saveVaultEntry } from "../../media/mediaHubApi";
import type { MediaTrack, VaultEntryView } from "../../media/mediaTypes";
import type { MediaSuiteTab } from "../../lib/routeResolver";
import { MediaHomeView } from "./MediaHomeView";
import { VideoHubView } from "./VideoHubView";
import { MediaSearchView } from "./MediaSearchView";
import { MediaLibraryView } from "./MediaLibraryView";
import { MediaCollectionView } from "./MediaCollectionView";
import { LiveRadioView } from "./LiveRadioView";
import { ProviderVaultPanel } from "./ProviderVaultPanel";
import { ProviderLoginModal } from "./ProviderLoginModal";
import { MediaContextMenuModal } from "./MediaContextMenuModal";

const TABS = [
  ["discover", "Discover", Compass],
  ["video", "Video", PlaySquare],
  ["search", "Search", Search],
  ["library", "Library", Library],
  ["radio", "Live Radio", Radio],
  ["vault", "Provider Vault", Shield],
] as const;

export function MediaHubSuiteTabs({
  activeTab,
  onTabChange,
}: {
  activeTab?: MediaSuiteTab;
  onTabChange?: (tab: MediaSuiteTab) => void;
} = {}) {
  const mp = useOptionalMediaPlayer();
  const [internalTab, setInternalTab] = useState<MediaSuiteTab>("discover");
  const tab = activeTab ?? internalTab;
  const setTab = (next: MediaSuiteTab) => {
    setInternalTab(next);
    onTabChange?.(next);
  };

  const [collection, setCollection] = useState<MediaTrack | null>(null);
  const [contextItem, setContextItem] = useState<MediaTrack | null>(null);
  const [vaultEntries, setVaultEntries] = useState<VaultEntryView[]>([]);
  const [loginOpen, setLoginOpen] = useState(false);

  useEffect(() => {
    if (tab !== "vault") return;
    void fetchVaultEntries().then((r) => setVaultEntries(r.entries ?? [])).catch(() => undefined);
  }, [tab]);

  if (!mp) return null;

  return (
    <section className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="no-scrollbar flex max-w-full items-center gap-1.5 overflow-x-auto rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-1 backdrop-blur-xl">
          {TABS.map(([id, label, Icon]) => {
            const active = tab === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => {
                  setCollection(null);
                  setTab(id);
                }}
                className={`flex min-h-[38px] shrink-0 items-center gap-1.5 rounded-full px-3.5 text-xs font-semibold transition ${
                  active
                    ? "bg-[var(--faserf-accent,#fa233b)] text-white shadow-[0_6px_18px_color-mix(in_oklch,var(--faserf-accent,#fa233b)_35%,transparent)]"
                    : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
                }`}
              >
                <Icon className="h-3.5 w-3.5" /> {label}
              </button>
            );
          })}
        </div>
        <div className="flex shrink-0 gap-2 text-xs">
          <button
            type="button"
            onClick={() => mp.openDrawer("audiolab")}
            className="flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 font-medium text-[var(--faserf-text)] backdrop-blur-xl transition hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <Sliders className="h-3.5 w-3.5" /> Audio Lab
          </button>
          <button
            type="button"
            onClick={() => setLoginOpen(true)}
            className="flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-accent,#fa233b)]/35 bg-[color-mix(in_oklch,var(--faserf-accent,#fa233b)_14%,transparent)] px-3.5 font-semibold text-[var(--faserf-text)] backdrop-blur-xl transition hover:brightness-110"
          >
            <KeyRound className="h-3.5 w-3.5 text-[var(--faserf-accent,#fa233b)]" /> Connect Account
          </button>
        </div>
      </div>

      {collection ? (
        <MediaCollectionView item={collection} onBack={() => setCollection(null)} />
      ) : tab === "discover" ? (
        <MediaHomeView onOpenCollection={setCollection} />
      ) : tab === "video" ? (
        <VideoHubView />
      ) : tab === "search" ? (
        <MediaSearchView onOpenCollection={setCollection} />
      ) : tab === "library" ? (
        <MediaLibraryView />
      ) : tab === "radio" ? (
        <LiveRadioView />
      ) : (
        <ProviderVaultPanel
          entries={vaultEntries}
          onSave={async (provider, value) => {
            await saveVaultEntry(provider, value);
            const r = await fetchVaultEntries();
            setVaultEntries(r.entries ?? []);
          }}
          onDelete={async (provider) => {
            await deleteVaultEntry(provider);
            const r = await fetchVaultEntries();
            setVaultEntries(r.entries ?? []);
          }}
        />
      )}

      <ProviderLoginModal open={loginOpen} onClose={() => setLoginOpen(false)} />
      <MediaContextMenuModal
        item={contextItem}
        onClose={() => setContextItem(null)}
        onPlayFromStart={(item) => void mp.playTrack(item)}
      />
    </section>
  );
}
