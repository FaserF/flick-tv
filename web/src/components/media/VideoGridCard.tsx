// SPDX-License-Identifier: GPL-3.0-only
import { Clock, Play, Plus, Sparkles } from "lucide-react";
import {
  formatDurationSec,
  getDisplayVideoThumbnail,
  getDisplayVideoTitle,
  type VideoItem,
  type VideoSettingsConfig,
} from "../../media/videoTypes";

export interface VideoGridCardProps {
  item: VideoItem;
  settings: VideoSettingsConfig;
  saved: boolean;
  onOpen: (item: VideoItem) => void;
  onToggleWatchLater: (item: VideoItem) => void;
  onEnqueue: (item: VideoItem) => void;
}

export function VideoGridCard({ item, settings, saved, onOpen, onToggleWatchLater, onEnqueue }: VideoGridCardProps) {
  const title = getDisplayVideoTitle(item, settings);
  const thumb = getDisplayVideoThumbnail(item, settings);
  return (
    <article className="group flex flex-col overflow-hidden rounded-xl border border-border bg-surface transition hover:border-emerald-500/40 hover:bg-surface-2">
      <button type="button" onClick={() => onOpen(item)} className="relative aspect-video w-full overflow-hidden bg-surface-2 text-left">
        {thumb && <img src={thumb} alt="" className="h-full w-full object-cover transition duration-300 group-hover:scale-105" />}
        <span className="absolute bottom-1.5 right-1.5 rounded bg-black/80 px-1.5 py-0.5 font-mono text-[10px] text-white">
          {item.is_live ? "LIVE" : item.is_short ? "SHORT" : formatDurationSec(item.duration_ms / 1000)}
        </span>
        {settings.deArrowEnabled && item.dearrow?.title && (
          <span className="absolute left-1.5 top-1.5 flex items-center gap-0.5 rounded bg-sky-500/85 px-1.5 py-0.5 text-[9px] font-semibold text-white">
            <Sparkles className="h-2.5 w-2.5" /> DeArrow
          </span>
        )}
      </button>
      <div className="flex flex-1 flex-col justify-between gap-2 p-2.5 text-xs">
        <div className="space-y-0.5">
          <button type="button" onClick={() => onOpen(item)} className="line-clamp-2 text-left font-semibold text-text hover:text-ok">
            {title}
          </button>
          <div className="truncate text-[11px] text-text-muted">{item.channel_name}</div>
        </div>
        <div className="flex items-center gap-1.5 text-[10px]">
          <button type="button" onClick={() => onOpen(item)} className="flex items-center gap-1 rounded-lg bg-emerald-500 px-2 py-1 font-semibold text-on-accent">
            <Play className="h-3 w-3" /> Play
          </button>
          <button type="button" onClick={() => onToggleWatchLater(item)} className={`rounded-lg px-2 py-1 ${saved ? "bg-emerald-500/20 text-ok" : "bg-surface-2 text-text hover:bg-surface-3"}`}>
            <Clock className="h-3 w-3" />
          </button>
          <button type="button" onClick={() => onEnqueue(item)} aria-label={`Queue ${title}`} className="rounded-lg bg-surface-2 px-2 py-1 text-text hover:bg-surface-3">
            <Plus className="h-3 w-3" />
          </button>
        </div>
      </div>
    </article>
  );
}
