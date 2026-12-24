import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { SettingsView } from "../components/SettingsView";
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

describe("SettingsView", () => {
  beforeEach(() => {
    vi.stubGlobal("localStorage", createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("toggles runtime feature flags, switches theme, and triggers plugin sync", async () => {
    const onFeatureChange = vi.fn();
    const onOpenPlugins = vi.fn();
    vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ synced: true, last_synced_at: "2026-12-24T08:00:00Z", tombstones: [], plugins: [] }), { status: 200 }),
    );

    render(
      <I18nProvider>
        <SettingsView
          health={{ status: "ok", service: "hub", features: { finance: false, media: true }, upstreams: {} }}
          onFeatureChange={onFeatureChange}
          onOpenPlugins={onOpenPlugins}
        />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByText("Light"));
    expect(document.documentElement.dataset.theme).toBe("light");

    fireEvent.click(screen.getByRole("switch", { name: "Finance & Portfolio" }));
    expect(onFeatureChange).toHaveBeenCalledWith("finance", true);

    fireEvent.click(screen.getByText("Sync Now"));
    await waitFor(() => expect(screen.getByText("Synced with Launcher Login")).toBeTruthy());

    fireEvent.click(screen.getByText("Open Plugin Manager"));
    expect(onOpenPlugins).toHaveBeenCalledTimes(1);
  });
});
