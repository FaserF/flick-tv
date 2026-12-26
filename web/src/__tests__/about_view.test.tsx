import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AboutView } from "../components/about/AboutView";
import { resolveInitialShellContext } from "../lib/routeResolver";

describe("AboutView & /about route", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("resolves /about, ingress /about, #about, and ?view=about routes", () => {
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/about", search: "" }).initialRoute).toBe("about");
    expect(resolveInitialShellContext({ hostname: "ha.example.test", pathname: "/api/hassio_ingress/tok/about", search: "" }).initialRoute).toBe("about");
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "", hash: "#about" }).initialRoute).toBe("about");
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "?view=about" }).initialRoute).toBe("about");
  });

  it("renders hero, telemetry, stats tables, collapsible contributors & dependencies, and changelog modal", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/system/info")) {
        return new Response(
          JSON.stringify({
            ok: true,
            service: "smarthome-launcher-hub",
            app_name: "Smart Home Launcher Hub",
            repo_slug: "FaserF/smarthome-launcher",
            hub_version: "0.8.0",
            commit_id: "abc1234",
            uptime_seconds: 3725,
            runtime: { python: "3.14.0", fastapi: "0.115.0", pydantic: "2.9.0", uvicorn: "0.32.0" },
            platform: { os: "Linux", release: "6.1", arch: "x86_64" },
            features: { media: true, hermes: true },
            enabled_subapps: ["hermes", "media"],
            plugins: { installed_count: 4, private_loaded_count: 1 },
            storage: {
              db_backend: "sqlite",
              cache_max_mb: 512,
              data_dir_ready: true,
              disk_total_mb: 102400,
              disk_free_mb: 51200,
              disk_used_pct: 50.0,
            },
            capabilities: { cdp_connected: false, novnc_enabled: true, active_group_sessions: 2 },
          }),
          { status: 200 },
        );
      }
      if (url.includes("pypi.org")) {
        return new Response(JSON.stringify({ info: { version: "9.9.9" } }), { status: 200 });
      }
      if (url.includes("registry.npmjs.org")) {
        return new Response(JSON.stringify({ "dist-tags": { latest: "9.9.9" } }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: false }), { status: 404 });
    });

    render(<AboutView />);

    expect(screen.getByText("Architecture & Multi-Platform Overview")).toBeTruthy();
    expect(screen.getByText("Heritage & License")).toBeTruthy();
    expect(screen.getByText("Code Breakdown")).toBeTruthy();
    expect(screen.getByText("Test Coverage")).toBeTruthy();
    expect(screen.getByText("OpenAPI Swagger")).toBeTruthy();
    expect(screen.getByText("ReDoc API Spec")).toBeTruthy();

    await waitFor(() => expect(screen.getByText("3.14.0")).toBeTruthy());
    expect(screen.getByText("0.115.0")).toBeTruthy();
    expect(screen.getByText("1h 2m")).toBeTruthy();
    expect(screen.getByText("4 installed")).toBeTruthy();
    expect(screen.getByText("50 GB")).toBeTruthy();

    // Open changelog modal via version pill
    fireEvent.click(screen.getByRole("button", { name: /Version 0\.8\.0/i }));
    await waitFor(() => expect(screen.getByRole("dialog", { name: /Changelog v0\.8\.0/i })).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Close changelog" }));

    // Toggle Contributors table
    fireEvent.click(screen.getByRole("button", { name: /Contributors/i }));
    await waitFor(() => expect(screen.getByText("Commits")).toBeTruthy());

    // Toggle Dependencies table and opt-in live check
    fireEvent.click(screen.getByRole("button", { name: /Open Source Dependencies/i }));
    await waitFor(() => expect(screen.getByRole("button", { name: "Check latest" })).toBeTruthy());
    expect(fetchMock.mock.calls.some(([u]) => String(u).includes("pypi.org"))).toBe(false);

    // Filter pill works
    const stylingPill = screen.queryByRole("button", { name: "Styling" });
    if (stylingPill) {
      fireEvent.click(stylingPill);
      expect(screen.getByText("Package")).toBeTruthy();
    }
  });
});
