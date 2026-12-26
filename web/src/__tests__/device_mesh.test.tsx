// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { DeviceMeshConnectPanel } from "../components/handoff/DeviceMeshConnectPanel";

vi.mock("../lib/deviceMeshApi", () => ({
  fetchMeshFleetState: vi.fn(async () => ({
    devices: [
      {
        deviceId: "tv-1",
        name: "Living TV",
        platform: "android_tv",
        online: true,
        activeActivity: {
          appId: "music_hub",
          kind: "music_audio",
          title: "Midnight City",
          playback: {
            trackId: "t1",
            title: "Midnight City",
            artist: "M83",
            isPlaying: true,
            positionMs: 30000,
            durationMs: 240000,
            volume: 0.7,
            shuffle: false,
            repeatMode: "off",
          },
        },
      },
      { deviceId: "pc-off", name: "Old PC", platform: "windows_desktop", online: false },
    ],
    clipboard: [],
    togetherRooms: [],
  })),
  sendMeshConnectCommand: vi.fn(async () => ({ handoffId: "c1", targetDeviceId: "tv-1", ok: true, message: "Paused" })),
  pullMeshHandoff: vi.fn(async () => ({ ok: true, envelope: { kind: "music_audio", title: "Midnight City" } })),
  pushMeshClipboard: vi.fn(async (text: string) => ({
    ok: true,
    item: { id: "clip-1", text, mimeType: "text/plain", sourceDeviceId: "web_pwa", updatedAtEpochMs: 1 },
  })),
  sendMeshTogetherAction: vi.fn(async () => ({
    ok: true,
    room: { roomId: "ROOM7", hostDeviceId: "web_pwa", kind: "music_audio", itemId: "t1", positionMs: 0, isPlaying: true, participants: ["web_pwa"], serverTimestampMs: 1 },
  })),
}));

describe("DeviceMeshConnectPanel", () => {
  it("renders fleet devices, sends Connect commands, pulls handoff, pushes clipboard, and creates Together room", async () => {
    const onPull = vi.fn();
    render(<DeviceMeshConnectPanel onPullEnvelope={onPull} />);

    await waitFor(() => expect(screen.getByText("Living TV")).toBeTruthy());
    expect(screen.getByText("Old PC").closest("button")?.disabled).toBe(true);
    expect(screen.getByText("Midnight City")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Pause" }));
    fireEvent.click(screen.getByRole("button", { name: /Move here/i }));
    await waitFor(() => expect(onPull).toHaveBeenCalledWith(expect.objectContaining({ title: "Midnight City" })));

    fireEvent.change(screen.getByPlaceholderText(/fleet clipboard/i), { target: { value: "hello fleet" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    fireEvent.click(screen.getByRole("button", { name: "Together" }));
    await waitFor(() => expect(screen.getByText(/Room ROOM7/)).toBeTruthy());
  });
});
