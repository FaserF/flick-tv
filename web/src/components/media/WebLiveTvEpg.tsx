import React, { useCallback, useEffect, useState } from "react";
import { RefreshCw, Tv } from "lucide-react";
import { apiJson } from "../../lib/api";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";

interface LiveChannel {
  id: string;
  name: string;
  number?: string;
  stream_url?: string;
  program_title?: string;
  is_favorite?: boolean;
}

export function WebLiveTvEpg({ onHandoff }: { onHandoff?: (payload: UniversalHandoffPayload) => void } = {}) {
  const [channels, setChannels] = useState<LiveChannel[]>([]);
  const [favOnly, setFavOnly] = useState(false);
  const [active, setActive] = useState<LiveChannel | null>(null);
  const [error, setError] = useState(false);

  const load = useCallback(async () => {
    try {
      const data = await apiJson<{ channels?: LiveChannel[]; items?: LiveChannel[] }>("/api/media/livetv/channels");
      setChannels(data.channels ?? data.items ?? []);
      setError(false);
    } catch {
      setError(true);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const visible = favOnly ? channels.filter((c) => c.is_favorite) : channels;

  return (
    <section className="space-y-4 rounded-2xl border border-white/10 bg-zinc-900/50 p-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-white">
          <Tv className="h-5 w-5 text-sky-400" aria-hidden="true" />
          <h2 className="text-base font-semibold">Live TV & 2D EPG (Jellyfin / Emby)</h2>
        </div>
        <div className="flex gap-2">
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "live_tv",
              title: active?.name || "Live TV",
              subtitle: active?.program_title,
              item_id: active?.id,
              stream_url: active?.stream_url,
              virtual_app_id: "live_tv",
              virtual_app_route: "media",
            }}
          />
          <button
            type="button"
            onClick={() => setFavOnly((v) => !v)}
            className={`rounded-lg px-3 py-1.5 text-xs ${favOnly ? "bg-sky-500/20 text-sky-200" : "bg-zinc-950 text-zinc-400"}`}
          >
            {favOnly ? "Favorites" : "All Channels"}
          </button>
          <button
            type="button"
            aria-label="Refresh Live TV EPG"
            onClick={() => void load()}
            className="inline-flex items-center gap-1 rounded-lg border border-white/10 bg-zinc-800 px-3 py-1.5 text-xs text-zinc-100"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" /> Refresh
          </button>
        </div>
      </div>

      {active?.stream_url && (
        <div className="space-y-2 rounded-xl border border-white/10 bg-black p-2">
          <div className="text-xs font-medium text-sky-200">Now Watching: {active.name}</div>
          <video controls autoPlay src={active.stream_url} className="max-h-[340px] w-full rounded-lg" />
        </div>
      )}

      {error && (
        <div className="text-xs text-zinc-400">Connect Jellyfin or Emby in Media Hub to browse Live TV channels and EPG.</div>
      )}

      {visible.length > 0 && (
        <div className="grid grid-cols-1 gap-2 sm:grid-cols-2 lg:grid-cols-3">
          {visible.map((ch) => (
            <button
              key={ch.id}
              type="button"
              onClick={() => setActive(ch)}
              className="rounded-xl border border-white/10 bg-zinc-950/60 p-3 text-left text-xs transition hover:border-sky-400/40"
            >
              <div className="font-semibold text-white">{ch.number ? `${ch.number} · ` : ""}{ch.name}</div>
              <div className="text-zinc-400">{ch.program_title || "Live Broadcast"}</div>
            </button>
          ))}
        </div>
      )}
    </section>
  );
}
