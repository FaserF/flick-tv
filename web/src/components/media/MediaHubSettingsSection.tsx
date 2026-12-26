import { useState } from "react";
import { Palette, Server, Trash2 } from "lucide-react";
import { clearMediaServerCache, updateMediaSettings } from "../../media/mediaHubApi";
import { offlineSyncCoordinator } from "../../media/offlineSyncVault";
import { useOptionalMediaPlayer } from "../../media/MediaPlayerContext";
import { DEFAULT_APPEARANCE_PREFS, type MediaAppearancePrefs } from "../../media/mediaTypes";

const ACCENTS = [
  { label: "Crimson", value: "oklch(63.19% 0.2406 23.41)" },
  { label: "Sky", value: "oklch(75.35% 0.139 232.66)" },
  { label: "Purple", value: "oklch(62.68% 0.2325 303.9)" },
  { label: "Amber", value: "oklch(76.86% 0.1647 70.08)" },
  { label: "Emerald", value: "oklch(69.59% 0.1491 162.48)" },
  { label: "Pink", value: "oklch(72.53% 0.1752 349.76)" },
];

export function MediaHubSettingsSection() {
  const mp = useOptionalMediaPlayer();
  const [localAppearance, setLocalAppearance] = useState<MediaAppearancePrefs>(DEFAULT_APPEARANCE_PREFS);
  const appearance = mp?.appearance ?? localAppearance;
  const setAppearance = (patch: Partial<MediaAppearancePrefs>) => {
    if (mp) mp.setAppearance(patch);
    else setLocalAppearance((prev) => ({ ...prev, ...patch }));
  };
  const [format, setFormat] = useState("flac");
  const [bitrate, setBitrate] = useState("320k");
  const [crossfadeSec, setCrossfadeSec] = useState(4);
  const [cacheMaxMb, setCacheMaxMb] = useState(1024);
  const [allowGuest, setAllowGuest] = useState(false);
  const [novncEnabled, setNovncEnabled] = useState(true);
  const [groupDedup, setGroupDedup] = useState(true);
  const [monochromeEnabled, setMonochromeEnabled] = useState(true);
  const [jiosaavnEnabled, setJiosaavnEnabled] = useState(true);
  const [pureMusicMode, setPureMusicMode] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const saveServerPrefs = async () => {
    try {
      await updateMediaSettings({
        audio_format: format,
        audio_bitrate: bitrate,
        crossfade_seconds: crossfadeSec,
        cache_max_mb: cacheMaxMb,
        allow_guest_mode: allowGuest,
        novnc_enabled: novncEnabled,
        group_dedup: groupDedup,
        monochrome_enabled: monochromeEnabled,
        jiosaavn_enabled: jiosaavnEnabled,
        pure_music_mode: pureMusicMode,
      });
      setNotice("Media Hub server settings saved.");
    } catch {
      setNotice("Could not save settings to server.");
    }
  };

  const syncNow = async () => {
    const res = await offlineSyncCoordinator.fullSync(true);
    setNotice(res.status === "synced" ? `Synced (rev ${res.revision}).` : "Offline: using cached vault.");
  };

  const clearCache = async () => {
    try {
      await clearMediaServerCache();
      setNotice("Server media cache cleared.");
    } catch {
      setNotice("Cache clear requires admin access.");
    }
  };

  return (
    <div className="space-y-4">
      <section className="space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 text-xs backdrop-blur-xl">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
          <Palette className="h-4 w-4 text-[var(--faserf-accent)]" /> Display &amp; Immersive Appearance
        </h2>
        <div className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-2">
            <div className="text-[var(--faserf-text-muted)]">Fallback Accent Color</div>
            <div className="flex flex-wrap gap-2">
              {ACCENTS.map((accent) => (
                <button
                  key={accent.label}
                  type="button"
                  aria-label={`Accent ${accent.label}`}
                  onClick={() => setAppearance({ accentHex: accent.value })}
                  className={`h-8 w-8 rounded-full border-2 transition ${
                    appearance.accentHex === accent.value ? "scale-110 border-white shadow-lg" : "border-transparent opacity-80 hover:opacity-100"
                  }`}
                  style={{ backgroundColor: accent.value }}
                />
              ))}
            </div>
          </div>

          <div className="space-y-2">
            <div className="text-[var(--faserf-text-muted)]">Motion &amp; Mesh Intensity</div>
            <div className="flex flex-wrap gap-1.5">
              {(["full", "reduced", "off"] as const).map((level) => (
                <button
                  key={level}
                  type="button"
                  aria-pressed={appearance.animationIntensity === level}
                  onClick={() => setAppearance({ animationIntensity: level })}
                  className={`min-h-[34px] rounded-full px-3.5 font-semibold capitalize transition ${
                    appearance.animationIntensity === level
                      ? "bg-[var(--faserf-accent)] text-on-accent"
                      : "bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                  }`}
                >
                  {level}
                </button>
              ))}
            </div>
          </div>

          <label className="space-y-1.5">
            <span className="flex justify-between text-[var(--faserf-text-muted)]">
              <span>Glass Blur</span>
              <span className="faserf-num">{appearance.glassBlurPx}px</span>
            </span>
            <input
              type="range"
              min={0}
              max={32}
              value={appearance.glassBlurPx}
              onChange={(e) => setAppearance({ glassBlurPx: Number(e.target.value) })}
              className="w-full accent-[var(--faserf-accent)]"
            />
          </label>

          <div className="flex flex-col gap-2 text-[var(--faserf-text)]">
            <label className="flex items-center gap-2.5">
              <input type="checkbox" checked={appearance.amoledBlack} onChange={(e) => setAppearance({ amoledBlack: e.target.checked })} />
              OLED Pure Black
            </label>
            <label className="flex items-center gap-2.5">
              <input type="checkbox" checked={appearance.meshEnabled} onChange={(e) => setAppearance({ meshEnabled: e.target.checked })} />
              Dynamic Artwork Mesh &amp; Accent
            </label>
          </div>
        </div>
      </section>

      <section className="space-y-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 text-xs backdrop-blur-xl">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
          <Server className="h-4 w-4 text-accent-text" /> Media Hub Audio &amp; Server System
        </h2>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <label className="space-y-1">
            <span className="text-[var(--faserf-text-muted)]">Stream Format</span>
            <select value={format} onChange={(e) => setFormat(e.target.value)} className="w-full rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)] px-2.5 py-2 text-[var(--faserf-text)]">
              <option value="flac">FLAC (Lossless)</option>
              <option value="mp3">MP3</option>
              <option value="pcm">PCM</option>
            </select>
          </label>
          <label className="space-y-1">
            <span className="text-[var(--faserf-text-muted)]">Bitrate</span>
            <select value={bitrate} onChange={(e) => setBitrate(e.target.value)} className="w-full rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)] px-2.5 py-2 text-[var(--faserf-text)]">
              <option value="128k">128 kbps</option>
              <option value="192k">192 kbps</option>
              <option value="320k">320 kbps</option>
            </select>
          </label>
          <label className="space-y-1">
            <span className="flex justify-between text-[var(--faserf-text-muted)]"><span>Crossfade</span><span className="faserf-num">{crossfadeSec}s</span></span>
            <input type="range" min={0} max={12} value={crossfadeSec} onChange={(e) => setCrossfadeSec(Number(e.target.value))} className="w-full accent-[var(--faserf-accent)]" />
          </label>
          <label className="space-y-1">
            <span className="text-[var(--faserf-text-muted)]">Cache Limit (MB)</span>
            <input type="number" min={128} max={20480} value={cacheMaxMb} onChange={(e) => setCacheMaxMb(Number(e.target.value))} className="w-full rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)] px-2.5 py-2 text-[var(--faserf-text)]" />
          </label>
        </div>
        <div className="flex flex-wrap gap-4 text-[var(--faserf-text)]">
          <label className="flex items-center gap-2"><input type="checkbox" checked={allowGuest} onChange={(e) => setAllowGuest(e.target.checked)} /> Allow guest mode</label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={novncEnabled} onChange={(e) => setNovncEnabled(e.target.checked)} /> Enable remote login (noVNC)</label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={groupDedup} onChange={(e) => setGroupDedup(e.target.checked)} /> Deduplicate group playback</label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={monochromeEnabled} onChange={(e) => setMonochromeEnabled(e.target.checked)} /> Monochrome lossless FLAC</label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={jiosaavnEnabled} onChange={(e) => setJiosaavnEnabled(e.target.checked)} /> JioSaavn AAC fallback</label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={pureMusicMode} onChange={(e) => setPureMusicMode(e.target.checked)} /> Pure Music (filter videos)</label>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <button type="button" onClick={() => void saveServerPrefs()} className="min-h-[38px] rounded-full bg-[var(--faserf-accent)] px-4 font-semibold text-on-accent hover:brightness-110">
            Save Media Settings
          </button>
          <button type="button" onClick={() => void syncNow()} className="min-h-[38px] rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]">
            Sync Vault Now
          </button>
          <button type="button" onClick={() => void clearCache()} className="inline-flex min-h-[38px] items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-4 text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]">
            <Trash2 className="h-3.5 w-3.5" /> Clear Server Cache
          </button>
          {notice && <span className="text-[var(--faserf-accent)]">{notice}</span>}
        </div>
      </section>
    </div>
  );
}
