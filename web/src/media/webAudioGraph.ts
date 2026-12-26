// SPDX-License-Identifier: GPL-3.0-only
import {
  EQ_FREQUENCIES_HZ,
  createSoftKneeLimiterNode,
  ensureAudioContextRunning,
  type AudioLabConfig,
} from "./audioLabEngine";
import type { DeckId } from "./deckStateMachine";

/**
 * WebAudio DSP graph supporting dual-deck crossfade, 10-band BiquadFilterNode EQ,
 * Mid-Side vocal suppression (Karaoke), soft-knee limiter, and live FFT spectral analysis.
 */
export class WebAudioDspGraph {
  private ctx: AudioContext | null = null;
  private deckGainA: GainNode | null = null;
  private deckGainB: GainNode | null = null;
  private deckBassA: BiquadFilterNode | null = null;
  private deckBassB: BiquadFilterNode | null = null;
  private eqNodes: BiquadFilterNode[] = [];
  private dryGain: GainNode | null = null;
  private karaokeGain: GainNode | null = null;
  private analyser: AnalyserNode | null = null;
  private masterGain: GainNode | null = null;
  private connectedElements = new WeakSet<HTMLAudioElement>();
  private fftBuffer: Float32Array<ArrayBuffer> | null = null;

  private ensureContext(): AudioContext | null {
    if (this.ctx) return this.ctx;
    if (typeof window === "undefined") return null;
    const AudioCtx =
      window.AudioContext ??
      (window as unknown as { webkitAudioContext?: typeof AudioContext }).webkitAudioContext;
    if (!AudioCtx) return null;
    try {
      const ctx = new AudioCtx();
      this.ctx = ctx;

      const mixBus = ctx.createGain();
      mixBus.gain.value = 1;

      this.deckBassA = ctx.createBiquadFilter();
      this.deckBassA.type = "lowshelf";
      this.deckBassA.frequency.value = 180;
      this.deckBassA.gain.value = 0;
      this.deckGainA = ctx.createGain();
      this.deckGainA.gain.value = 1;
      this.deckGainA.connect(this.deckBassA);
      this.deckBassA.connect(mixBus);

      this.deckBassB = ctx.createBiquadFilter();
      this.deckBassB.type = "lowshelf";
      this.deckBassB.frequency.value = 180;
      this.deckBassB.gain.value = 0;
      this.deckGainB = ctx.createGain();
      this.deckGainB.gain.value = 0;
      this.deckGainB.connect(this.deckBassB);
      this.deckBassB.connect(mixBus);

      // 10-band Peaking EQ chain
      let head: AudioNode = mixBus;
      this.eqNodes = EQ_FREQUENCIES_HZ.map((freq) => {
        const filter = ctx.createBiquadFilter();
        filter.type = "peaking";
        filter.frequency.value = freq;
        filter.Q.value = 1.4;
        filter.gain.value = 0;
        head.connect(filter);
        head = filter;
        return filter;
      });

      // Dry path + Mid-Side Vocal Suppression (Karaoke: L - R removes center vocals)
      this.dryGain = ctx.createGain();
      this.dryGain.gain.value = 1;
      head.connect(this.dryGain);

      this.karaokeGain = ctx.createGain();
      this.karaokeGain.gain.value = 0;
      const splitter = ctx.createChannelSplitter(2);
      const invertR = ctx.createGain();
      invertR.gain.value = -1;
      const sideSum = ctx.createGain();
      sideSum.gain.value = 0.85;
      const merger = ctx.createChannelMerger(2);

      head.connect(splitter);
      splitter.connect(sideSum, 0);
      splitter.connect(invertR, 1);
      invertR.connect(sideSum);
      sideSum.connect(merger, 0, 0);
      sideSum.connect(merger, 0, 1);
      merger.connect(this.karaokeGain);

      const postMix = ctx.createGain();
      this.dryGain.connect(postMix);
      this.karaokeGain.connect(postMix);

      const limiter = createSoftKneeLimiterNode(ctx);
      postMix.connect(limiter);

      this.analyser = ctx.createAnalyser();
      this.analyser.fftSize = 2048;
      this.analyser.smoothingTimeConstant = 0.7;
      limiter.connect(this.analyser);

      this.masterGain = ctx.createGain();
      this.masterGain.gain.value = 1;
      this.analyser.connect(this.masterGain);
      this.masterGain.connect(ctx.destination);

      this.fftBuffer = new Float32Array(new ArrayBuffer(this.analyser.frequencyBinCount * 4));
      return ctx;
    } catch {
      return null;
    }
  }

  attachDecks(elA: HTMLAudioElement | null, elB: HTMLAudioElement | null): boolean {
    const ctx = this.ensureContext();
    if (!ctx) return false;
    try {
      if (elA && !this.connectedElements.has(elA) && this.deckGainA) {
        const srcA = ctx.createMediaElementSource(elA);
        srcA.connect(this.deckGainA);
        this.connectedElements.add(elA);
      }
      if (elB && !this.connectedElements.has(elB) && this.deckGainB) {
        const srcB = ctx.createMediaElementSource(elB);
        srcB.connect(this.deckGainB);
        this.connectedElements.add(elB);
      }
      return true;
    } catch {
      return false;
    }
  }

