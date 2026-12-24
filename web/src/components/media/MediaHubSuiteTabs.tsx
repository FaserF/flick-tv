import { useEffect, useState } from "react";
import { Compass, Search, Library, Radio, Shield, KeyRound, Sliders } from "lucide-react";
import { useOptionalMediaPlayer } from "../../media/MediaPlayerContext";
import { deleteVaultEntry, fetchVaultEntries, saveVaultEntry } from "../../media/mediaHubApi";
import type { MediaTrack, VaultEntryView } from "../../media/mediaTypes";
import { MediaHomeView } from "./MediaHomeView";
import { MediaSearchView } from "./MediaSearchView";
import { MediaLibraryView } from "./MediaLibraryView";
import { MediaCollectionView } from "./MediaCollectionView";
import { LiveRadioView } from "./LiveRadioView";
import { ProviderVaultPanel } from "./ProviderVaultPanel";
import { ProviderLoginModal } from "./ProviderLoginModal";

type SuiteTab = "discover" | "search" | "library" | "radio" | "vault";

export function MediaHubSuiteTabs() {
  const mp = useOptionalMediaPlayer();
  const [tab, setTab] = useState<SuiteTab>("discover");
  const [collection, setCollection] = useState<MediaTrack | null>(null);
  const [vaultEntries, setVaultEntries] = useState<VaultEntryView[]>([]);
  const [loginOpen, setLoginOpen] = useState(false);

  useEffect(() => {
    if (tab !== "vault") return;
    void fetchVaultEntries().then((r) => setVaultEntries(r.entries ?? [])).catch(() => undefined);
  }, [tab]);

  if (!mp) return null;

  return (
    <section className="space-y-4 rounded-2xl border border-white/10 bg-zinc-900/50 p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap gap-1.5 text-xs">
          {([
            ["discover", "Discover", Compass],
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
                tab === id ? "bg-emerald-500 text-zinc-950" : "bg-white/5 text-zinc-300 hover:bg-white/10"
              }`}
            >
              <Icon className="h-3.5 w-3.5" /> {label}
            </button>
          ))}
        </div>
        <div className="flex gap-1.5 text-xs">
          <button type="button" onClick={() => mp.openDrawer("audiolab")} className="flex items-center gap-1 rounded-xl border border-white/10 bg-white/5 px-3 py-1.5 hover:bg-white/15">
            <Sliders className="h-3.5 w-3.5" /> Audio Lab
          </button>
          <button type="button" onClick={() => setLoginOpen(true)} className="flex items-center gap-1 rounded-xl border border-emerald-500/30 bg-emerald-500/10 px-3 py-1.5 text-emerald-200 hover:bg-emerald-500/20">
            <KeyRound className="h-3.5 w-3.5" /> Connect Account
          </button>
        </div>
      </div>

      {collection ? (
        <MediaCollectionView item={collection} onBack={() => setCollection(null)} />
      ) : tab === "discover" ? (
        <MediaHomeView onOpenCollection={setCollection} />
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
    </section>
  );
}
