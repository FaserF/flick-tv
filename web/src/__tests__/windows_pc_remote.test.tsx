// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { WindowsPcRemoteCard } from "../components/remote/WindowsPcRemoteCard";

describe("WindowsPcRemoteCard", () => {
  it("renders status, live vitals, 3-tier policy badge, and triggers quick action callbacks", async () => {
    const onScreenshot = vi.fn();
    const onLock = vi.fn();
    const onMute = vi.fn();
    const onSendToast = vi.fn();
    const onOpenPanel = vi.fn();
    const onRefresh = vi.fn();

    render(
      <WindowsPcRemoteCard
        hostId="win-workstation"
        hostName="Studio PC"
        status={{ online: true, version: "8.7.0", native_ha_connected: true }}
        vitals={{
          ram_percent: 48.6,
          battery_percent: 82,
          ac_online: true,
          active_window_title: "Smart Home Launcher",
        }}
        policyTier="TIER_1_INTERACTIVE"
        policyMode="PAIRED_TOKEN"
        onScreenshot={onScreenshot}
        onLock={onLock}
        onMute={onMute}
        onSendToast={onSendToast}
        onOpenPanel={onOpenPanel}
        onRefresh={onRefresh}
      />,
    );

    expect(screen.getByText("Studio PC")).toBeTruthy();
    expect(screen.getByText("Online")).toBeTruthy();
    expect(screen.getByTestId("windows-pc-ram").textContent).toBe("49%");
    expect(screen.getByTestId("windows-pc-power").textContent).toBe("82% · AC");
    expect(screen.getByTestId("windows-pc-window").textContent).toBe("Smart Home Launcher");
    expect(screen.getByTestId("windows-pc-policy-badge").textContent).toContain("Tier 1 · Interactive");
    expect(screen.getByTestId("windows-pc-policy-badge").textContent).toContain("PAIRED_TOKEN");
    expect(screen.queryByTestId("windows-pc-approval-banner")).toBeNull();

    fireEvent.click(screen.getByLabelText("Capture screenshot"));
    fireEvent.click(screen.getByLabelText("Lock Windows PC"));
    fireEvent.click(screen.getByLabelText("Mute Windows PC"));
    fireEvent.click(screen.getByLabelText("Open Touchpad panel"));
    fireEvent.click(screen.getByLabelText("Open Shell panel"));
    fireEvent.click(screen.getByLabelText("Refresh Windows PC status"));

    expect(onScreenshot).toHaveBeenCalledTimes(1);
    expect(onLock).toHaveBeenCalledTimes(1);
    expect(onMute).toHaveBeenCalledTimes(1);
    expect(onOpenPanel).toHaveBeenNthCalledWith(1, "touchpad");
    expect(onOpenPanel).toHaveBeenNthCalledWith(2, "shell");
    expect(onRefresh).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByLabelText("Send Toast"));
    fireEvent.change(screen.getByLabelText("Toast message"), { target: { value: "Dinner is ready" } });
    fireEvent.click(screen.getByLabelText("Submit toast notification"));

    await waitFor(() =>
      expect(onSendToast).toHaveBeenCalledWith("Dinner is ready", "Smart Home Launcher"),
    );
  });

  it("displays Tier 2 approval-required banner when approvalRequired is true", () => {
    render(
      <WindowsPcRemoteCard
        hostId="win-gaming"
        status={{ online: true }}
        policyTier="TIER_2_PRIVILEGED"
        policyMode="TELEGRAM_APPROVAL"
        approvalRequired
        approvalMessage="Telegram approval needed before executing shell command."
      />,
    );

    const banner = screen.getByTestId("windows-pc-approval-banner");
    expect(banner.getAttribute("role")).toBe("alert");
    expect(banner.textContent).toContain("Approval Required (TELEGRAM_APPROVAL)");
    expect(banner.textContent).toContain("Telegram approval needed before executing shell command.");
    expect(screen.getByTestId("windows-pc-policy-badge").textContent).toContain("Tier 2 · Privileged");
  });

  it("disables remote action buttons when the Windows PC is offline", () => {
    render(
      <WindowsPcRemoteCard
        hostId="win-offline"
        status={{ online: false }}
        policyTier="TIER_0_READ"
        policyMode="LOCAL_PROMPT"
      />,
    );

    expect(screen.getByText("Offline")).toBeTruthy();
    expect((screen.getByLabelText("Capture screenshot") as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByLabelText("Lock Windows PC") as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByLabelText("Open Shell panel") as HTMLButtonElement).disabled).toBe(true);
  });
});
