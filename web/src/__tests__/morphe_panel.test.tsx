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

  it("supports dual keys, check-updates, rebuild payload, and deploy", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/v1/morphe/status")) {
        return new Response(JSON.stringify({ storage_mode: "r2", patcher_version: "5.2.0" }), { status: 200 });
      }
      if (url.includes("/api/v1/morphe/catalog.json")) {
        return new Response(
          JSON.stringify({
            apps: [
              {
                app_id: "video-client",
                app_name: "Video Client",
                package_name: "org.example.video",
                version: "19.16.39",
                url: "https://example.invalid/video.apk",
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
                run_id: "run-1",
                app_id: "video-client",
                status: "succeeded",
                created_at: "2026-12-26T01:00:00Z",
                message: "APK uploaded",
              },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/morphe/check-updates")) {
        return new Response(
          JSON.stringify({
            ok: true,
            updates: [
              {
                app_id: "video-client",
                app_name: "Video Client",
                current_version: "19.16.39",
                latest_version: "19.20.01",
                update_available: true,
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
    expect(screen.getByText("succeeded")).toBeTruthy();
    expect(screen.getByText("APK uploaded")).toBeTruthy();
    expect(screen.getByRole("link", { name: "APK" }).getAttribute("href")).toBe("https://example.invalid/video.apk");

    fireEvent.click(screen.getByRole("button", { name: "Check Updates" }));
    await waitFor(() => expect(screen.getByText(/19\.20\.01/)).toBeTruthy());
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/morphe/check-updates"),
      expect.anything(),
    );

    fireEvent.click(screen.getByRole("button", { name: "Trigger Rebuild" }));
    await waitFor(() => expect(screen.getByText("Morphe rebuild triggered.")).toBeTruthy());
    const allRunCall = fetchMock.mock.calls.find(
      ([u, i]) => String(u).includes("/api/v1/morphe/run") && i?.method === "POST",
    );
    expect(allRunCall?.[1]?.body).toBe("{}");

    fireEvent.click(screen.getByRole("button", { name: "Rebuild" }));
    await waitFor(() =>
      expect(
        fetchMock.mock.calls.some(
          ([u, i]) =>
            String(u).includes("/api/v1/morphe/run") &&
            i?.method === "POST" &&
            i?.body === JSON.stringify({ app_id: "video-client" }),
        ),
      ).toBe(true),
    );

    fireEvent.click(screen.getByRole("button", { name: "Deploy Fleet" }));
    await waitFor(() => expect(screen.getByText("Dispatched to fleet")).toBeTruthy());
  });
});
