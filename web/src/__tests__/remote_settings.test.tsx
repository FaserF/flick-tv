// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { FleetDeviceSwitcherBar, RemoteDeviceSettingsPanel } from "../components/RemoteDeviceSettingsPanel";
import { applyOptimisticEntryMutation, sortDevicesForSwitcher } from "../lib/remoteSettingsApi";
import type { RemoteSettingsSchema } from "../lib/remoteSettingsTypes";

const sampleSchema: RemoteSettingsSchema = {
  schemaVersion: 1,
  deviceId: "pc-1",
  deviceName: "Notebook",
  platform: "windows_desktop",
  revision: 1,
  updatedAtEpochMs: 1700000000000,
  transport: "ha_ws",
  sections: [
    {
      id: "os",
      title: "Windows Settings",
      pillar: "os_settings",
      groups: [
        {
          id: "controls",
          title: "System Controls",
          entries: [
            { id: "mute", kind: "toggle", title: "Mute Audio", checked: false },
            {
              id: "shutdown",
              kind: "os_action",
              title: "Shut Down PC",
              destructive: true,
              requiresConfirmation: true,
            },
            {
              id: "ms_display",
              kind: "os_action",
              title: "Display Settings",
              opensOnTargetDevice: true,
            },
          ],
        },
      ],
    },
  ],
};

describe("RemoteDeviceSettingsPanel", () => {
  it("sorts local first, online second, offline last", () => {
    const sorted = sortDevicesForSwitcher([
      { deviceId: "off", name: "Alpha Offline", platform: "windows_desktop", online: false },
      { deviceId: "tv", name: "Living TV", platform: "android_tv", online: true },
      { deviceId: "web", name: "Web App", platform: "web_pwa", online: true, isLocal: true },
    ]);
    expect(sorted.map((d) => d.deviceId)).toEqual(["web", "tv", "off"]);
  });

  it("renders dimmed offline device chip", () => {
    const onSelect = vi.fn();
    render(
      <FleetDeviceSwitcherBar
        devices={[
          { deviceId: "web", name: "Web", platform: "web_pwa", online: true, isLocal: true },
          { deviceId: "off", name: "Old PC", platform: "windows_desktop", online: false },
        ]}
        selectedDeviceId="web"
        onSelectDevice={onSelect}
      />,
    );
    expect(screen.getByTestId("device-chip-off").className).toContain("opacity-45");
    expect(screen.getByText("Offline")).toBeTruthy();
  });

  it("gates destructive actions with confirmation modal and supports optimistic mutation", () => {
    const onMutate = vi.fn();
    render(<RemoteDeviceSettingsPanel schema={sampleSchema} loading={false} error={null} onMutate={onMutate} />);
    expect(screen.getByText("Opens on Notebook")).toBeTruthy();

    fireEvent.click(screen.getByLabelText("Mute Audio"));
    expect(onMutate).toHaveBeenCalledWith(expect.objectContaining({ entryId: "mute", boolValue: true }));

    onMutate.mockClear();
    fireEvent.click(screen.getByRole("button", { name: "Run" }));
    expect(onMutate).not.toHaveBeenCalled();
    fireEvent.click(screen.getByText("Confirm"));
    expect(onMutate).toHaveBeenCalledWith(expect.objectContaining({ entryId: "shutdown", confirmed: true }));

    const optimistic = applyOptimisticEntryMutation(sampleSchema, {
      requestId: "r1",
      targetDeviceId: "pc-1",
      entryId: "mute",
      kind: "toggle",
      boolValue: true,
    });
    expect(optimistic.sections[0].groups[0].entries[0].checked).toBe(true);
  });
});
