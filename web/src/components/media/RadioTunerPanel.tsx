// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { Radio } from "lucide-react";
import { apiJson } from "../../lib/api";
import { useMediaPlayer } from "../../media/MediaPlayerContext";
import type { MediaTrack } from "../../media/mediaTypes";

const VARIETIES = [
  { key: "familiar", label: "Familiar" },
  { key: "blend", label: "Blend" },
  { key: "discover", label: "Discover" },
  { key: "deep_cuts", label: "Deep Cuts" },
  { key: "popular", label: "Popular" },
] as const;

const MOODS = ["any", "upbeat", "chill", "focus", "workout", "downbeat", "party"] as const;

export function RadioTunerPanel({ defaultSeed = "" }: { defaultSeed?: string }) {
  const mp = useMediaPlayer();
  const [seeds, setSeeds] = useState(defaultSeed);
  const [variety, setVariety] = useState<(typeof VARIETIES)[number]["key"]>("blend");
  const [mood, setMood] = useState<(typeof MOODS)[number]>("any");
  const [status, setStatus] = useState("");
  const [busy, setBusy] = useState(false);

  const startRadio = async () => {
    setBusy(true);
    setStatus("");
    try {
      const qs = new URLSearchParams({ seeds: seeds.trim(), variety, mood, limit: "25" });
      const res = await apiJson<{ tracks: MediaTrack[] }>(`/api/v1/music/radio-tuner?${qs.toString()}`);
      const tracks = res.tracks ?? [];
      if (tracks.length > 0 && tracks[0]) {
        await mp.playTrack(tracks[0], tracks);
        setStatus(`Queued ${tracks.length} tuned track(s).`);
      } else {
        setStatus("No matching tracks found for this seed selection.");
      }
    } catch {
      setStatus("Radio tuner is temporarily unavailable.");
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
      <div className="flex items-center gap-2 text-sm font-bold text-[var(--faserf-text)]">
        <Radio className="h-4 w-4 text-[var(--faserf-accent)]" /> Dynamic Radio Tuner
      </div>
      <input
        value={seeds}
        onChange={(e) => setSeeds(e.target.value)}
        placeholder="Seed artists (comma-separated, up to 5)"
        className="w-full rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)]/60 px-4 py-2 text-xs text-[var(--faserf-text)]"
      />
      <div className="flex flex-wrap gap-1.5">
        {VARIETIES.map((v) => (
          <button
            key={v.key}
            type="button"
            onClick={() => setVariety(v.key)}
            className={`rounded-full px-3 py-1 text-xs font-semibold ${variety === v.key ? "bg-[var(--faserf-accent)] text-on-accent" : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"}`}
          >
            {v.label}
          </button>
        ))}
      </div>
      <div className="flex flex-wrap gap-1.5">
        {MOODS.map((m) => (
          <button
            key={m}
            type="button"
            onClick={() => setMood(m)}
            className={`rounded-full px-3 py-1 text-xs font-medium capitalize ${mood === m ? "bg-[var(--faserf-glass-surface-3)] text-[var(--faserf-text)]" : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"}`}
          >
            {m}
          </button>
        ))}
      </div>
      <div className="flex items-center gap-3">
        <button
          type="button"
          disabled={busy}
          onClick={() => void startRadio()}
          className="rounded-full bg-[var(--faserf-accent)] px-5 py-2 text-xs font-semibold text-on-accent disabled:opacity-50"
        >
          {busy ? "Tuning…" : "Start Tuned Radio"}
        </button>
        {status && <span className="text-xs text-[var(--faserf-text-muted)]">{status}</span>}
      </div>
    </div>
  );
}
