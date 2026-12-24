import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { MediaView } from "../components/MediaView";
import { I18nProvider } from "../i18n";

describe("MediaView", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("controls playback, shows cast devices, creates a Together room, and links to PluginsSyncView", async () => {
    const onOpenPlugins = vi.fn();
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/v1/playback/state")) {
        return new Response(
          JSON.stringify({ is_playing: false, title: "Midnight City", artist: "M83", position_ms: 12000, duration_ms: 240000, volume: 0.6 }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/cast/devices")) {
        return new Response(
          JSON.stringify({ devices: [{ id: "cc_1", name: "Living Room Speaker", kind: "chromecast" }] }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/together/rooms") && (!init?.method || init.method === "GET")) {
        return new Response(JSON.stringify({ rooms: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/together/rooms") && init?.method === "POST") {
        return new Response(JSON.stringify({ ok: true, room: { room_id: "ROOM42", name: "Friday Mix", participant_count: 1 } }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(
      <I18nProvider>
        <MediaView onOpenPlugins={onOpenPlugins} />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("Midnight City")).toBeTruthy());
    expect(screen.getByText("Living Room Speaker")).toBeTruthy();

    fireEvent.click(screen.getByLabelText("Play"));
    expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/api/v1/playback/command"), expect.any(Object));

    fireEvent.change(screen.getByPlaceholderText("Room name…"), { target: { value: "Friday Mix" } });
    fireEvent.click(screen.getByText("Create Room"));
    await waitFor(() => expect(screen.getByText(/Friday Mix \(ROOM42\)/)).toBeTruthy());

    fireEvent.click(screen.getByText("Manage Plugins & Audio Sync"));
    expect(onOpenPlugins).toHaveBeenCalledTimes(1);
  });
});
