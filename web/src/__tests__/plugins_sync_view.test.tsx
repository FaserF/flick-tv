import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { PluginsSyncView } from "../components/PluginsSyncView";
import { PwaAppsPanel } from "../components/PwaAppsPanel";
import { I18nProvider } from "../i18n";
import type { PwaAppEntry } from "../lib/pwaAppsApi";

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

  it("supports Mini-OS v2 category filters, Core OS lock, platform graying, and soft-uninstall/reinstall", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/v1/launcher/plugins/sync") && (!init?.method || init.method === "GET")) {
        return new Response(
          JSON.stringify({
            synced: true,
            last_synced_at: "2026-12-26T00:00:00Z",
            tombstones: [],
            plugins: [
              {
                id: "app-store",
                name: "Native App Store",
                version: "1.0.0",
                kind: "virtual_app",
                category: "builtin",
                enabled: true,
                installed: true,
                core_protected: true,
                removable: false,
                platforms: ["android_tv", "android_phone", "windows", "web"],
                facets: ["virtual_app"],
              },
              {
                id: "omnidesk-peripherals",
                name: "OmniDesk & Peripherals",
                version: "1.0.0",
                kind: "system_feature",
                category: "builtin",
                enabled: true,
                installed: true,
                core_protected: false,
                removable: true,
                platforms: ["windows"],
                facets: ["connector_interface"],
              },
              {
                id: "pwa-apps",
                name: "Web Apps (Generic PWA Host)",
                version: "1.0.0",
                kind: "system_feature",
                category: "builtin",
                enabled: true,
                installed: true,
                core_protected: false,
                removable: true,
                platforms: ["android_tv", "android_phone", "windows", "web"],
                facets: ["virtual_app"],
              },
            ],
            pwa_apps: [],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/extensions")) {
        return new Response(JSON.stringify({ extensions: [] }), { status: 200 });
      }
      return new Response(JSON.stringify({ synced: true, tombstones: [], plugins: [], pwa_apps: [] }), { status: 200 });
    });

    render(
      <I18nProvider>
        <PluginsSyncView />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("Native App Store")).toBeTruthy());
    expect(screen.getByText("Core OS")).toBeTruthy();

    const omniCard = document.querySelector('[data-plugin-id="omnidesk-peripherals"]');
    expect(omniCard?.getAttribute("data-web-supported")).toBe("false");
    expect(screen.getByText("Not available on Web")).toBeTruthy();

    // Filter to Interfaces -> shows OmniDesk only
    fireEvent.click(screen.getByRole("button", { name: "Interfaces" }));
    expect(screen.getByText("OmniDesk & Peripherals")).toBeTruthy();
    expect(screen.queryByText("Native App Store")).toBeNull();

    // Filter to Virtual Apps -> shows App Store & Web Apps
    fireEvent.click(screen.getByRole("button", { name: "Virtual Apps" }));
    expect(screen.getByText("Native App Store")).toBeTruthy();
    expect(screen.getByText("Web Apps (Generic PWA Host)")).toBeTruthy();

    // Soft-uninstall Web Apps -> shows Reinstall and gates PwaAppsPanel
    const uninstallBtns = screen.getAllByRole("button", { name: "Uninstall" });
    expect(uninstallBtns).toHaveLength(1); // app-store has no Uninstall button!
    fireEvent.click(uninstallBtns[0]);

    await waitFor(() => expect(screen.getByText("Uninstalled (settings preserved for quick reinstall).")).toBeTruthy());
    expect(screen.getByText("The Web Apps plugin is uninstalled. Reinstall it to manage pinned PWAs.")).toBeTruthy();

    fireEvent.click(screen.getAllByRole("button", { name: "Reinstall" })[0]);
    await waitFor(() => expect(screen.getByText("Reinstalled and active.")).toBeTruthy());
  });

  it("manages generic PWAs in PwaAppsPanel with URL validation, launch modal, remove, and gating", () => {
    let apps: PwaAppEntry[] = [];
    const onAppsChange = vi.fn((next: PwaAppEntry[]) => {
      apps = next;
    });

    const { rerender } = render(
      <I18nProvider>
        <PwaAppsPanel active={false} installed={true} apps={apps} onAppsChange={onAppsChange} onEnableOrReinstall={vi.fn()} />
      </I18nProvider>,
    );
    expect(screen.getByText("The Web Apps plugin is disabled. Enable it to launch or manage pinned PWAs.")).toBeTruthy();

    rerender(
      <I18nProvider>
        <PwaAppsPanel active={true} installed={true} apps={apps} onAppsChange={onAppsChange} />
      </I18nProvider>,
    );

    // Reject invalid URL
    fireEvent.change(screen.getByLabelText("https://your-server.example"), { target: { value: "ftp://bad.example" } });
    fireEvent.click(screen.getByRole("button", { name: "Add App" }));
    expect(screen.getByText("Enter a valid http:// or https:// URL.")).toBeTruthy();

    // Select template and add valid URL
    fireEvent.click(screen.getByRole("button", { name: /Home Assistant/i }));
    fireEvent.change(screen.getByLabelText("https://your-server.example"), { target: { value: "https://ha.example.invalid" } });
    fireEvent.click(screen.getByRole("button", { name: "Add App" }));
    expect(onAppsChange).toHaveBeenCalledTimes(1);
    expect(apps[0]?.name).toBe("Home Assistant");

    // Re-render with added app, launch modal, close, then remove
    rerender(
      <I18nProvider>
        <PwaAppsPanel active={true} installed={true} apps={apps} onAppsChange={onAppsChange} />
      </I18nProvider>,
    );
    expect(screen.getByText("https://ha.example.invalid")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Open" }));
    expect(screen.getByRole("dialog", { name: "Home Assistant" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Remove app" }));
    expect(apps[0]?.deleted).toBe(true);
  });

  it("renders v2 opt-in and platform capability badges with companion requirement hint", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/v1/launcher/plugins/sync") && (!init?.method || init.method === "GET")) {
        return new Response(
          JSON.stringify({
            synced: true,
            last_synced_at: "2026-12-26T00:00:00Z",
            tombstones: [],
            plugins: [
              {
                id: "switchcraft",
                name: "SwitchCraft",
                version: "2.0.0",
                enabled: false,
                installed: true,
                kind: "virtual_app",
                category: "builtin",
                availability: "opt_in",
                platforms: ["windows", "web"],
                platform_capabilities: { windows: "native", web: "remote_relay" },
              },
              {
                id: "local-usb",
                name: "Local USB Tool",
                version: "1.0.0",
                enabled: true,
                installed: true,
                category: "builtin",
                platforms: ["windows", "web"],
                platform_capabilities: { windows: "native", web: "unsupported" },
                companion_requirements: ["Windows Desktop app"],
              },
            ],
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ extensions: [] }), { status: 200 });
    });

    const onOpenSwitchCraft = vi.fn();
    render(
      <I18nProvider>
        <PluginsSyncView onOpenSwitchCraft={onOpenSwitchCraft} />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("SwitchCraft")).toBeTruthy());
    expect(screen.getByText("Opt-in")).toBeTruthy();
    expect(screen.getByText("Remote Relay")).toBeTruthy();
    expect(screen.getByText("Unsupported")).toBeTruthy();
    expect(screen.getByText("Requires: Windows Desktop app")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Open SwitchCraft" }));
    expect(onOpenSwitchCraft).toHaveBeenCalledTimes(1);
  });
});
