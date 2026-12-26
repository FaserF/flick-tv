// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { CreateSharedSessionModal } from "../components/sessions/CreateSharedSessionModal";
import { GuestSessionJoinView } from "../components/sessions/GuestSessionJoinView";
import { extractSharedSessionToken } from "../lib/sharedSessionApi";
import type { SharedSessionState } from "../lib/sharedSessionTypes";

const mockCreateSharedSession = vi.fn();
const mockRotateSharedSessionLink = vi.fn();
const mockEndSharedSession = vi.fn();
const mockFetchPreview = vi.fn();
const mockJoinSession = vi.fn();
const mockFetchLive = vi.fn();
const mockSearchCatalog = vi.fn();
const mockAddToQueue = vi.fn();
const mockRemoveFromQueue = vi.fn();
const mockReorderQueue = vi.fn();
const mockVoteToSkip = vi.fn();
const mockReact = vi.fn();

vi.mock("../lib/sharedSessionApi", async () => {
  const actual = await vi.importActual<typeof import("../lib/sharedSessionApi")>("../lib/sharedSessionApi");
  return {
    ...actual,
    createSharedSession: (...args: unknown[]) => mockCreateSharedSession(...args),
    rotateSharedSessionLink: (...args: unknown[]) => mockRotateSharedSessionLink(...args),
    endSharedSession: (...args: unknown[]) => mockEndSharedSession(...args),
    fetchSessionJoinPreview: (...args: unknown[]) => mockFetchPreview(...args),
    joinSharedSession: (...args: unknown[]) => mockJoinSession(...args),
    fetchLiveGuestSession: (...args: unknown[]) => mockFetchLive(...args),
    searchGuestSessionCatalog: (...args: unknown[]) => mockSearchCatalog(...args),
    guestAddToQueue: (...args: unknown[]) => mockAddToQueue(...args),
    guestRemoveFromQueue: (...args: unknown[]) => mockRemoveFromQueue(...args),
    guestReorderQueue: (...args: unknown[]) => mockReorderQueue(...args),
    guestVoteToSkip: (...args: unknown[]) => mockVoteToSkip(...args),
    guestReact: (...args: unknown[]) => mockReact(...args),
  };
});

function makeState(overrides: Partial<SharedSessionState> = {}): SharedSessionState {
  return {
    sessionId: "sess-1",
    shareToken: "tok_abc123",
    shareUrl: "https://example.invalid/s/tok_abc123",
    title: "Friday Night Jam",
    appKind: "music_hub",
    playbackMode: "host_speaker",
    queueMode: "round_robin",
    active: true,
    hostName: "Host",
    participantCount: 2,
    maxParticipants: 10,
    voteToSkipCount: 1,
    voteToSkipNeeded: 2,
    nowPlaying: {
      itemId: "np-1",
      title: "Midnight City",
      artist: "M83",
      isPlaying: true,
      positionMs: 45000,
      durationMs: 240000,
      volume: 0.7,
    },
    queue: [
      { id: "q-1", title: "Own Track", artist: "Artist A", addedByParticipantId: "guest-1", addedByName: "Alex", addedAtEpochMs: 1 },
      { id: "q-2", title: "Other Track", artist: "Artist B", addedByParticipantId: "host-1", addedByName: "Host", addedAtEpochMs: 2 },
    ],
    participants: [
      { id: "host-1", displayName: "Host", role: "host", status: "active", joinedAtEpochMs: 1, permissions: { queueView: true, queueAdd: true, queueRemoveOwn: true, queueRemoveAny: true, queueReorder: true, playbackPlayPause: true, playbackSkip: true, playbackSeek: true, volumeControl: true } },
      { id: "guest-1", displayName: "Alex", role: "guest", status: "active", isSelf: true, joinedAtEpochMs: 2, permissions: { queueView: true, queueAdd: true, queueRemoveOwn: true, queueRemoveAny: false, queueReorder: true, playbackPlayPause: false, playbackSkip: false, playbackSeek: false, volumeControl: false } },
    ],
    me: { id: "guest-1", displayName: "Alex", role: "guest", status: "active", isSelf: true, joinedAtEpochMs: 2, permissions: { queueView: true, queueAdd: true, queueRemoveOwn: true, queueRemoveAny: false, queueReorder: true, playbackPlayPause: false, playbackSkip: false, playbackSeek: false, volumeControl: false } },
    permissions: {
      queueView: true,
      queueAdd: true,
      queueRemoveOwn: true,
      queueRemoveAny: false,
      queueReorder: true,
      playbackPlayPause: false,
      playbackSkip: false,
      playbackSeek: false,
      volumeControl: false,
    },
    ...overrides,
  };
}

