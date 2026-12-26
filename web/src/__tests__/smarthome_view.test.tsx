import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SmartHomeView } from "../components/SmartHomeView";
import { I18nProvider } from "../i18n";

describe("SmartHomeView", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("renders dynamic entity controls, sends TV remote commands, and shows backups & updates", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/smarthome/ecosystem")) {
        return new Response(
          JSON.stringify({
            ok: true,
            entities: { primary_pc_power: "input_boolean.workstation_power", tv_remote: "remote.living_room_tv" },
            states: { primary_pc_power: "on", power_watts: "420 W" },
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/client-bootstrap")) {
        return new Response(
          JSON.stringify({
            ok: true,
            schema_version: 1,
            preset: "default",
            instance_name: "Test Hub",
            default_locale: "en",
            capabilities: {},
            client_defaults: {},
            smarthome_entities: { living_room_light: "light.living_room" },
            automation_templates: [],
            updated_at: 0,
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/launcher/backups")) {
        return new Response(
          JSON.stringify({ backups: [{ backup_id: "bkp_001", device_id: "tv_main", note: "Living room TV" }] }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/updates/check")) {
        return new Response(
          JSON.stringify({ ok: true, current_version: "1.0.0", latest_version: "1.2.0", has_update: true, channel: "beta" }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(
      <I18nProvider>
        <SmartHomeView />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("420 W")).toBeTruthy());
    expect(screen.getByText("Workstation Power")).toBeTruthy();
    expect(screen.getByText("Living Room Light")).toBeTruthy();
    expect(screen.getByText("bkp_001")).toBeTruthy();
    expect(screen.getByText("Update available: v1.2.0")).toBeTruthy();

    fireEvent.click(screen.getByLabelText("OK"));
    await waitFor(() => expect(screen.getByText("Sent command: DPAD_CENTER")).toBeTruthy());
    expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/api/smarthome/remote/command"), expect.any(Object));
  });

  it("shows standalone empty state and Configure Home Assistant CTA when unconfigured", async () => {
    const onOpenSettings = vi.fn();
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response("{}", { status: 404 }));

    render(
      <I18nProvider>
        <SmartHomeView onOpenSettings={onOpenSettings} />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("Configure Home Assistant")).toBeTruthy());
    fireEvent.click(screen.getByText("Configure Home Assistant"));
    expect(onOpenSettings).toHaveBeenCalledTimes(1);
  });
});
