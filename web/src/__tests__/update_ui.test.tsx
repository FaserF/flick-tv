import { describe, expect, it, vi } from "vitest";
import { render, screen, fireEvent, waitFor } from "@testing-library/react";
import { UpdateChangelogSheet } from "../components/UpdateChangelogSheet";
import { UpdatesHubPanel } from "../components/UpdatesHubPanel";

vi.mock("../lib/ecosystemApi", () => ({
  fetchManagedUpdateItems: vi.fn().mockResolvedValue({
    items: [
      {
        id: "launcher",
        provider_id: "update-source-launcher-ota",
        category: "system_play",
        title: "SmartHome Launcher",
        installed_version: "1.0.0",
        latest_version: "1.2.0",
        has_update: true,
        phase: "AVAILABLE",
        supports_release_notes: true,
        supports_skip: true,
      },
    ],
  }),
  fetchUpdateSettings: vi.fn().mockResolvedValue({
    settings: {
      channel: "stable",
      check_interval_hours: 24,
      auto_update_policy: "check_notify",
      silent_install: true,
      notify_mode: "os_and_badge",
      defer_during_playback: true,
      custom_repo: "",
      skipped_version: "",
      snoozed_until: 0,
    },
  }),
  saveUpdateSettings: vi.fn().mockResolvedValue({
    ok: true,
    settings: {
      channel: "dev",
      check_interval_hours: 4,
      auto_update_policy: "check_notify",
      silent_install: true,
      notify_mode: "os_and_badge",
      defer_during_playback: true,
      custom_repo: "",
      skipped_version: "",
      snoozed_until: 0,
    },
  }),
  fetchAggregatedChangelog: vi.fn().mockResolvedValue({ entries: [], categories: {}, markdown: "" }),
  fetchUpdateItemReleaseNotes: vi.fn().mockResolvedValue({ release_notes: "" }),
  installManagedUpdateItem: vi.fn(),
  skipManagedUpdateItem: vi.fn(),
  clearSkipUpdateItem: vi.fn(),
  refreshManagedUpdateItem: vi.fn(),
  triggerUpdateEngineCheck: vi.fn(),
}));

describe("UpdateChangelogSheet", () => {
  it("renders categorized sections and metadata pills", () => {
    render(
      <UpdateChangelogSheet
        releaseDate="2026-12-26"
        sha256="abcdef0123456789"
        aggregated={{
          entries: [],
          categories: {
            highlights: ["OS-style updater"],
            fixes: ["Fixed check cadence"],
          },
          markdown: "",
        }}
      />,
    );
    expect(screen.getByText("2026-12-26")).toBeTruthy();
    expect(screen.getByText(/SHA-256 abcdef012345/)).toBeTruthy();
    expect(screen.getByText("OS-style updater")).toBeTruthy();
    expect(screen.getByText("Fixed check cadence")).toBeTruthy();
  });
});

describe("UpdatesHubPanel", () => {
  it("shows channel/interval controls and saves channel changes", async () => {
    render(<UpdatesHubPanel />);
    const channelSelect = await screen.findByLabelText("Update channel");
    fireEvent.change(channelSelect, { target: { value: "dev" } });
    await waitFor(() => {
      expect(screen.getByText(/Saved: dev · 4h/)).toBeTruthy();
    });
  });
});
