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

  it("uploads installer with OSV/VT flags, previews PSADT v4, and builds .intunewin", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/windows-agent/status")) {
        return new Response(JSON.stringify({ windows_agent_online: false, agents: [] }), { status: 200 });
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
            osv_status: "clean",
            osv_vulns: 0,
            vt_status: "clean",
            vt_detections: 0,
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/generate/psadt")) {
        return new Response(
          JSON.stringify({
            ok: true,
            filename: "Invoke-AppDeployToolkit.ps1",
            content: "Start-ADTMsiProcess -Action Install -FilePath 'DemoApp-1.2.3.msi'",
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/intunewin")) {
        return new Response(
          JSON.stringify({
            ok: true,
            artifact_id: "art-1",
            filename: "DemoApp.intunewin",
            download_url: "/api/v1/switchcraft/artifacts/art-1",
            detection_xml: "<ApplicationInfo />",
            size_bytes: 2048,
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ ok: true, items: [] }), { status: 200 });
    });

    render(
      <I18nProvider>
        <SwitchCraftView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByLabelText("VirusTotal Hash Check"));
    fireEvent.click(screen.getByLabelText("OSV Vulnerability Check"));
    fireEvent.change(screen.getByPlaceholderText(/OSV packages/), {
      target: { value: "openssl@3.0.12" },
    });

    const fileInput = screen.getByLabelText("Select installer");
    const file = new File(["binary"], "DemoApp-1.2.3.msi", { type: "application/octet-stream" });
    fireEvent.change(fileInput, { target: { files: [file] } });

    await waitFor(() => expect(screen.getByText("deadbeef1234567890")).toBeTruthy());
    expect(screen.getByText("MSI")).toBeTruthy();
    expect(screen.getByText("OSV: clean (0)")).toBeTruthy();

    const analyzeCall = fetchMock.mock.calls.find(([u]) => String(u).includes("/api/v1/switchcraft/analyze"));
    const analyzeBody = analyzeCall?.[1]?.body as FormData;
    expect(analyzeBody.get("check_vt")).toBe("true");
    expect(analyzeBody.get("osv_packages")).toBe(JSON.stringify([{ name: "openssl", version: "3.0.12" }]));

    fireEvent.click(screen.getByRole("tab", { name: "Packaging Wizard" }));
    fireEvent.click(screen.getByRole("button", { name: "PSADT v4" }));
    fireEvent.change(screen.getByPlaceholderText("Contoso"), { target: { value: "AcmeCorp" } });
    fireEvent.click(screen.getByRole("button", { name: "Preview Script" }));

    await waitFor(() => expect(screen.getByText(/Start-ADTMsiProcess/)).toBeTruthy());
    const psadtCall = fetchMock.mock.calls.find(([u]) => String(u).includes("/api/v1/switchcraft/generate/psadt"));
    expect(JSON.parse(String(psadtCall?.[1]?.body))).toMatchObject({
      app_vendor: "AcmeCorp",
      app_arch: "x64",
    });

    const iwInput = screen.getByLabelText("Select installer for .intunewin");
    fireEvent.change(iwInput, { target: { files: [file] } });
    fireEvent.click(screen.getByRole("button", { name: "Build .intunewin" }));
    await waitFor(() => expect(screen.getByText("DemoApp.intunewin")).toBeTruthy());
    expect(screen.getByText("<ApplicationInfo />")).toBeTruthy();
  });

  it("handles Intune/Entra/Exchange, Winget detail modal, Stacks/Library/Community DB safely", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/windows-agent/status")) {
        return new Response(JSON.stringify({ windows_agent_online: false, agents: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/intune/apps")) {
        return new Response(JSON.stringify({ apps: [{ id: "a1", display_name: "7-Zip" }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/intune/scripts")) {
        return new Response(JSON.stringify({ scripts: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/entra/groups/g1/members")) {
        return new Response(JSON.stringify({ members: [{ id: "u1", display_name: "Alice" }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/entra/groups")) {
        return new Response(JSON.stringify({ groups: [{ id: "g1", display_name: "Pilot Users", member_count: 1 }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/exchange/mailflow")) {
        return new Response(JSON.stringify({ ok: true, action: "traffic_stats", sent: 42 }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/winget/search")) {
        return new Response(
          JSON.stringify({ packages: [{ package_identifier: "7zip.7zip", name: "7-Zip", latest_version: "24.09" }] }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/winget/package/7zip.7zip")) {
        return new Response(
          JSON.stringify({ package_identifier: "7zip.7zip", name: "7-Zip", latest_version: "24.09", publisher: "Igor Pavlov" }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/stacks")) {
        return new Response(JSON.stringify({ ok: true, items: [{ id: "s1", name: "Dev Stack" }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/library")) {
        return new Response(JSON.stringify({ ok: true, items: [{ id: "l1", name: "Notepad++", silent_install: "/S" }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/history")) {
        return new Response(JSON.stringify({ ok: true, items: [{ id: "h1", file_name: "setup.exe", installer_type: "NSIS", created_at: 1700000000000 }] }), { status: 200 });
      }
      if (url.includes("/api/v1/switchcraft/community-switches")) {
        return new Response(JSON.stringify({ items: [{ name: "7-Zip", installer_type: "EXE", silent_install: "/S" }] }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(
      <I18nProvider>
        <SwitchCraftView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("tab", { name: "Intune & Exchange" }));
    await waitFor(() => expect(screen.getByText("7-Zip")).toBeTruthy());
    fireEvent.click(screen.getByText("Pilot Users"));
    await waitFor(() => expect(screen.getByText("Alice")).toBeTruthy());
    fireEvent.change(screen.getByRole("combobox"), { target: { value: "traffic_stats" } });
    fireEvent.click(screen.getByRole("button", { name: "Run Exchange Action" }));
    await waitFor(() => expect(screen.getByText(/"sent": 42/)).toBeTruthy());
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/switchcraft/exchange/mailflow"),
      expect.objectContaining({ method: "POST", body: expect.stringContaining('"action":"traffic_stats"') }),
    );

    fireEvent.click(screen.getByRole("tab", { name: "Winget" }));
    fireEvent.change(screen.getByPlaceholderText("Search Winget packages…"), { target: { value: "7zip" } });
    fireEvent.click(screen.getByRole("button", { name: "Search" }));
    await waitFor(() => expect(screen.getByText("7zip.7zip")).toBeTruthy());
    fireEvent.click(screen.getByLabelText("Details for 7zip.7zip"));
    await waitFor(() => expect(screen.getByText("Igor Pavlov")).toBeTruthy());
    fireEvent.click(screen.getByLabelText("Close"));

    fireEvent.click(screen.getByRole("tab", { name: "Stacks & History" }));
    await waitFor(() => expect(screen.getByText("Dev Stack")).toBeTruthy());
    expect(screen.getByText("Notepad++")).toBeTruthy();
    expect(screen.getByText("setup.exe")).toBeTruthy();
    fireEvent.change(screen.getByPlaceholderText(/Search community switches/), { target: { value: "7-Zip" } });
    const searchBtns = screen.getAllByRole("button", { name: "Search" });
    fireEvent.click(searchBtns[0]);
    await waitFor(() => expect(screen.getByText("/S")).toBeTruthy());
  });

  it("uses canonical relay actions and respects online/offline status", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/windows-agent/status")) {
        return new Response(JSON.stringify({ windows_agent_online: false, agents: [] }), { status: 200 });
      }
      return new Response(JSON.stringify({}), { status: 200 });
    });

    const { unmount } = render(
      <I18nProvider>
        <SwitchCraftView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("tab", { name: "Windows Local Tools" }));
    await waitFor(() => expect(screen.getByText("Requires paired Windows Desktop app")).toBeTruthy());
    expect(document.querySelector('[data-relay-tool="detect"]')?.getAttribute("data-relay-disabled")).toBe("true");
    unmount();

    fetchMock.mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/switchcraft/windows-agent/status")) {
        return new Response(
          JSON.stringify({ windows_agent_online: true, agents: [{ agent_id: "w1", hostname: "Desktop-01" }] }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/switchcraft/windows-relay/detect")) {
        return new Response(JSON.stringify({ ok: true, action: "detect", output: "FOUND HKLM\\Demo" }), { status: 200 });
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
    expect(document.querySelector('[data-relay-tool="detect"]')?.getAttribute("data-relay-disabled")).toBe("false");
    expect(document.querySelector('[data-relay-tool="winget_list"]')).toBeTruthy();

    fireEvent.click(screen.getAllByRole("button", { name: "Run" })[0]);
    await waitFor(() => expect(screen.getByText("FOUND HKLM\\Demo")).toBeTruthy());
  });
});
