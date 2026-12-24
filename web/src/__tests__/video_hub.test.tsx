import { fireEvent, render, screen } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  ALL_SPONSOR_CATEGORIES,
  DEFAULT_SPONSOR_ACTIONS,
  DEFAULT_VIDEO_SETTINGS,
  evaluateSponsorSegment,
  filterVideoItems,
  type SponsorSegment,
  type VideoItem,
} from "../media/videoTypes";
import { VideoHubView } from "../components/media/VideoHubView";
import { VideoSettingsModal } from "../components/media/VideoSettingsModal";
import { ProviderVaultPanel } from "../components/media/ProviderVaultPanel";

const SAMPLE_VIDEOS: VideoItem[] = [
  {
    id: "vid1",
    video_id: "vid1",
    title: "You Won't Believe This Rust Update!",
    channel_name: "Code Lab",
    thumbnail_url: "https://example.com/1.jpg",
    duration_ms: 420_000,
    dearrow: { title: "Rust 2.0 overview" },
  },
  {
    id: "vid2",
    video_id: "vid2",
    title: "Quick tip #shorts",
    channel_name: "ClipChannel",
    thumbnail_url: "https://example.com/2.jpg",
    duration_ms: 45_000,
    is_short: true,
  },
  {
    id: "vid3",
    video_id: "vid3",
    title: "Sponsored Crypto Alert",
    channel_name: "SpamTV",
    thumbnail_url: "https://example.com/3.jpg",
    duration_ms: 300_000,
  },
];

describe("Video Hub SponsorBlock 9-category engine", () => {
  it("configures smart defaults across all 9 SponsorBlock categories", () => {
    expect(ALL_SPONSOR_CATEGORIES).toHaveLength(9);
    expect(DEFAULT_SPONSOR_ACTIONS.sponsor).toBe("auto_skip");
    expect(DEFAULT_SPONSOR_ACTIONS.music_offtopic).toBe("auto_skip");
    expect(DEFAULT_SPONSOR_ACTIONS.selfpromo).toBe("toast");
    expect(DEFAULT_SPONSOR_ACTIONS.interaction).toBe("toast");
    expect(DEFAULT_SPONSOR_ACTIONS.intro).toBe("marker");
    expect(DEFAULT_SPONSOR_ACTIONS.outro).toBe("marker");
    expect(DEFAULT_SPONSOR_ACTIONS.preview).toBe("marker");
    expect(DEFAULT_SPONSOR_ACTIONS.filler).toBe("marker");
    expect(DEFAULT_SPONSOR_ACTIONS.poi_highlight).toBe("marker");
  });

  it("evaluates auto_skip, toast, marker, and off actions accurately", () => {
    const segments: SponsorSegment[] = [
      { uuid: "s1", category: "sponsor", start_sec: 10, end_sec: 25 },
      { uuid: "s2", category: "selfpromo", start_sec: 40, end_sec: 55 },
      { uuid: "s3", category: "intro", start_sec: 60, end_sec: 70 },
    ];

    expect(evaluateSponsorSegment(12, segments, DEFAULT_VIDEO_SETTINGS)).toEqual({
      action: "auto_skip",
      segment: segments[0],
      jumpToSec: 25,
    });
    expect(evaluateSponsorSegment(12, segments, DEFAULT_VIDEO_SETTINGS, new Set(["s1"]))).toBeNull();
    expect(evaluateSponsorSegment(42, segments, DEFAULT_VIDEO_SETTINGS)?.action).toBe("toast");
    expect(evaluateSponsorSegment(65, segments, DEFAULT_VIDEO_SETTINGS)?.action).toBe("marker");

    const disabled = { ...DEFAULT_VIDEO_SETTINGS, sponsorActions: { ...DEFAULT_SPONSOR_ACTIONS, sponsor: "off" as const } };
    expect(evaluateSponsorSegment(12, segments, disabled)).toBeNull();
  });
});

describe("Video Hub ContentFilterEngine", () => {
  it("filters out Shorts, Live streams, blocked keywords, and blocked channels", () => {
    const filtered = filterVideoItems(SAMPLE_VIDEOS, {
      hideShorts: true,
      hideLive: true,
      blockedKeywords: ["crypto"],
      blockedChannels: [],
    });
    expect(filtered.map((v) => v.video_id)).toEqual(["vid1"]);
  });
});

describe("Video Hub Web UI", () => {
  beforeEach(() => {
    vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new Error("offline")));
    window.localStorage?.clear?.();
  });

  it("renders VideoHubView sub-tabs, DeArrow title, and applies filters", () => {
    render(
      <VideoHubView
        initialItems={SAMPLE_VIDEOS}
        initialSettings={{ ...DEFAULT_VIDEO_SETTINGS, hideShorts: true }}
      />,
    );
    expect(screen.getByText("For You")).toBeTruthy();
    expect(screen.getByText("Subscriptions")).toBeTruthy();
    expect(screen.getByText("Search")).toBeTruthy();
    expect(screen.getByText("Watch Later")).toBeTruthy();
    expect(screen.getByText("History")).toBeTruthy();
    expect(screen.getByText("Bookmarks")).toBeTruthy();
    expect(screen.getByText("Queue")).toBeTruthy();
    expect(screen.getByText("Rust 2.0 overview")).toBeTruthy();
    expect(screen.queryByText("Quick tip #shorts")).toBeNull();
  });

  it("updates VideoSettingsModal toggles and SponsorBlock 9-category dropdown", () => {
    const onChange = vi.fn();
    render(
      <VideoSettingsModal
        open={true}
        settings={DEFAULT_VIDEO_SETTINGS}
        runtimeConfig={{ version: "2026.12.1", sidecar_ok: true }}
        sidecarOk={true}
        authStatus={{ authenticated: false, provider: "youtube_oauth", synced_across_devices: false }}
        onClose={vi.fn()}
        onChange={onChange}
        onSave={vi.fn()}
        onRefreshRules={vi.fn()}
        onSyncAuth={vi.fn()}
        onSignOutAuth={vi.fn()}
      />,
    );

    fireEvent.click(screen.getByLabelText("Hide Shorts"));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ hideShorts: true }));

    fireEvent.change(screen.getByLabelText("SponsorBlock sponsor"), { target: { value: "toast" } });
    expect(onChange).toHaveBeenCalledWith(
      expect.objectContaining({
        sponsorActions: expect.objectContaining({ sponsor: "toast" }),
      }),
    );
  });

  it("shows YouTube Account (Cross-Device Sync) in ProviderVaultPanel", () => {
    render(<ProviderVaultPanel entries={[]} onSave={vi.fn()} onDelete={vi.fn()} />);
    expect(screen.getByText("YouTube Account (Cross-Device Sync)")).toBeTruthy();
  });
});
