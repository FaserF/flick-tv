import { useState } from "react";
import { Palette, Server, Trash2 } from "lucide-react";
import { clearMediaServerCache, updateMediaSettings } from "../../media/mediaHubApi";
import { useOptionalMediaPlayer } from "../../media/MediaPlayerContext";
import { DEFAULT_APPEARANCE_PREFS, type MediaAppearancePrefs } from "../../media/mediaTypes";

const ACCENTS = ["#1ed760", "#38bdf8", "#a855f7", "#f59e0b", "#f43f5e", "#10b981"];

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
      });
      setNotice("Media Hub server settings saved.");
    } catch {
      setNotice("Could not save settings to server.");
    }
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
      <section className="space-y-3 rounded-2xl border border-white/10 bg-zinc-900/50 p-5 text-xs">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-white">
          <Palette className="h-4 w-4 text-emerald-400" /> Media Hub Appearance
        </h2>
        <div className="grid gap-3 sm:grid-cols-2">
          <div className="space-y-1.5">
            <div className="text-zinc-400">Look Mode</div>
            <div className="flex gap-2">
              {(["immersive", "classic"] as const).map((mode) => (
                <button
                  key={mode}
                  type="button"
                  onClick={() => setAppearance({ lookMode: mode })}
                  className={`rounded-lg px-3 py-1.5 font-medium capitalize ${appearance.lookMode === mode ? "bg-emerald-500 text-zinc-950" : "bg-white/10 text-zinc-200"}`}
                >
                  {mode}
                </button>
              ))}
            </div>
          </div>
          <div className="space-y-1.5">
            <div className="text-zinc-400">Accent Color</div>
            <div className="flex flex-wrap gap-2">
              {ACCENTS.map((hex) => (
                <button
                  key={hex}
                  type="button"
                  aria-label={`Accent ${hex}`}
                  onClick={() => setAppearance({ accentHex: hex })}
                  className={`h-6 w-6 rounded-full border-2 ${appearance.accentHex === hex ? "border-white scale-110" : "border-transparent"}`}
                  style={{ backgroundColor: hex }}
                />
              ))}
            </div>
          </div>
          <label className="space-y-1">
            <span className="flex justify-between text-zinc-300"><span>Glass Blur</span><span>{appearance.glassBlurPx}px</span></span>
            <input type="range" min={0} max={32} value={appearance.glassBlurPx} onChange={(e) => setAppearance({ glassBlurPx: Number(e.target.value) })} className="w-full accent-emerald-400" />
          </label>
          <div className="flex flex-col gap-1.5 text-zinc-200">
            <label className="flex items-center gap-2"><input type="checkbox" checked={appearance.amoledBlack} onChange={(e) => setAppearance({ amoledBlack: e.target.checked })} /> AMOLED Pure Black</label>
            <label className="flex items-center gap-2"><input type="checkbox" checked={appearance.meshEnabled} onChange={(e) => setAppearance({ meshEnabled: e.target.checked })} /> Dynamic Mesh Backdrop</label>
          </div>
        </div>
      </section>

      <section className="space-y-3 rounded-2xl border border-white/10 bg-zinc-900/50 p-5 text-xs">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-white">
          <Server className="h-4 w-4 text-sky-400" /> Media Hub Audio &amp; Server System
        </h2>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <label className="space-y-1">
            <span className="text-zinc-400">Stream Format</span>
            <select value={format} onChange={(e) => setFormat(e.target.value)} className="w-full rounded-lg border border-white/10 bg-zinc-950 px-2.5 py-1.5 text-white">
              <option value="flac">FLAC (Lossless)</option>
              <option value="mp3">MP3</option>
              <option value="pcm">PCM</option>
            </select>
          </label>
          <label className="space-y-1">
            <span className="text-zinc-400">Bitrate</span>
            <select value={bitrate} onChange={(e) => setBitrate(e.target.value)} className="w-full rounded-lg border border-white/10 bg-zinc-950 px-2.5 py-1.5 text-white">
              <option value="128k">128 kbps</option>
              <option value="192k">192 kbps</option>
              <option value="320k">320 kbps</option>
            </select>
          </label>
          <label className="space-y-1">
            <span className="flex justify-between text-zinc-400"><span>Crossfade</span><span>{crossfadeSec}s</span></span>
            <input type="range" min={0} max={12} value={crossfadeSec} onChange={(e) => setCrossfadeSec(Number(e.target.value))} className="w-full accent-emerald-400" />
          </label>
          <label className="space-y-1">
            <span className="text-zinc-400">Cache Limit (MB)</span>
            <input type="number" min={128} max={20480} value={cacheMaxMb} onChange={(e) => setCacheMaxMb(Number(e.target.value))} className="w-full rounded-lg border border-white/10 bg-zinc-950 px-2.5 py-1.5 text-white" />
          </label>
        </div>
        <div className="flex flex-wrap gap-4 text-zinc-200">
          <label className="flex items-center gap-2"><input type="checkbox" checked={allowGuest} onChange={(e) => setAllowGuest(e.target.checked)} /> Public Guest Mode</label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={novncEnabled} onChange={(e) => setNovncEnabled(e.target.checked)} /> noVNC Browser Login</label>
          <label className="flex items-center gap-2"><input type="checkbox" checked={groupDedup} onChange={(e) => setGroupDedup(e.target.checked)} /> Group Cast Deduplication</label>
        </div>
        <div className="flex flex-wrap gap-2">
          <button type="button" onClick={() => void saveServerPrefs()} className="rounded-xl bg-emerald-500 px-3.5 py-2 font-semibold text-zinc-950">Save Server Preferences</button>
          <button type="button" onClick={() => void clearCache()} className="flex items-center gap-1.5 rounded-xl border border-rose-500/30 bg-rose-500/10 px-3.5 py-2 text-rose-200">
            <Trash2 className="h-3.5 w-3.5" /> Clear Server Cache
          </button>
        </div>
        {notice && <div role="status" className="text-emerald-300">{notice}</div>}
      </section>
    </div>
  );
}