  async resume(): Promise<boolean> {
    return ensureAudioContextRunning(this.ctx);
  }

  applyConfig(cfg: AudioLabConfig): void {
    const ctx = this.ctx;
    if (!ctx) return;
    const now = ctx.currentTime;
    for (let i = 0; i < this.eqNodes.length; i += 1) {
      const node = this.eqNodes[i];
      const band = cfg.eqBands[i];
      if (!node || !band) continue;
      node.frequency.setTargetAtTime(band.frequencyHz, now, 0.02);
      node.Q.setTargetAtTime(band.q || 1.4, now, 0.02);
      node.gain.setTargetAtTime(band.gainDb, now, 0.02);
    }
    if (this.dryGain && this.karaokeGain) {
      this.dryGain.gain.setTargetAtTime(cfg.vocalSuppress ? 0 : 1, now, 0.04);
      this.karaokeGain.gain.setTargetAtTime(cfg.vocalSuppress ? 1 : 0, now, 0.04);
    }
  }

  setDeckGains(gainA: number, gainB: number, rampSec = 0): void {
    const ctx = this.ctx;
    if (!ctx || !this.deckGainA || !this.deckGainB) return;
    const now = ctx.currentTime;
    const a = Math.max(0, Math.min(1, gainA));
    const b = Math.max(0, Math.min(1, gainB));
    if (rampSec > 0.05) {
      this.deckGainA.gain.cancelScheduledValues(now);
      this.deckGainB.gain.cancelScheduledValues(now);
      this.deckGainA.gain.setValueAtTime(this.deckGainA.gain.value, now);
      this.deckGainB.gain.setValueAtTime(this.deckGainB.gain.value, now);
      this.deckGainA.gain.linearRampToValueAtTime(a, now + rampSec);
      this.deckGainB.gain.linearRampToValueAtTime(b, now + rampSec);
    } else {
      this.deckGainA.gain.setValueAtTime(a, now);
      this.deckGainB.gain.setValueAtTime(b, now);
    }
  }

  crossfadeTo(targetDeck: DeckId, durationSec: number): void {
    this.crossfadeBeatAware(targetDeck, durationSec, true);
  }

  /** Beat-aware bass-swap crossfade using equal-power gain ramps + low-shelf bass swap. */
  crossfadeBeatAware(targetDeck: DeckId, durationSec: number, bassSwap = true): void {
    const ctx = this.ctx;
    if (!ctx || !this.deckGainA || !this.deckGainB) {
      if (targetDeck === "A") this.setDeckGains(1, 0, durationSec);
      else this.setDeckGains(0, 1, durationSec);
      return;
    }
    const now = ctx.currentTime;
    const dur = Math.max(0.05, durationSec);
    const outGain = targetDeck === "A" ? this.deckGainB : this.deckGainA;
    const inGain = targetDeck === "A" ? this.deckGainA : this.deckGainB;
    const outBass = targetDeck === "A" ? this.deckBassB : this.deckBassA;
    const inBass = targetDeck === "A" ? this.deckBassA : this.deckBassB;

    const steps = 16;
    const outCurve = new Float32Array(steps);
    const inCurve = new Float32Array(steps);
    for (let i = 0; i < steps; i += 1) {
      const p = i / (steps - 1);
      outCurve[i] = Math.cos(p * Math.PI * 0.5);
      inCurve[i] = Math.sin(p * Math.PI * 0.5);
    }
    outGain.gain.cancelScheduledValues(now);
    inGain.gain.cancelScheduledValues(now);
    outGain.gain.setValueCurveAtTime(outCurve, now, dur);
    inGain.gain.setValueCurveAtTime(inCurve, now, dur);

    if (bassSwap && outBass && inBass) {
      const swapMid = now + dur * 0.45;
      const swapEnd = now + dur * 0.65;
      outBass.gain.cancelScheduledValues(now);
      inBass.gain.cancelScheduledValues(now);
      outBass.gain.setValueAtTime(0, now);
      inBass.gain.setValueAtTime(-14, now);
      outBass.gain.setValueAtTime(0, swapMid);
      inBass.gain.setValueAtTime(-14, swapMid);
      outBass.gain.linearRampToValueAtTime(-14, swapEnd);
      inBass.gain.linearRampToValueAtTime(0, swapEnd);
      outBass.gain.setValueAtTime(0, now + dur + 0.05);
    }
  }

  readSpectrum(): { fftMagnitudesDb: Float32Array; sampleRateHz: number } | null {
    if (!this.analyser || !this.ctx || !this.fftBuffer) return null;
    this.analyser.getFloatFrequencyData(this.fftBuffer);
    return { fftMagnitudesDb: this.fftBuffer, sampleRateHz: this.ctx.sampleRate };
  }

  dispose(): void {
    if (this.ctx && this.ctx.state !== "closed") {
      void this.ctx.close().catch(() => undefined);
    }
    this.ctx = null;
    this.eqNodes = [];
    this.analyser = null;
  }
}
