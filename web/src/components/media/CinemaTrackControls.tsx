// SPDX-License-Identifier: GPL-3.0-only
import { Captions, FastForward, Maximize2, PictureInPicture2, Play, Volume2 } from "lucide-react";
import type { CinemaMediaStream } from "../../media/cinemaApi";
import { formatDurationSec } from "../../media/videoTypes";

export const CINEMA_QUALITY_OPTIONS = [
  { id: "direct", label: "Original (Direct)", maxHeight: 0 },
  { id: "2160p", label: "4K (2160p)", maxHeight: 2160 },
  { id: "1080p", label: "1080p HD", maxHeight: 1080 },
  { id: "720p", label: "720p", maxHeight: 720 },
  { id: "480p", label: "480p", maxHeight: 480 },
] as const;

export interface CinemaTrackControlsProps {
  quality: string;
  audioIdx: string;
  subIdx: string;
  audioStreams: CinemaMediaStream[];
  subtitleStreams: CinemaMediaStream[];
  chapters: Array<{ title: string; startSec: number }>;
  onQualityChange: (q: string) => void;
  onAudioChange: (idx: string) => void;
  onSubChange: (idx: string) => void;
  onSeek: (sec: number) => void;
  onPiP: () => void;
  onFullscreen: () => void;
}

export function CinemaTrackControls({
  quality,
  audioIdx,
  subIdx,
  audioStreams,
  subtitleStreams,
  chapters,
  onQualityChange,
  onAudioChange,
  onSubChange,
  onSeek,
  onPiP,
  onFullscreen,
}: CinemaTrackControlsProps) {
  return (
    <>
      <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
        <div className="flex flex-wrap items-center gap-2">
          <label className="inline-flex items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1.5">
            <FastForward className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
            <select aria-label="Cinema quality" value={quality} onChange={(e) => onQualityChange(e.target.value)} className="bg-transparent text-xs text-[var(--faserf-text)] outline-none">
              {CINEMA_QUALITY_OPTIONS.map((q) => <option key={q.id} value={q.id} className="bg-[var(--faserf-surface)]">{q.label}</option>)}
            </select>
          </label>
          {audioStreams.length > 0 && (
            <label className="inline-flex items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1.5">
              <Volume2 className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
              <select aria-label="Cinema audio track" value={audioIdx} onChange={(e) => onAudioChange(e.target.value)} className="bg-transparent text-xs text-[var(--faserf-text)] outline-none">
                {audioStreams.map((s, i) => {
                  const id = String(s.Index ?? s.index ?? i);
                  return <option key={id} value={id} className="bg-[var(--faserf-surface)]">{s.DisplayTitle || s.Title || s.Language || `Audio ${i + 1}`}</option>;
                })}
              </select>
            </label>
          )}
          {subtitleStreams.length > 0 && (
            <label className="inline-flex items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 py-1.5">
              <Captions className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
              <select aria-label="Cinema subtitles" value={subIdx} onChange={(e) => onSubChange(e.target.value)} className="bg-transparent text-xs text-[var(--faserf-text)] outline-none">
                <option value="off" className="bg-[var(--faserf-surface)]">Subtitles Off</option>
                {subtitleStreams.map((s, i) => {
                  const id = String(s.Index ?? s.index ?? i);
                  return <option key={id} value={id} className="bg-[var(--faserf-surface)]">{s.DisplayTitle || s.Title || s.Language || `Sub ${i + 1}`}</option>;
                })}
              </select>
            </label>
          )}
        </div>
        <div className="flex items-center gap-1.5">
          <button type="button" aria-label="Picture in picture" onClick={onPiP} className="grid min-h-[36px] min-w-[36px] place-items-center rounded-full bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]">
            <PictureInPicture2 className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
          <button type="button" aria-label="Fullscreen" onClick={onFullscreen} className="grid min-h-[36px] min-w-[36px] place-items-center rounded-full bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]">
            <Maximize2 className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </div>
      </div>
      {chapters.length > 0 && (
        <div className="flex flex-wrap gap-1.5 border-t border-[var(--faserf-glass-border)] pt-2.5">
          {chapters.map((ch, idx) => (
            <button
              key={`${ch.startSec}-${idx}`}
              type="button"
              onClick={() => onSeek(ch.startSec)}
              className="inline-flex items-center gap-1.5 rounded-full bg-[var(--faserf-glass-surface-2)] px-3 py-1 text-[11px] text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
            >
              <Play className="h-2.5 w-2.5 text-[var(--faserf-accent)]" aria-hidden="true" />
              <span>{ch.title}</span>
              <span className="font-mono text-[var(--faserf-text-muted)]">{formatDurationSec(ch.startSec)}</span>
            </button>
          ))}
        </div>
      )}
    </>
  );
}
