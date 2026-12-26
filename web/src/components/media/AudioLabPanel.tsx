import { useState } from "react";
import { Sliders, Upload, ShieldCheck, AlertTriangle, Moon, Repeat2 } from "lucide-react";
import {
  EQ_FREQUENCIES_HZ,
  EQ_PRESETS,
  applyEqPreset,
  parseAutoEqProfile,
  type AudioLabConfig,
  type LoudnessTargetLufs,
} from "../../media/audioLabEngine";
import type { SignalPathReport } from "../../media/spectralCheck";

export interface AudioLabPanelProps {
  config: AudioLabConfig;
  signalPath: SignalPathReport;
  positionSec: number;
  sleepRemainingSec: number | null;
  onChange: (next: AudioLabConfig) => void;
}

const LUFS_OPTIONS: ReadonlyArray<LoudnessTargetLufs> = [-18, -14, -11];
const SLEEP_OPTIONS: ReadonlyArray<number | null> = [null, 15, 30, 45, 60];

export function AudioLabPanel({ config, signalPath, positionSec, sleepRemainingSec, onChange }: AudioLabPanelProps) {
  const [autoEqText, setAutoEqText] = useState("");
  const [autoEqMsg, setAutoEqMsg] = useState<string | null>(null);

  const handleBand = (idx: number, gainDb: number) => {
    const next = config.eqBands.map((b, i) => (i === idx ? { ...b, gainDb } : b));
    onChange({ ...config, eqBands: next });
  };

  const handleImportAutoEq = () => {
    const parsed = parseAutoEqProfile(autoEqText);
    if (parsed.length === 0) {
      setAutoEqMsg("No valid AutoEQ filter lines found.");
      return;
    }
    const merged = EQ_FREQUENCIES_HZ.map((freq, idx) => parsed[idx] ?? { frequencyHz: freq, gainDb: 0, q: 1.4 });
    onChange({ ...config, eqBands: merged });
    setAutoEqMsg(`Applied ${parsed.length} AutoEQ bands.`);
  };

  const isWarning = signalPath.verdict === "upsampled_lossy_warning";

  return (
    <div className="flex flex-col gap-4 p-3 text-xs text-text">
      <div className={`flex items-center justify-between rounded-xl border px-3 py-2 ${isWarning ? "border-amber-500/40 bg-amber-500/10 text-warn" : "border-emerald-500/30 bg-emerald-500/10 text-ok"}`}>
        <div className="flex items-center gap-2 font-medium">
          {isWarning ? <AlertTriangle className="h-4 w-4" /> : <ShieldCheck className="h-4 w-4" />}
          <span>{signalPath.label}</span>
        </div>
        {signalPath.bitrateKbps > 0 && <span className="opacity-80">{signalPath.bitrateKbps} kbps</span>}
      </div>

      <section className="space-y-2">
        <div className="flex items-center justify-between">
          <span className="flex items-center gap-1.5 font-semibold"><Sliders className="h-3.5 w-3.5" /> 10-Band EQ</span>
          <div className="flex flex-wrap gap-1">
            {Object.keys(EQ_PRESETS).map((preset) => (
              <button
                key={preset}
                type="button"
                onClick={() => onChange({ ...config, eqBands: applyEqPreset(preset) })}
                className="rounded-md border border-border bg-surface-2/70 px-2 py-0.5 capitalize hover:bg-surface-3/80"
              >
                {preset.replace("_", " ")}
              </button>
            ))}
          </div>
        </div>
        {/* @allow-responsive-stacking: adapts from 5 cols on mobile to 10 cols on sm+ */}
        <div className="grid grid-cols-5 gap-2 sm:grid-cols-10">
          {config.eqBands.map((band, idx) => (
            <label key={band.frequencyHz} className="flex flex-col items-center gap-1 rounded-lg bg-surface-2/70 p-1.5">
              <span className="text-[10px] text-ok">{band.gainDb.toFixed(1)}</span>
              <input
                aria-label={`EQ ${band.frequencyHz}Hz`}
                type="range"
                min={-12}
                max={12}
                step={0.5}
                value={band.gainDb}
                onChange={(e) => handleBand(idx, Number(e.target.value))}
                className="w-full accent-emerald-400"
              />
              <span className="text-[10px] text-text-muted">
                {band.frequencyHz >= 1000 ? `${band.frequencyHz / 1000}k` : Math.round(band.frequencyHz)}
              </span>
            </label>
          ))}
        </div>
      </section>

      <section className="grid gap-3 sm:grid-cols-3">
        <label className="space-y-1 rounded-xl bg-surface-2/70 p-2.5">
          <span className="flex justify-between"><span>Reverb</span><span>{Math.round(config.reverbMix * 100)}%</span></span>
          <input type="range" min={0} max={1} step={0.05} value={config.reverbMix} onChange={(e) => onChange({ ...config, reverbMix: Number(e.target.value) })} className="w-full accent-emerald-400" />
        </label>
        <label className="space-y-1 rounded-xl bg-surface-2/70 p-2.5">
          <span className="flex justify-between"><span>Crossfeed</span><span>{Math.round(config.crossfeed * 100)}%</span></span>
          <input type="range" min={0} max={1} step={0.05} value={config.crossfeed} onChange={(e) => onChange({ ...config, crossfeed: Number(e.target.value) })} className="w-full accent-emerald-400" />
        </label>
        <label className="space-y-1 rounded-xl bg-surface-2/70 p-2.5">
          <span className="flex justify-between"><span>Stereo Width</span><span>{config.stereoWidth.toFixed(2)}x</span></span>
          <input type="range" min={0} max={2} step={0.05} value={config.stereoWidth} onChange={(e) => onChange({ ...config, stereoWidth: Number(e.target.value) })} className="w-full accent-emerald-400" />
        </label>
      </section>

      <section className="grid gap-3 sm:grid-cols-2">
        <div className="space-y-2 rounded-xl bg-surface-2/70 p-2.5">
          <div className="font-semibold">EBU R128 Target (LUFS)</div>
          <div className="flex gap-1.5">
            {LUFS_OPTIONS.map((lufs) => (
              <button
                key={lufs}
                type="button"
                onClick={() => onChange({ ...config, loudnessTargetLufs: lufs })}
                className={`rounded-lg px-2.5 py-1 font-medium ${config.loudnessTargetLufs === lufs ? "bg-emerald-500 text-on-accent" : "bg-surface-2 text-text"}`}
              >
                {lufs} LUFS
              </button>
            ))}
          </div>
          <label className="flex items-center gap-2 pt-1">
            <input type="checkbox" checked={config.vocalSuppress} onChange={(e) => onChange({ ...config, vocalSuppress: e.target.checked })} />
            <span>Karaoke Vocal Suppression (Mid-Side)</span>
          </label>
          <label className="flex items-center gap-2">
            <input type="checkbox" checked={config.silenceTrimmerEnabled} onChange={(e) => onChange({ ...config, silenceTrimmerEnabled: e.target.checked })} />
            <span>Skip Silence</span>
          </label>
        </div>

        <div className="space-y-2 rounded-xl bg-surface-2/70 p-2.5">
          <label className="block space-y-1">
            <span className="flex justify-between"><span>Speed</span><span>{config.speedRate.toFixed(2)}x</span></span>
            <input type="range" min={0.5} max={2} step={0.05} value={config.speedRate} onChange={(e) => onChange({ ...config, speedRate: Number(e.target.value) })} className="w-full accent-emerald-400" />
          </label>
          <label className="block space-y-1">
            <span className="flex justify-between"><span>Pitch</span><span>{config.pitchSemitones > 0 ? `+${config.pitchSemitones}` : config.pitchSemitones} st</span></span>
            <input type="range" min={-12} max={12} step={1} value={config.pitchSemitones} onChange={(e) => onChange({ ...config, pitchSemitones: Number(e.target.value) })} className="w-full accent-emerald-400" />
          </label>
          <label className="flex items-center gap-2">
            <input type="checkbox" checked={config.linkPitchSpeed} onChange={(e) => onChange({ ...config, linkPitchSpeed: e.target.checked })} />
            <span>Link Pitch &amp; Speed</span>
          </label>
        </div>
      </section>

      <section className="grid gap-3 sm:grid-cols-2">
        <div className="space-y-2 rounded-xl bg-surface-2/70 p-2.5">
          <div className="flex items-center gap-1.5 font-semibold"><Repeat2 className="h-3.5 w-3.5" /> A-B Loop</div>
          <div className="flex flex-wrap gap-1.5">
            <button type="button" onClick={() => onChange({ ...config, abLoop: { ...config.abLoop, startSec: Math.round(positionSec) } })} className="rounded-lg bg-surface-2 px-2 py-1 hover:bg-surface-3">
              Set A {config.abLoop.startSec !== null ? `(${config.abLoop.startSec}s)` : ""}
            </button>
            <button type="button" onClick={() => onChange({ ...config, abLoop: { ...config.abLoop, endSec: Math.round(positionSec) } })} className="rounded-lg bg-surface-2 px-2 py-1 hover:bg-surface-3">
              Set B {config.abLoop.endSec !== null ? `(${config.abLoop.endSec}s)` : ""}
            </button>
            <button type="button" onClick={() => onChange({ ...config, abLoop: { startSec: null, endSec: null } })} className="rounded-lg bg-surface-2/70 px-2 py-1 text-text-muted hover:bg-surface-3/80">
              Clear
            </button>
          </div>
        </div>
        <div className="space-y-2 rounded-xl bg-surface-2/70 p-2.5">
          <div className="flex items-center justify-between font-semibold">
            <span className="flex items-center gap-1.5"><Moon className="h-3.5 w-3.5" /> Sleep Timer</span>
            {sleepRemainingSec !== null && <span className="text-ok">{Math.ceil(sleepRemainingSec / 60)}m left</span>}
          </div>
          <div className="flex flex-wrap gap-1">
            {SLEEP_OPTIONS.map((mins) => (
              <button
                key={String(mins)}
                type="button"
                onClick={() => onChange({ ...config, sleepTimerMinutes: mins })}
                className={`rounded-lg px-2 py-1 ${config.sleepTimerMinutes === mins ? "bg-emerald-500 text-on-accent" : "bg-surface-2"}`}
              >
                {mins === null ? "Off" : `${mins}m`}
              </button>
            ))}
          </div>
        </div>
      </section>

      <section className="space-y-2 rounded-xl bg-surface-2/70 p-2.5">
        <div className="flex items-center gap-1.5 font-semibold"><Upload className="h-3.5 w-3.5" /> AutoEQ Import (ParametricEQ.txt)</div>
        <textarea
          value={autoEqText}
          onChange={(e) => setAutoEqText(e.target.value)}
          rows={2}
          placeholder="Filter 1: ON PK Fc 62 Hz Gain 3.5 dB Q 1.4"
          className="w-full rounded-lg border border-border bg-overlay/50 p-2 font-mono text-[11px] text-text"
        />
        <div className="flex items-center justify-between">
          <button type="button" onClick={handleImportAutoEq} className="rounded-lg bg-emerald-500 px-3 py-1 font-semibold text-on-accent">
            Import AutoEQ
          </button>
          {autoEqMsg && <span className="text-ok">{autoEqMsg}</span>}
        </div>
      </section>
    </div>
  );
}
