import { useEffect, useState } from "react";
import { Compass, PlaySquare, Search, Library, Radio, Shield, KeyRound, Sliders } from "lucide-react";
import { useOptionalMediaPlayer } from "../../media/MediaPlayerContext";
import { deleteVaultEntry, fetchVaultEntries, saveVaultEntry } from "../../media/mediaHubApi";
import type { MediaTrack, VaultEntryView } from "../../media/mediaTypes";
import { MediaHomeView } from "./MediaHomeView";
import { VideoHubView } from "./VideoHubView";
import { MediaSearchView } from "./MediaSearchView";
import { MediaLibraryView } from "./MediaLibraryView";
import { MediaCollectionView } from "./MediaCollectionView";
import { LiveRadioView } from "./LiveRadioView";
import { ProviderVaultPanel } from "./ProviderVaultPanel";
import { ProviderLoginModal } from "./ProviderLoginModal";
import { MediaContextMenuModal } from "./MediaContextMenuModal";

type SuiteTab = "discover" | "video" | "search" | "library" | "radio" | "vault";

export function MediaHubSuiteTabs() {
  const mp = useOptionalMediaPlayer();
  const [tab, setTab] = useState<SuiteTab>("discover");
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
    <section className="space-y-4 rounded-2xl border border-border bg-surface/50 p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5 text-xs">
          {([
            ["discover", "Discover", Compass],
            ["video", "Video", PlaySquare],
            ["search", "Search", Search],
            ["library", "Library", Library],
            ["radio", "Live Radio", Radio],
            ["vault", "Provider Vault", Shield],
          ] as const).map(([id, label, Icon]) => (
            <button
              key={id}
              type="button"
              onClick={() => {
                setCollection(null);
                setTab(id);
              }}
              className={`flex items-center gap-1.5 rounded-xl px-3 py-1.5 font-medium transition ${
                tab === id ? "bg-emerald-500 text-on-accent" : "bg-surface-2/70 text-text-muted hover:bg-surface-2"
              }`}
            >
              <Icon className="h-3.5 w-3.5" /> {label}
            </button>
          ))}
        </div>
        <div className="flex gap-1.5 text-xs">
          <button type="button" onClick={() => mp.openDrawer("audiolab")} className="flex items-center gap-1 rounded-xl border border-border bg-surface-2/70 px-3 py-1.5 hover:bg-surface-3/80">
            <Sliders className="h-3.5 w-3.5" /> Audio Lab
          </button>
          <button type="button" onClick={() => setLoginOpen(true)} className="flex items-center gap-1 rounded-xl border border-emerald-500/30 bg-emerald-500/10 px-3 py-1.5 text-ok hover:bg-emerald-500/20">
            <KeyRound className="h-3.5 w-3.5" /> Connect Account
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
        onPlayFromStart={(track) => mp.playTrack(track)}
      />
    </section>
  );
}
