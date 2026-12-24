import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { CodecBadge } from "../components/media/CodecBadge";
import { KaraokeLyricsView } from "../components/media/KaraokeLyricsView";
import { WavyProgress } from "../components/media/WavyProgress";
import { buildDefaultAudioLabConfig } from "../media/audioLabEngine";
import {
  enqueueOutboxOp,
  readOutbox,
  readVaultEnvelope,
  WebOfflineSyncCoordinator,
} from "../media/offlineSyncVault";
import type { SyncSnapshotPayload } from "../media/mediaProApi";

function createMemoryStorage(): Storage {
  const store = new Map<string, string>();
  return {
    get length() { return store.size; },
    clear() { store.clear(); },
    getItem(k: string) { return store.get(k) ?? null; },
    key(i: number) { return Array.from(store.keys())[i] ?? null; },
    removeItem(k: string) { store.delete(k); },
    setItem(k: string, v: string) { store.set(k, v); },
  };
}

function makeSnapshot(revision: number): SyncSnapshotPayload {
  return {
    schema_version: 1,
    revision,
    updated_at: "2026-12-24T00:00:00Z",
    likes: [],
    queue: [],
    queue_history: [],
    lyrics_offsets: {},
    stats_30d: { range: "30d", play_count: 1, total_seconds: 120, top_tracks: [], top_artists: [] },
    mixes: { greeting: "Good evening", your_mix: [], daily_mix: [] },
    content_filter: { filtered_words: [], pure_music_mode: false },
    sleep_timer: { mode: "off", remaining_sec: 0, deadline_ts: 0 },
    settings: {},
  };
}

describe("Music Pro UI & Bitwarden-style Offline Sync", () => {
  beforeEach(() => {
    vi.stubGlobal("localStorage", createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("renders CodecBadge for lossless FLAC and AAC bitrate", () => {
    const { rerender } = render(<CodecBadge codec="flac" lossless />);
    expect(screen.getByTestId("codec-badge").textContent).toContain("FLAC · LOSSLESS");
    rerender(<CodecBadge codec="aac" bitrateKbps={320} />);
    expect(screen.getByTestId("codec-badge").textContent).toContain("AAC 320k");
  });

  it("renders WavyProgress with aria progress", () => {
    render(<WavyProgress progress={0.42} playing />);
    expect(screen.getByRole("progressbar").getAttribute("aria-valuenow")).toBe("42");
  });

  it("supports Classic/Spicy/Karaoke lyrics modes and offset buttons", () => {
    const onOffset = vi.fn();
    render(
      <KaraokeLyricsView
        positionMs={1200}
        offsetMs={100}
        onOffsetChange={onOffset}
        lines={[
          {
            start_ms: 1000,
            end_ms: 3000,
            original: "Hello world",
            syllables: [
              { text: "Hello", start_ms: 1000, end_ms: 1500 },
              { text: "world", start_ms: 1500, end_ms: 3000 },
            ],
          },
        ]}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: /karaoke/i }));
    expect(screen.getByText("Hello")).toBeTruthy();
    expect(screen.getByText("world")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /offset plus 100ms/i }));
    expect(onOffset).toHaveBeenCalledWith(200);
  });

  it("enables soft limiter by default in AudioLab config", () => {
    const cfg = buildDefaultAudioLabConfig();
    expect(cfg.softLimiterEnabled).toBe(true);
    expect(cfg.sleepTimerEndOfTrack).toBe(false);
  });

  it("coexists cleanly with offline outbox flush, revision gating, and fallback", async () => {
    enqueueOutboxOp({ kind: "lyrics_offset", track_id: "t1", offset_ms: 250 });
    expect(readOutbox()).toHaveLength(1);
    let snapshotCalls = 0;

    const coord = new WebOfflineSyncCoordinator({
      getRevision: async () => ({ revision: 3 }),
      pushOutbox: async (ops) => ({ accepted: ops.map((o) => o.op_id), skipped_duplicates: [] }),
      getSnapshot: async () => {
        snapshotCalls += 1;
        return makeSnapshot(3);
      },
    });

    const first = await coord.fullSync();
    expect(first.status).toBe("synced");
    expect(first.updated).toBe(true);
    expect(first.flushedOps).toBe(1);
    expect(readOutbox()).toHaveLength(0);
    expect(snapshotCalls).toBe(1);

    const second = await coord.fullSync();
    expect(second.updated).toBe(false);
    expect(snapshotCalls).toBe(1);

    const offline = new WebOfflineSyncCoordinator({
      getRevision: async () => {
        throw new Error("offline");
      },
      pushOutbox: async () => {
        throw new Error("offline");
      },
      getSnapshot: async () => {
        throw new Error("offline");
      },
    });
    const fallback = await offline.fullSync();
    expect(fallback.status).toBe("offline_cached");
    expect(readVaultEnvelope().revision).toBe(3);
  });
});