describe("Shared Sessions", () => {
  beforeEach(() => {
    vi.clearAllMocks();
    sessionStorage.clear();
  });

  it("extracts share tokens from /s/ and /session/ routes", () => {
    expect(extractSharedSessionToken("/s/abc_123")).toBe("abc_123");
    expect(extractSharedSessionToken("/session/xyz-99/")).toBe("xyz-99");
    expect(extractSharedSessionToken("/api/hassio_ingress/slug/s/tok1")).toBe("tok1");
    expect(extractSharedSessionToken("/settings")).toBeNull();
  });

  it("configures, creates, copies, rotates, and ends a session in CreateSharedSessionModal", async () => {
    const created = makeState();
    mockCreateSharedSession.mockResolvedValue(created);
    mockRotateSharedSessionLink.mockResolvedValue(
      makeState({ shareToken: "tok_new456", shareUrl: "https://example.invalid/s/tok_new456" }),
    );
    mockEndSharedSession.mockResolvedValue({ ok: true });
    Object.assign(navigator, { clipboard: { writeText: vi.fn().mockResolvedValue(undefined) } });

    render(<CreateSharedSessionModal open onClose={vi.fn()} />);
    fireEvent.change(screen.getByPlaceholderText(/Leave empty for open link/i), { target: { value: "1234" } });
    fireEvent.change(screen.getByDisplayValue("12"), { target: { value: "20" } });
    fireEvent.click(screen.getByLabelText("Reorder queue"));
    fireEvent.click(screen.getByRole("button", { name: "Create Session" }));

    await waitFor(() => expect(mockCreateSharedSession).toHaveBeenCalledTimes(1));
    expect(mockCreateSharedSession).toHaveBeenCalledWith(
      expect.objectContaining({
        password: "1234",
        maxParticipants: 20,
        defaultPermissions: expect.objectContaining({ queueReorder: true }),
      }),
    );

    await waitFor(() => expect(screen.getByLabelText("Share URL")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: /Copy Link/i }));
    expect(navigator.clipboard.writeText).toHaveBeenCalledWith("https://example.invalid/s/tok_abc123");

    fireEvent.click(screen.getByRole("button", { name: /Rotate Link/i }));
    await waitFor(() => expect(mockRotateSharedSessionLink).toHaveBeenCalledWith("sess-1"));
    await waitFor(() => expect((screen.getByLabelText("Share URL") as HTMLInputElement).value).toContain("tok_new456"));

    fireEvent.click(screen.getByRole("button", { name: /End Session/i }));
    await waitFor(() => expect(mockEndSharedSession).toHaveBeenCalledWith("sess-1"));
  });

  it("gates guest join by password, renders scoped Music Hub PWA UI without admin nav, and handles queue/vote/react", async () => {
    const activeState = makeState();
    mockFetchPreview.mockResolvedValue({
      shareToken: "tok_abc123",
      title: "Friday Night Jam",
      appKind: "music_hub",
      playbackMode: "host_speaker",
      queueMode: "round_robin",
      hostName: "Host",
      passwordRequired: true,
      knockToJoin: false,
      participantCount: 1,
      maxParticipants: 10,
      active: true,
    });
    mockJoinSession.mockResolvedValue({ ok: true, status: "active", guestToken: "gt-1", state: activeState });
    mockSearchCatalog.mockResolvedValue([{ id: "sr-1", title: "Sunset Lover", artist: "Petit Biscuit" }]);
    mockAddToQueue.mockResolvedValue(
      makeState({
        queue: [...activeState.queue, { id: "q-3", title: "Sunset Lover", artist: "Petit Biscuit", addedByParticipantId: "guest-1", addedByName: "Alex", addedAtEpochMs: 3 }],
      }),
    );
    mockReorderQueue.mockResolvedValue(activeState);
    mockRemoveFromQueue.mockResolvedValue(makeState({ queue: [activeState.queue[1]] }));
    mockVoteToSkip.mockResolvedValue(makeState({ voteToSkipCount: 2, voteToSkipNeeded: 2 }));
    mockReact.mockResolvedValue(activeState);

    render(<GuestSessionJoinView shareToken="tok_abc123" />);
    await waitFor(() => expect(screen.getByText("Join Friday Night Jam")).toBeTruthy());

    fireEvent.change(screen.getByPlaceholderText("Alex"), { target: { value: "Alex" } });
    fireEvent.change(screen.getByPlaceholderText(/Enter PIN or password/i), { target: { value: "1234" } });
    fireEvent.click(screen.getByRole("button", { name: "Join Session" }));

    await waitFor(() => expect(screen.getByText("Midnight City")).toBeTruthy());
    // Strictly scoped: NO Hub navigation links
    expect(screen.queryByText("Settings")).toBeNull();
    expect(screen.queryByText("Devices")).toBeNull();
    expect(screen.queryByText("Admin")).toBeNull();
    expect(screen.queryByText("Integrations")).toBeNull();
    expect(screen.queryByText("Account")).toBeNull();

    // Permission-aware queue delete: own track deletable, host track not
    expect(screen.getByRole("button", { name: "Remove Own Track" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Remove Other Track" })).toBeNull();
    expect(screen.getByRole("button", { name: "Move down Own Track" })).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Move down Own Track" }));
    await waitFor(() => expect(mockReorderQueue).toHaveBeenCalledWith("tok_abc123", "q-1", "down", "gt-1"));

    fireEvent.change(screen.getByPlaceholderText(/Search tracks to add/i), { target: { value: "sunset" } });
    fireEvent.click(screen.getByRole("button", { name: "Search" }));
    await waitFor(() => expect(screen.getByText("Sunset Lover")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Add Sunset Lover" }));
    await waitFor(() => expect(mockAddToQueue).toHaveBeenCalledTimes(1));

    fireEvent.click(screen.getByRole("button", { name: /Vote to Skip/i }));
    await waitFor(() => expect(screen.getByText("2 / 2")).toBeTruthy());

    fireEvent.click(screen.getByRole("button", { name: "React 🔥" }));
    await waitFor(() => expect(mockReact).toHaveBeenCalledWith("tok_abc123", "🔥", "gt-1"));
  });

  it("shows expired state when session is ended or expired", async () => {
    mockFetchPreview.mockResolvedValue({
      shareToken: "tok_old",
      title: "Old Jam",
      appKind: "music_hub",
      playbackMode: "host_speaker",
      queueMode: "fifo",
      passwordRequired: false,
      knockToJoin: false,
      participantCount: 0,
      maxParticipants: 10,
      active: false,
      expired: true,
    });
    render(<GuestSessionJoinView shareToken="tok_old" />);
    await waitFor(() => expect(screen.getByText(/Session Ended or Expired/i)).toBeTruthy());
  });
});
