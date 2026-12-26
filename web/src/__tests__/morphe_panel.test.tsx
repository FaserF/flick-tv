import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { MorpheAppsPanel } from "../components/MorpheAppsPanel";
import { I18nProvider } from "../i18n";

describe("MorpheAppsPanel", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("shows opt-in disabled state and triggers enable callback", () => {
    const onEnable = vi.fn();

    render(
      <I18nProvider>
        <MorpheAppsPanel active={false} installed={true} optIn={true} onEnableOrReinstall={onEnable} />
      </I18nProvider>,
    );

    expect(screen.getByText("Opt-in")).toBeTruthy();
    expect(
      screen.getByText("Morphe is opt-in and currently disabled. Enable it to manage private patched apps."),
    ).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Enable" }));
    expect(onEnable).toHaveBeenCalledTimes(1);
  });

  it("renders storage mode badge, catalog cards, runs, and triggers rebuild & deploy", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/v1/morphe/status")) {
        return new Response(
          JSON.stringify({ storage_mode: "r2", patcher_version: "5.2.0" }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/morphe/catalog.json")) {
        return new Response(
          JSON.stringify({
            apps: [
              {
                id: "video-client",
                name: "Video Client",
                package_name: "org.example.video",
                version: "19.16.39",
                patches: ["sponsor-skip", "amoled"],
              },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/morphe/runs")) {
        return new Response(
          JSON.stringify({
            runs: [
              {
                id: "run-1",
                app_id: "video-client",
                status: "success",
                started_at: "2026-12-26T01:00:00Z",
                message: "APK uploaded",
              },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/morphe/run") && init?.method === "POST") {
        return new Response(JSON.stringify({ ok: true, run_id: "run-2" }), { status: 200 });
      }
      if (url.includes("/api/v1/morphe/deploy") && init?.method === "POST") {
        return new Response(JSON.stringify({ ok: true, message: "Dispatched to fleet" }), { status: 200 });
      }
      return new Response(JSON.stringify({}), { status: 200 });
    });

    render(
      <I18nProvider>
        <MorpheAppsPanel active={true} installed={true} />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("Video Client")).toBeTruthy());
    expect(screen.getByText("Storage: r2")).toBeTruthy();
    expect(screen.getByText("v5.2.0")).toBeTruthy();
    expect(screen.getByText("sponsor-skip")).toBeTruthy();
    expect(screen.getByText("APK uploaded")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Trigger Rebuild" }));
    await waitFor(() => expect(screen.getByText("Morphe rebuild triggered.")).toBeTruthy());
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/morphe/run"),
      expect.objectContaining({ method: "POST" }),
    );

    fireEvent.click(screen.getByRole("button", { name: "Deploy Fleet" }));
    await waitFor(() => expect(screen.getByText("Dispatched to fleet")).toBeTruthy());
  });
});
