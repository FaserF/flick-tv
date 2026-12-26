import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SwitchCraftView } from "../components/switchcraft/SwitchCraftView";
import { I18nProvider } from "../i18n";

describe("SwitchCraftView", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("shows opt-in banner when disabled and triggers enable callback", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ enabled: true }), { status: 200 }),
    );
    const onEnable = vi.fn();

    render(
      <I18nProvider>
        <SwitchCraftView optInDisabled={true} onEnablePlugin={onEnable} />
      </I18nProvider>,
    );

    expect(screen.getByText("SwitchCraft is opt-in")).toBeTruthy();
    expect(screen.getByText("Opt-in")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Enable SwitchCraft" }));
    await waitFor(() => expect(onEnable).toHaveBeenCalledTimes(1));
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/extensions/switchcraft/toggle?enabled=true"),
      expect.objectContaining({ method: "POST" }),
    );
  });

  it("uploads installer in AnalyzerTab and previews PS/PSADT/WSB scripts in PackagingWizardTab", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/agent-status")) {
        return new Response(JSON.stringify({ online: false }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/analyze")) {
        return new Response(
          JSON.stringify({
            filename: "DemoApp-1.2.3.msi",
            sha256: "deadbeef1234567890",
            engine: "MSI",
            product_name: "DemoApp",
            version: "1.2.3",
            silent_install: "/qn /norestart",
            msi_product_code: "{1234-5678}",
            osv_status: "clean",
            osv_vulns: 0,
            vt_status: "clean",
            vt_detections: 0,
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/package/script")) {
        return new Response(
          JSON.stringify({
            format: "psadt_v4",
            filename: "Invoke-AppDeployToolkit.ps1",
            content: "Start-ADTMsiProcess -Action Install -FilePath 'DemoApp-1.2.3.msi'",
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({}), { status: 200 });
    });

    render(
      <I18nProvider>
        <SwitchCraftView />
      </I18nProvider>,
    );

    const fileInput = screen.getByLabelText("Select installer");
    const file = new File(["binary"], "DemoApp-1.2.3.msi", { type: "application/octet-stream" });
    fireEvent.change(fileInput, { target: { files: [file] } });

    await waitFor(() => expect(screen.getByText("deadbeef1234567890")).toBeTruthy());
    expect(screen.getByText("MSI")).toBeTruthy();
    expect(screen.getByText("OSV: clean (0)")).toBeTruthy();

    fireEvent.click(screen.getByRole("tab", { name: "Packaging Wizard" }));
    fireEvent.click(screen.getByRole("button", { name: "PSADT v4" }));
    fireEvent.click(screen.getByRole("button", { name: "Preview Script" }));

    await waitFor(() =>
      expect(screen.getByText(/Start-ADTMsiProcess/)).toBeTruthy(),
    );
    expect(screen.getByText("Invoke-AppDeployToolkit.ps1")).toBeTruthy();
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/switchcraft/package/script"),
      expect.objectContaining({ method: "POST" }),
    );
  });

  it("grays out WindowsLocalToolsTab when agent offline and calls relay when online", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/agent-status")) {
        return new Response(JSON.stringify({ online: false }), { status: 200 });
      }
      return new Response(JSON.stringify({}), { status: 200 });
    });

    const { unmount } = render(
      <I18nProvider>
        <SwitchCraftView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("tab", { name: "Windows Local Tools" }));
    await waitFor(() =>
      expect(screen.getByText("Requires paired Windows Desktop app")).toBeTruthy(),
    );
    const offlineCard = document.querySelector('[data-relay-tool="registry_detection"]');
    expect(offlineCard?.getAttribute("data-relay-disabled")).toBe("true");
    unmount();

    fetchMock.mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/agent-status")) {
        return new Response(JSON.stringify({ online: true, agent_name: "Desktop-01" }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/windows-relay/registry_detection")) {
        return new Response(JSON.stringify({ ok: true, action: "registry_detection", output: "FOUND HKLM\\Demo" }), {
          status: 200,
        });
      }
      return new Response(JSON.stringify({}), { status: 200 });
    });

    render(
      <I18nProvider>
        <SwitchCraftView />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("Windows Agent: Desktop-01")).toBeTruthy());
    fireEvent.click(screen.getByRole("tab", { name: "Windows Local Tools" }));
    const onlineCard = document.querySelector('[data-relay-tool="registry_detection"]');
    expect(onlineCard?.getAttribute("data-relay-disabled")).toBe("false");

    const runButtons = screen.getAllByRole("button", { name: "Run" });
    fireEvent.click(runButtons[0]);
    await waitFor(() => expect(screen.getByText("FOUND HKLM\\Demo")).toBeTruthy());
  });
});
