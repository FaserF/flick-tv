// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import {
  BookOpen,
  Cast,
  Disc3,
  Heart,
  ListMusic,
  PlaySquare,
  Radio,
  Repeat,
  Repeat1,
  Send,
  Shuffle,
  Sliders,
  Sparkles,
  Users,
} from "lucide-react";
import { ImmersivePlayerSheet } from "@faserf/addon-ui";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import { askMusicAssistant, requestAiDjCommentary } from "../../media/mediaProApi";
import type { MediaTrack } from "../../media/mediaTypes";
import { apiJson } from "../../lib/api";
import { MeshBackdrop } from "./MeshBackdrop";
import { KaraokeLyricsView } from "./KaraokeLyricsView";
import { RelatedCreditsTab } from "./RelatedCreditsTab";
import { TogetherRoomModal } from "./TogetherRoomModal";

type VisualMode = "audio" | "video" | "canvas";

export function ImmersivePlayerOverlay() {
  const mp = useMediaPlayer();
  const [rightTab, setRightTab] = useState<"lyrics" | "related" | "meaning" | "ai">("lyrics");
  const [visualMode, setVisualMode] = useState<VisualMode>("audio");
  const [togetherOpen, setTogetherOpen] = useState(false);
  const [inlineVideoUrl, setInlineVideoUrl] = useState<string | null>(null);
  const [askInput, setAskInput] = useState("");
  const [askAnswer, setAskAnswer] = useState<string | null>(null);
  const [askSuggestions, setAskSuggestions] = useState<MediaTrack[]>([]);
  const [djCommentary, setDjCommentary] = useState<string | null>(null);
  const [aiBusy, setAiBusy] = useState(false);

  if (!mp.currentTrack) return null;

  const isLiked = mp.likedIds.has(mp.currentTrack.id);
  const nextUp = mp.queue[mp.queueIndex + 1] ?? null;

  const handleVisualSwitch = async (mode: VisualMode) => {
    setVisualMode(mode);
    if (mode !== "video") {
      setInlineVideoUrl(null);
      return;
    }
    try {
      const qs = new URLSearchParams({
        title: mp.currentTrack!.title,
        artist: mp.currentTrack!.artist,
        duration_s: String(mp.durationSec || mp.currentTrack!.duration_s || 0),
        track_id: mp.currentTrack!.id,
      });
      const res = await apiJson<{ found: boolean; stream_url?: string; offset_ms?: number }>(
        `/api/v1/music/video-counterpart?${qs.toString()}`,
      );
      if (res.found && res.stream_url) {
        setInlineVideoUrl(res.stream_url);
      } else {
        setInlineVideoUrl(null);
        mp.switchToVideoAt(mp.positionSec + (res.offset_ms ?? 0) / 1000);
      }
    } catch {
      mp.switchToVideoAt(mp.positionSec);
    }
  };

  const handleAskMusic = async (e: React.FormEvent) => {
    e.preventDefault();
    const prompt = askInput.trim();
    if (!prompt) return;
    setAiBusy(true);
    try {
      const res = await askMusicAssistant(prompt, {
        currentTrack: mp.currentTrack,
        lyricsLines: mp.lyrics.synced.map((l) => l.original).slice(0, 30),
      });
      setAskAnswer(res.answer || "No answer returned.");
      setAskSuggestions(res.suggested_tracks ?? []);
      setAskInput("");
    } catch {
      setAskAnswer("Ask Music backend is currently unavailable.");
    } finally {
      setAiBusy(false);
    }
  };

  const handleAiDj = async () => {
    setAiBusy(true);
    try {
      const res = await requestAiDjCommentary({
        currentTrack: mp.currentTrack,
        nextTrack: nextUp,
        mood: "energetic",
        includeTts: false,
      });
      setDjCommentary(res.commentary || "AI DJ ready for your next track.");
    } catch {
      setDjCommentary("AI DJ commentary unavailable while offline.");
    } finally {
      setAiBusy(false);
    }
  };

  return (
    <>
    <ImmersivePlayerSheet
      open={mp.immersiveOpen}
      onClose={() => mp.setImmersiveOpen(false)}
      title={mp.currentTrack.title}
      subtitle={mp.currentTrack.artist}
      badge={mp.signalPath.label}
      artwork={mp.currentTrack.artwork}
      isPlaying={mp.isPlaying}
      isLive={mp.currentTrack.type === "radio"}
      positionSec={mp.positionSec}
      durationSec={mp.durationSec}
      onSeek={mp.seekTo}
      onTogglePlayPause={mp.togglePlayPause}
      onPrevious={mp.prevTrack}
      onNext={mp.nextTrack}
      backdrop={
        <MeshBackdrop
          enabled={mp.appearance.meshEnabled || visualMode === "canvas"}
          amoledBlack={mp.appearance.amoledBlack}
          accentHex={mp.artworkPalette.dominant}
          vibrantHex={mp.artworkPalette.vibrant}
          mutedHex={mp.artworkPalette.muted}
          intensity={visualMode === "canvas" ? "full" : mp.appearance.animationIntensity}
        />
      }
      headerActions={
        <>
          <div
            role="radiogroup"
            aria-label="Visual playback mode"
            className="hidden items-center gap-0.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] p-0.5 text-[11px] sm:inline-flex"
          >
            {(["audio", "video", "canvas"] as const).map((m) => (
              <button
                key={m}
                type="button"
                role="radio"
                aria-checked={visualMode === m}
                onClick={() => handleVisualSwitch(m)}
                className={`rounded-full px-2.5 py-1 font-semibold capitalize transition ${
                  visualMode === m
                    ? "bg-[var(--faserf-accent)] text-on-accent"
                    : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                {m}
              </button>
            ))}
          </div>
          <button
            type="button"
            onClick={() => mp.switchToVideoAt(mp.positionSec)}
            className="inline-flex min-h-[38px] items-center gap-1.5 rounded-full border border-[var(--faserf-accent)]/40 bg-[color-mix(in_oklch,var(--faserf-accent)_16%,transparent)] px-3 text-xs font-semibold text-[var(--faserf-text)] backdrop-blur-xl transition hover:brightness-110"
          >
            <PlaySquare className="h-3.5 w-3.5 text-[var(--faserf-accent)]" aria-hidden="true" />
            <span>Watch Video</span>
          </button>
          <button
            type="button"
            onClick={() => mp.openDrawer("queue")}
            aria-label="Queue"
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <ListMusic className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={() => mp.openDrawer("audiolab")}
            aria-label="Audio Lab"
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <Sliders className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={() => setTogetherOpen(true)}
            aria-label="Listen Together"
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <Users className="h-4 w-4" />
          </button>
          <button
            type="button"
            onClick={() => mp.setCastModalOpen(true)}
            aria-label="Cast"
            className="grid min-h-[40px] min-w-[40px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text)] backdrop-blur-xl hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <Cast className="h-4 w-4" />
          </button>
        </>
      }
      transportExtras={
        <>
          <button
            type="button"
            onClick={mp.toggleShuffle}
            aria-label="Toggle shuffle"
            className={`grid min-h-[44px] min-w-[44px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] ${
              mp.shuffle ? "text-[var(--faserf-accent)]" : "text-[var(--faserf-text-muted)]"
            }`}
          >
            <Shuffle className="h-5 w-5" />
          </button>
          <button
            type="button"
            onClick={() => void mp.toggleLike(mp.currentTrack!)}
            aria-label="Like"
            className={`grid min-h-[44px] min-w-[44px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] ${
              isLiked ? "text-[var(--faserf-err)]" : "text-[var(--faserf-text-muted)]"
            }`}
          >
            <Heart className="h-5 w-5" fill={isLiked ? "currentColor" : "none"} />
          </button>
          <button
            type="button"
            onClick={mp.cycleRepeat}
            aria-label="Cycle repeat"
            className={`grid min-h-[44px] min-w-[44px] place-items-center rounded-full transition hover:bg-[var(--faserf-glass-surface-2)] ${
              mp.repeat !== "off" ? "text-[var(--faserf-accent)]" : "text-[var(--faserf-text-muted)]"
            }`}
          >
            {mp.repeat === "one" ? <Repeat1 className="h-5 w-5" /> : <Repeat className="h-5 w-5" />}
          </button>
        </>
      }
      sidePanel={
        <>
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--faserf-glass-border)] px-4 py-3 text-xs">
            <div className="flex gap-1.5">
              <button
                type="button"
                onClick={() => setRightTab("lyrics")}
                className={`min-h-[34px] rounded-full px-3.5 font-semibold transition ${
                  rightTab === "lyrics"
                    ? "bg-[var(--faserf-accent)] text-on-accent"
                    : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                Lyrics
              </button>
              <button
                type="button"
                onClick={() => setRightTab("related")}
                className={`min-h-[34px] rounded-full px-3.5 font-semibold transition ${
                  rightTab === "related"
                    ? "bg-[var(--faserf-accent)] text-on-accent"
                    : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                Related
              </button>
              <button
                type="button"
                onClick={() => setRightTab("meaning")}
                className={`flex min-h-[34px] items-center gap-1 rounded-full px-3.5 font-semibold transition ${
                  rightTab === "meaning"
                    ? "bg-[var(--faserf-accent)] text-on-accent"
                    : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                <BookOpen className="h-3.5 w-3.5" /> Meaning
              </button>
              <button
                type="button"
                onClick={() => setRightTab("ai")}
                className={`flex min-h-[34px] items-center gap-1 rounded-full px-3.5 font-semibold transition ${
                  rightTab === "ai"
                    ? "bg-[var(--faserf-accent)] text-on-accent"
                    : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                <Sparkles className="h-3.5 w-3.5" /> Ask / AI DJ
              </button>
            </div>
            {rightTab === "lyrics" && (
              <div className="flex items-center gap-1.5 text-[11px]">
                <button
                  type="button"
                  onClick={() => mp.setDuetMode(!mp.duetMode)}
                  className={`inline-flex items-center gap-1 rounded-full px-2.5 py-1 font-medium ${mp.duetMode ? "bg-[var(--faserf-accent)] text-on-accent" : "bg-[var(--faserf-glass-surface-2)] opacity-75"}`}
                >
                  <Users className="h-3 w-3" /> Duet
                </button>
                <button
                  type="button"
                  onClick={() => mp.setShowRomanization(!mp.showRomanization)}
                  className={`rounded-full px-2.5 py-1 font-medium ${mp.showRomanization ? "bg-[var(--faserf-glass-surface-3)] text-[var(--faserf-text)]" : "opacity-50"}`}
                >
                  Rom
                </button>
                <button
                  type="button"
                  onClick={() => mp.setShowTranslation(!mp.showTranslation)}
                  className={`rounded-full px-2.5 py-1 font-medium ${mp.showTranslation ? "bg-[var(--faserf-glass-surface-3)] text-[var(--faserf-text)]" : "opacity-50"}`}
                >
                  Trans
                </button>
                <button
                  type="button"
                  onClick={() => mp.setLyricsOffsetMs(mp.lyricsOffsetMs - 250)}
                  className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-1"
                >
                  -
                </button>
                <span className="faserf-num text-[var(--faserf-text-muted)]">{mp.lyricsOffsetMs}ms</span>
                <button
                  type="button"
                  onClick={() => mp.setLyricsOffsetMs(mp.lyricsOffsetMs + 250)}
                  className="rounded-full bg-[var(--faserf-glass-surface-2)] px-2 py-1"
                >
                  +
                </button>
              </div>
            )}
          </div>
          <div className="faserf-touch-scroll flex-1 overflow-y-auto p-4">
            {inlineVideoUrl && (
              <div className="mb-4 overflow-hidden rounded-2xl border border-[var(--faserf-glass-border)] bg-black">
                <video
                  src={inlineVideoUrl}
                  controls
                  autoPlay
                  playsInline
                  onLoadedMetadata={(ev) => {
                    ev.currentTarget.currentTime = Math.max(0, mp.positionSec);
                  }}
                  className="aspect-video w-full object-contain"
                />
              </div>
            )}
            {rightTab === "lyrics" ? (
              <KaraokeLyricsView
                lines={mp.lyrics.synced}
                positionMs={mp.positionSec * 1000}
                offsetMs={mp.lyricsOffsetMs}
                showRomanization={mp.showRomanization}
                showTranslation={mp.showTranslation}
                duetMode={mp.duetMode}
                onSeekMs={(ms) => mp.seekTo(ms / 1000)}
              />
            ) : rightTab === "related" ? (
              <RelatedCreditsTab track={mp.currentTrack} />
            ) : rightTab === "meaning" ? (
              <div className="space-y-3 p-2 text-sm">
                {mp.meaning?.found ? (
                  <>
                    <div className="font-semibold text-[var(--faserf-text)]">{mp.meaning.summary}</div>
                    {mp.meaning.annotations.map((ann, idx) => (
                      <div key={idx} className="rounded-2xl bg-[var(--faserf-glass-surface-2)] p-3.5">
                        <div className="text-xs font-semibold text-[var(--faserf-accent)]">{ann.label}</div>
                        <div className="mt-1 text-xs leading-relaxed text-[var(--faserf-text)]">{ann.text}</div>
                      </div>
                    ))}
                    {mp.meaning.url && (
                      <a href={mp.meaning.url} target="_blank" rel="noreferrer" className="inline-block text-xs text-[var(--faserf-accent)] underline">
                        Open on Genius
                      </a>
                    )}
                  </>
                ) : (
                  <div className="py-10 text-center text-xs text-[var(--faserf-text-muted)]">
                    No Genius song meaning found for this track.
                  </div>
                )}
              </div>
            ) : (
              <div className="space-y-4 p-1 text-xs">
                <div className="space-y-2 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] p-3.5">
                  <div className="flex items-center justify-between gap-2">
                    <span className="inline-flex items-center gap-1.5 font-semibold text-[var(--faserf-text)]">
                      <Radio className="h-3.5 w-3.5 text-[var(--faserf-accent)]" /> AI DJ Live Intro
                    </span>
                    <button
                      type="button"
                      disabled={aiBusy}
                      onClick={() => void handleAiDj()}
                      className="rounded-full bg-[var(--faserf-accent)] px-3 py-1 font-semibold text-on-accent hover:brightness-110 disabled:opacity-50"
                    >
                      {aiBusy ? "Mixing…" : "Generate Intro"}
                    </button>
                  </div>
                  <p className="leading-relaxed text-[var(--faserf-text-muted)]">
                    {djCommentary ??
                      `Tap Generate Intro for personalized radio commentary introducing "${mp.currentTrack.title}"${nextUp ? ` into "${nextUp.title}"` : ""}.`}
                  </p>
                </div>

                <form onSubmit={(e) => void handleAskMusic(e)} className="space-y-2">
                  <label className="block font-semibold text-[var(--faserf-text)]">Ask Music</label>
                  <div className="flex gap-2">
                    <input
                      value={askInput}
                      onChange={(e) => setAskInput(e.target.value)}
                      placeholder="Ask about lyrics, mood, BPM, or build a similar mix…"
                      className="flex-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)]/60 px-3.5 py-2 text-xs text-[var(--faserf-text)] placeholder-[var(--faserf-text-subtle)]"
                    />
                    <button
                      type="submit"
                      disabled={aiBusy}
                      aria-label="Send Ask Music prompt"
                      className="grid min-h-[36px] min-w-[36px] place-items-center rounded-full bg-[var(--faserf-accent)] text-on-accent disabled:opacity-50"
                    >
                      <Send className="h-3.5 w-3.5" />
                    </button>
                  </div>
                </form>

                {askAnswer && (
                  <div className="space-y-2 rounded-2xl bg-[var(--faserf-glass-surface-2)] p-3.5">
                    <p className="leading-relaxed text-[var(--faserf-text)]">{askAnswer}</p>
                    {askSuggestions.length > 0 && (
                      <div className="space-y-1 pt-1">
                        {askSuggestions.map((tr) => (
                          <button
                            key={tr.id}
                            type="button"
                            onClick={() => void mp.playTrack(tr, askSuggestions)}
                            className="flex w-full items-center gap-2 rounded-xl bg-[var(--faserf-glass-surface-1)] px-2.5 py-1.5 text-left hover:bg-[var(--faserf-glass-surface-3)]"
                          >
                            <Disc3 className="h-3.5 w-3.5 text-[var(--faserf-accent)]" />
                            <span className="truncate font-semibold text-[var(--faserf-text)]">{tr.title}</span>
                            <span className="truncate text-[var(--faserf-text-muted)]">· {tr.artist}</span>
                          </button>
                        ))}
                      </div>
                    )}
                  </div>
                )}
              </div>
            )}
          </div>
        </>
      }
    />
    <TogetherRoomModal
      open={togetherOpen}
      onClose={() => setTogetherOpen(false)}
      trackId={mp.currentTrack.id}
      trackTitle={mp.currentTrack.title}
      positionSec={mp.positionSec}
      isPlaying={mp.isPlaying}
    />
    </>
  );
}
