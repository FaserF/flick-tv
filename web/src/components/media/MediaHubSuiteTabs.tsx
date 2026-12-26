// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { Clapperboard, Compass, Disc3, KeyRound, Library, PlaySquare, Radio, Search, Shield, Sliders, Tv } from "lucide-react";
import { useOptionalMediaPlayer } from "../../media/MediaPlayerContext";
import { deleteVaultEntry, fetchVaultEntries, saveVaultEntry } from "../../media/mediaHubApi";
import type { MediaTrack, VaultEntryView } from "../../media/mediaTypes";
import type { MediaSuiteTab } from "../../lib/routeResolver";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import { MediaHomeView } from "./MediaHomeView";
import { CinemaHubView } from "./CinemaHubView";
import { VideoHubView } from "./VideoHubView";
import { MediaSearchView } from "./MediaSearchView";
import { MediaLibraryView } from "./MediaLibraryView";
import { MediaCollectionView } from "./MediaCollectionView";
import { LiveRadioView } from "./LiveRadioView";
import { MusicSamplesView } from "./MusicSamplesView";
import { PodcastsView } from "./PodcastsView";
import { RadioTunerPanel } from "./RadioTunerPanel";
import { ProviderVaultPanel } from "./ProviderVaultPanel";
import { ProviderLoginModal } from "./ProviderLoginModal";
import { MediaContextMenuModal } from "./MediaContextMenuModal";

// Unified Super-Media-Hub primary tabs + seamless secondary views (zero truncated labels)
const TABS = [
  ["discover", "For You", Compass],
  ["cinema", "Cinema", Clapperboard],
  ["video", "Video", PlaySquare],
  ["streaming", "Streaming", Tv],
  ["samples", "Samples", Disc3],
  ["podcasts", "Podcasts", Radio],
  ["live_offline", "Live & Offline", Radio],
  ["search", "Search", Search],
  ["library", "Library", Library],
  ["vault", "Provider Vault", Shield],
] as const;

export function MediaHubSuiteTabs({
  activeTab,
  onTabChange,
  onHandoff,
}: {
  activeTab?: MediaSuiteTab;
  onTabChange?: (tab: MediaSuiteTab) => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
} = {}) {
  const mp = useOptionalMediaPlayer();
  const [internalTab, setInternalTab] = useState<MediaSuiteTab>("discover");
  const rawTab = activeTab ?? internalTab;
  const tab: MediaSuiteTab = rawTab === "radio" ? "live_offline" : rawTab;
  const setTab = (next: MediaSuiteTab) => {
    setInternalTab(next);
    onTabChange?.(next);
  };

  const [collection, setCollection] = useState<MediaTrack | null>(null);
  const [contextItem, setContextItem] = useState<MediaTrack | null>(null);
  const [vaultEntries, setVaultEntries] = useState<VaultEntryView[]>([]);
  const [loginOpen, setLoginOpen] = useState(false);

  useEffect(() => {
    const onSwitch = (ev: Event) => {
      const detail = (ev as CustomEvent<{ tab?: MediaSuiteTab }>).detail;
      if (detail?.tab) {
        setCollection(null);
        setInternalTab(detail.tab);
        onTabChange?.(detail.tab);
      }
    };
    window.addEventListener("shl:switch-media-tab", onSwitch);
    return () => window.removeEventListener("shl:switch-media-tab", onSwitch);
  }, [onTabChange]);

  useEffect(() => {
    if (tab !== "vault" && tab !== "streaming") return;
    void fetchVaultEntries().then((r) => setVaultEntries(r.entries ?? [])).catch(() => undefined);
  }, [tab]);

  if (!mp) return null;

  return (
    <section
      className="space-y-6 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)] p-4 text-[var(--faserf-text)] shadow-[var(--faserf-shadow-spatial-card)] sm:p-5"
    >
      <div className="flex flex-wrap items-center justify-between gap-2.5">
        <div className="flex max-w-full items-center gap-2 overflow-x-auto no-scrollbar">
          <div
            role="tablist"
            aria-label="Super Media Hub sections"
            className="no-scrollbar flex max-w-full items-center gap-1.5 overflow-x-auto rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-1 backdrop-blur-xl"
          >
            {TABS.map(([id, label, Icon]) => {
              const active = tab === id;
              return (
                <button
                  key={id}
                  role="tab"
                  aria-selected={active}
                  type="button"
                  onClick={() => {
                    setCollection(null);
                    setTab(id);
                  }}
                  className={`flex min-h-[38px] shrink-0 whitespace-nowrap items-center gap-1.5 rounded-full px-3.5 text-xs font-semibold transition ${
                    active
                      ? "bg-[var(--faserf-accent)] text-on-accent shadow-[0_6px_18px_color-mix(in_oklch,var(--faserf-accent)_35%,transparent)]"
                      : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-2)] hover:text-[var(--faserf-text)]"
                  }`}
                >
                  <Icon className="h-3.5 w-3.5 shrink-0" /> {label}
                </button>
              );
            })}
          </div>
          <button
            type="button"
            onClick={() => {
              setCollection(null);
              if (mp.currentTrack) mp.setImmersiveOpen(true);
              else setTab("discover");
            }}
            className="flex min-h-[38px] shrink-0 whitespace-nowrap items-center gap-1.5 rounded-full border border-[var(--faserf-accent)]/30 bg-[color-mix(in_oklch,var(--faserf-accent)_10%,transparent)] px-3.5 text-xs font-semibold text-[var(--faserf-text)] transition hover:brightness-110"
          >
            <Disc3 className="h-3.5 w-3.5 shrink-0 text-[var(--faserf-accent)]" /> Music
          </button>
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
            className="flex min-h-[40px] items-center gap-1.5 rounded-full border border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_14%,transparent)] px-3.5 font-semibold text-[var(--faserf-text)] backdrop-blur-xl transition hover:brightness-110"
          >
            <KeyRound className="h-3.5 w-3.5 text-[var(--faserf-accent)]" /> Connect Account
          </button>
        </div>
      </div>

      {collection ? (
        <MediaCollectionView item={collection} onBack={() => setCollection(null)} />
      ) : tab === "discover" ? (
        <MediaHomeView onOpenCollection={setCollection} />
      ) : tab === "cinema" ? (
        <CinemaHubView onHandoff={onHandoff} />
      ) : tab === "video" ? (
        <VideoHubView />
      ) : tab === "streaming" ? (
        <div className="space-y-6">
          <MediaHomeView onOpenCollection={setCollection} />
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
        </div>
      ) : tab === "search" ? (
        <MediaSearchView onOpenCollection={setCollection} />
      ) : tab === "library" ? (
        <MediaLibraryView />
      ) : tab === "samples" ? (
        <MusicSamplesView />
      ) : tab === "podcasts" ? (
        <div className="space-y-6">
          <RadioTunerPanel />
          <PodcastsView />
        </div>
      ) : tab === "live_offline" ? (
        <div className="space-y-6">
          <LiveRadioView />
          <MediaLibraryView />
        </div>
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
