import { describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import { ALL_JARVIS_MINI_APPS, SuiteAppsView } from "../components/miniapps/SuiteAppsView";
import { WebPhoneLinkPanel } from "../components/phonelink/WebPhoneLinkPanel";
import { WebLiveTvEpg } from "../components/media/WebLiveTvEpg";

vi.stubGlobal(
  "fetch",
  vi.fn(() => Promise.resolve({ ok: true, json: () => Promise.resolve({ ok: true, devices: [], notifications: [], sms: [], calls: [], photos: [], channels: [] }) })),
);

describe("Jarvis parity Web surfaces", () => {
  it("exposes all 14 former Jarvis mini-apps plus OmniDesk", () => {
    expect(ALL_JARVIS_MINI_APPS.length).toBeGreaterThanOrEqual(15);
    render(<SuiteAppsView />);
    expect(screen.getByText("Wealth & Finance")).toBeTruthy();
    expect(screen.getByText("GameSeerr")).toBeTruthy();
    expect(screen.getByText("Shop Studio")).toBeTruthy();
    expect(screen.getByText("Remote & Phone Link")).toBeTruthy();
    expect(screen.getByText("OmniDesk")).toBeTruthy();
  });

  it("renders Phone Link panel with SMS, Notifications, Photos, Files and Live Screen tabs", () => {
    render(<WebPhoneLinkPanel />);
    expect(screen.getByText("Phone Link & Remote Screen")).toBeTruthy();
    expect(screen.getByRole("button", { name: "SMS & Calls" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Notifications" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Photos" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Files" })).toBeTruthy();
    expect(screen.getByRole("button", { name: "Live Screen" })).toBeTruthy();
  });

  it("renders Live TV 2D EPG panel", () => {
    render(<WebLiveTvEpg />);
    expect(screen.getByText("Live TV & 2D EPG (Jellyfin / Emby)")).toBeTruthy();
  });
});
