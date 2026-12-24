import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PluginsSyncView } from "../components/PluginsSyncView";
import { I18nProvider } from "../i18n";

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

describe("PluginsSyncView", () => {
  beforeEach(() => {
    vi.stubGlobal("localStorage", createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("displays synced plugins, upgrades, toggles, and writes tombstone on uninstall", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/v1/launcher/plugins/sync") && (!init?.method || init.method === "GET")) {
        return new Response(
          JSON.stringify({
            synced: true,
            last_synced_at: "2026-12-24T08:00:00Z",
            tombstones: [],
            plugins: [
              {
                id: "audio-lossless",
                name: "Lossless Audio",
                version: "1.0.0",
                enabled: true,
                category: "audio",
                pending_update: { version: "1.1.0" },
              },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/extensions") && (!init?.method || init.method === "GET")) {
        return new Response(JSON.stringify({ extensions: [] }), { status: 200 });
      }
      if (url.includes("/approve-update")) {
        return new Response(JSON.stringify({ id: "audio-lossless", version: "1.1.0" }), { status: 200 });
      }
      return new Response(JSON.stringify({ synced: true, tombstones: ["audio-lossless"], plugins: [] }), { status: 200 });
    });

    render(
      <I18nProvider>
        <PluginsSyncView />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("Lossless Audio")).toBeTruthy());
    expect(screen.getByText("Synced with Launcher Login")).toBeTruthy();

    fireEvent.click(screen.getByText("Upgrade to v1.1.0"));
    await waitFor(() => expect(screen.getByText("v1.1.0")).toBeTruthy());

    fireEvent.click(screen.getByText("Uninstall"));
    await waitFor(() => expect(screen.getByText("Uninstalled and tombstone queued for Launcher sync.")).toBeTruthy());
    expect(JSON.parse(localStorage.getItem("smarthome_plugin_tombstones") ?? "[]")).toContain("audio-lossless");
    expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/api/v1/launcher/plugins/sync"), expect.objectContaining({ method: "POST" }));
  });
});
