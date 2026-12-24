import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import {
  applyEqPreset,
  buildDefaultAudioLabConfig,
  computeSleepFadeMultiplier,
  effectiveAbLoopAction,
  parseAutoEqProfile,
} from "../media/audioLabEngine";
import { analyzeSpectralShelf, buildSignalPathReport } from "../media/spectralCheck";
import { computeDriftCorrection, estimateClockOffsetMs } from "../media/togetherSync";
import { DualDeckStateMachine } from "../media/deckStateMachine";
import { AudioLabPanel } from "../components/media/AudioLabPanel";
import { ProviderVaultPanel } from "../components/media/ProviderVaultPanel";
import { KaraokeLyricsView } from "../components/media/KaraokeLyricsView";
import { isIngressContext } from "../components/PwaInstallBanner";

describe("Media Hub Web Audio Engine", () => {
  it("parses AutoEQ ParametricEQ.txt lines and clamps gains", () => {
    const parsed = parseAutoEqProfile(
      "Filter 1: ON PK Fc 62 Hz Gain 18.0 dB Q 1.4\nFilter 2: ON PK Fc 1000 Hz Gain -3.5 dB Q 2.1",
    );
    expect(parsed).toHaveLength(2);
    expect(parsed[0].gainDb).toBe(12);
    expect(parsed[1].gainDb).toBe(-3.5);
    expect(applyEqPreset("bass_boost")).toHaveLength(10);
  });

  it("evaluates A-B loop jump bounds and sleep fade multiplier", () => {
    expect(effectiveAbLoopAction(25, { startSec: 10, endSec: 20 })).toBe(10);
    expect(effectiveAbLoopAction(15, { startSec: 10, endSec: 20 })).toBeNull();
    expect(computeSleepFadeMultiplier(0, 15)).toBe(0);
    expect(computeSleepFadeMultiplier(30, 15)).toBe(1);
    expect(computeSleepFadeMultiplier(7.5, 15)).toBeLessThan(1);
  });

  it("classifies lossless vs upsampled lossy spectrum shelves", () => {
    const lossless = new Array(256).fill(-100);
    lossless[250] = -40;
    expect(analyzeSpectralShelf(lossless, 48_000).verdict).toBe("lossless_verified");

    const lossy = new Array(256).fill(-100);
    lossy[160] = -40;
    expect(analyzeSpectralShelf(lossy, 44_100).verdict).toBe("upsampled_lossy_warning");
  });

  it("computes Together Mode RTT offset and smooth drift correction", () => {
    expect(estimateClockOffsetMs({ clientSendMs: 1000, serverTsMs: 1060, clientRecvMs: 1040 })).toEqual({
      rttMs: 40,
      offsetMs: 40,
    });
    expect(computeDriftCorrection(10).playbackRate).toBe(1.0);
    expect(computeDriftCorrection(175).playbackRate).toBeGreaterThan(1.0);
    expect(computeDriftCorrection(600).shouldHardSeek).toBe(true);
  });

  it("handles dual-deck album-aware gapless and stall-guard recovery", () => {
    const sm = new DualDeckStateMachine();
    sm.loadActive({ id: "t1", title: "One", artist: "A", album: "LP", trackNumber: 1, durationSec: 180 });
    sm.queueLookahead({ id: "t2", title: "Two", artist: "A", album: "LP", trackNumber: 2, durationSec: 180 });
    expect(sm.beginTransition("album_gapless_aware", 6)).toEqual({ effectiveCrossfadeSec: 0, gapless: true });
    expect(sm.triggerStallGuard().recovered).toBe(true);
    expect(sm.getActiveDeck().track?.id).toBe("t2");
  });
});

describe("Media Hub Web UI panels", () => {
  it("renders AudioLabPanel and imports AutoEQ profile", () => {
    const onChange = vi.fn();
    render(
      <AudioLabPanel
        config={buildDefaultAudioLabConfig()}
        signalPath={buildSignalPathReport({ codec: "flac", sampleRateHz: 44100 })}
        positionSec={42}
        sleepRemainingSec={null}
        onChange={onChange}
      />,
    );
    fireEvent.click(screen.getByText("-18 LUFS"));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ loudnessTargetLufs: -18 }));
  });

  it("renders ProviderVaultPanel with masked Spoiler Veil and save action", () => {
    const onSave = vi.fn();
    render(
      <ProviderVaultPanel
        entries={[{ provider: "spotify", configured: true, preview: "sp_...abcd" }]}
        onSave={onSave}
        onDelete={vi.fn()}
      />,
    );
    expect(screen.getByText("Spotify Session / Cookie")).toBeTruthy();
    fireEvent.click(screen.getAllByText("Add")[0]);
    fireEvent.change(screen.getByPlaceholderText("Paste token or cookie..."), { target: { value: "demo-cookie" } });
    fireEvent.click(screen.getByText("Save"));
    expect(onSave).toHaveBeenCalled();
  });

  it("renders 3-tier KaraokeLyricsView and triggers seek", () => {
    const onSeekMs = vi.fn();
    render(
      <KaraokeLyricsView
        lines={[{ start_ms: 1000, end_ms: 5000, original: "Hello", romanization: "He-llo", translation: "Hallo" }]}
        positionMs={2000}
        onSeekMs={onSeekMs}
      />,
    );
    expect(screen.getByText("He-llo")).toBeTruthy();
    expect(screen.getByText("Hallo")).toBeTruthy();
    fireEvent.click(screen.getByText("Hello"));
    expect(onSeekMs).toHaveBeenCalledWith(1000);
    expect(typeof isIngressContext()).toBe("boolean");
  });
});
