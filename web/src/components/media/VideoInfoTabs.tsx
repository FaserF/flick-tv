// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Bookmark, ListVideo, MessageSquare, Play, Trash2 } from "lucide-react";
import {
  formatDurationSec,
  getDisplayVideoTitle,
  type VideoBookmark,
  type VideoChapter,
  type VideoComment,
  type VideoItem,
  type VideoSettingsConfig,
} from "../../media/videoTypes";

type InfoTab = "chapters" | "comments" | "bookmarks" | "queue";

export interface VideoInfoTabsProps {
  chapters: VideoChapter[];
  comments: VideoComment[];
  videoBookmarks: VideoBookmark[];
  queue: VideoItem[];
  currentSec: number;
  settings: VideoSettingsConfig;
  onSeek: (sec: number) => void;
  onAddBookmark: (positionSec: number, label: string) => void;
  onDeleteBookmark: (bookmarkId: string) => void;
  onPlayQueueItem: (video: VideoItem) => void;
  onRemoveQueueItem: (videoId: string) => void;
}

export function VideoInfoTabs({
  chapters,
  comments,
  videoBookmarks,
  queue,
  currentSec,
  settings,
  onSeek,
  onAddBookmark,
  onDeleteBookmark,
  onPlayQueueItem,
  onRemoveQueueItem,
}: VideoInfoTabsProps) {
  const [infoTab, setInfoTab] = useState<InfoTab>("chapters");
  const [bookmarkLabel, setBookmarkLabel] = useState("");

  return (
    <div className="space-y-2 border-t border-border pt-2.5">
      <div className="flex flex-wrap gap-1.5 text-[11px]">
        {([
          ["chapters", `Chapters (${chapters.length})`, ListVideo],
          ["comments", `Comments (${comments.length})`, MessageSquare],
          ["bookmarks", `Bookmarks (${videoBookmarks.length})`, Bookmark],
          ["queue", `Up Next (${queue.length})`, Play],
        ] as const).map(([id, label, Icon]) => (
          <button
            key={id}
            type="button"
            onClick={() => setInfoTab(id)}
            className={`flex items-center gap-1 rounded-lg px-2.5 py-1 ${
              infoTab === id ? "bg-emerald-500 font-medium text-on-accent" : "bg-surface-2/70 text-text-muted hover:bg-surface-2"
            }`}
          >
            <Icon className="h-3 w-3" /> {label}
          </button>
        ))}
      </div>

      {infoTab === "chapters" && (
        <div className="grid gap-1.5 sm:grid-cols-2">
          {chapters.length === 0 ? (
            <p className="text-[11px] text-text-muted">No chapters reported for this video.</p>
          ) : (
            chapters.map((ch) => (
              <button
                key={`${ch.start_sec}-${ch.title}`}
                type="button"
                onClick={() => onSeek(ch.start_sec)}
                className="flex items-center justify-between rounded-lg bg-surface-2/70 px-2.5 py-1.5 text-left text-[11px] hover:bg-surface-2"
              >
                <span className="truncate text-text">{ch.title}</span>
                <span className="font-mono text-ok">{formatDurationSec(ch.start_sec)}</span>
              </button>
            ))
          )}
        </div>
      )}

      {infoTab === "comments" && (
        <div className="max-h-56 space-y-2 overflow-y-auto pr-1">
          {comments.length === 0 ? (
            <p className="text-[11px] text-text-muted">No comments available.</p>
          ) : (
            comments.map((c) => (
              <div key={c.id} className="space-y-0.5 rounded-lg bg-surface-2/70 p-2 text-[11px]">
                <div className="flex items-center justify-between text-text-muted">
                  <span className="font-medium text-text">{c.author}</span>
                  <span>{c.published_text}</span>
                </div>
                <p className="text-text-muted">{c.text}</p>
              </div>
            ))
          )}
        </div>
      )}

      {infoTab === "bookmarks" && (
        <div className="space-y-2">
          <div className="flex gap-1.5">
            <input
              type="text"
              value={bookmarkLabel}
              onChange={(e) => setBookmarkLabel(e.target.value)}
              placeholder={`Label at ${formatDurationSec(currentSec)}...`}
              className="flex-1 rounded-lg border border-border bg-overlay/60 px-2.5 py-1 text-[11px]"
            />
            <button
              type="button"
              onClick={() => {
                onAddBookmark(currentSec, bookmarkLabel.trim() || `At ${formatDurationSec(currentSec)}`);
                setBookmarkLabel("");
              }}
              className="rounded-lg bg-emerald-500 px-3 py-1 text-[11px] font-semibold text-on-accent"
            >
              Add
            </button>
          </div>
          {videoBookmarks.map((b) => (
            <div key={b.id} className="flex items-center justify-between rounded-lg bg-surface-2/70 px-2.5 py-1.5 text-[11px]">
              <button type="button" onClick={() => onSeek(b.position_sec)} className="flex items-center gap-2 text-left hover:text-ok">
                <span className="font-mono text-emerald-400">{formatDurationSec(b.position_sec)}</span>
                <span>{b.label}</span>
              </button>
              <button
                type="button"
                onClick={() => onDeleteBookmark(b.id)}
                aria-label={`Delete bookmark ${b.label}`}
                className="text-err hover:text-err"
              >
                <Trash2 className="h-3.5 w-3.5" />
              </button>
            </div>
          ))}
        </div>
      )}

      {infoTab === "queue" && (
        <div className="space-y-1.5">
          {queue.length === 0 ? (
            <p className="text-[11px] text-text-muted">Queue is empty.</p>
          ) : (
            queue.map((item) => (
              <div key={item.video_id} className="flex items-center justify-between gap-2 rounded-lg bg-surface-2/70 px-2.5 py-1.5 text-[11px]">
                <button type="button" onClick={() => onPlayQueueItem(item)} className="truncate text-left hover:text-ok">
                  {getDisplayVideoTitle(item, settings)} · {item.channel_name}
                </button>
                <button
                  type="button"
                  onClick={() => onRemoveQueueItem(item.video_id)}
                  aria-label={`Remove ${item.title}`}
                  className="text-err hover:text-err"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                </button>
              </div>
            ))
          )}
        </div>
      )}
    </div>
  );
}
