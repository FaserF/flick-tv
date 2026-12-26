import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { GlobalShortcutsModal } from "../components/pwa/GlobalShortcutsModal";
import { PermissionsCapabilitiesPanel } from "../components/pwa/PermissionsCapabilitiesPanel";
import { PwaStatusBanners } from "../components/pwa/PwaStatusBanners";
import type { PwaRuntimeState } from "../lib/usePwaRuntime";

const baseRuntime: PwaRuntimeState = {
  needRefresh: true,
  offlineReady: false,
  isOnline: false,
  secondsToRetry: 12,
  queuedCount: 2,
  flushingQueue: false,
  perfMode: "intelligent",
  lowPerfActive: false,
  wco: { visible: false, titlebarRect: null },
  incomingShare: null,
  launchedFiles: [],
  applyUpdate: vi.fn(async () => undefined),
  dismissUpdate: vi.fn(),
  dismissOfflineReady: vi.fn(),
  flushQueue: vi.fn(async () => undefined),
  setPerfMode: vi.fn(),
  clearIncomingShare: vi.fn(),
  clearLaunchedFiles: vi.fn(),
};

describe("PWA runtime & CUSM parity components", () => {
  it("renders SW update and offline countdown banners", () => {
    render(<PwaStatusBanners runtime={baseRuntime} />);
    expect(screen.getByText(/new version of Smart Home Launcher/i)).toBeTruthy();
    expect(screen.getByText(/retrying backend in 12s/i)).toBeTruthy();
    expect(screen.getByText(/2 queued/i)).toBeTruthy();
  });

  it("renders PermissionsCapabilitiesPanel with diagnostics cards", async () => {
    render(<PermissionsCapabilitiesPanel />);
    expect(screen.getByText(/Permissions & Native PWA Capabilities/i)).toBeTruthy();
    expect(screen.getByText(/Service Workers/i)).toBeTruthy();
    expect(screen.getByText(/Passkey \/ Biometrics/i)).toBeTruthy();
  });

  it("renders GlobalShortcutsModal with grouped shortcuts", () => {
    render(<GlobalShortcutsModal open={true} onClose={vi.fn()} />);
    expect(screen.getByRole("dialog", { name: /Keyboard Shortcuts/i })).toBeTruthy();
    expect(screen.getByText(/Command Palette/i)).toBeTruthy();
    expect(screen.getByText(/Picture-in-Picture/i)).toBeTruthy();
  });
});
