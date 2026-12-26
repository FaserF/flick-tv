import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { SetupWizardModal } from "../components/SetupWizardModal";
import { I18nProvider } from "../i18n";

describe("SetupWizardModal", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("walks through all 3 steps and posts setup configuration", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ ok: true, config: { preset: "minimal_standalone", setup_completed: true } }), {
        status: 200,
      }),
    );
    const onClose = vi.fn();
    const onCompleted = vi.fn();

    render(
      <I18nProvider>
        <SetupWizardModal open onClose={onClose} onCompleted={onCompleted} />
      </I18nProvider>,
    );

    expect(screen.getByText("First-Run Setup Wizard")).toBeTruthy();
    fireEvent.click(screen.getByText("Minimal Standalone"));
    fireEvent.click(screen.getByText("Next"));

    const nameInput = screen.getByLabelText("Instance Name") as HTMLInputElement;
    fireEvent.change(nameInput, { target: { value: "Friend Home Hub" } });
    fireEvent.click(screen.getByText("Next"));

    const haInput = screen.getByLabelText("Home Assistant URL") as HTMLInputElement;
    fireEvent.change(haInput, { target: { value: "https://YOUR_HA_HOST:8123" } });
    fireEvent.click(screen.getByText("Save & Finish"));

    await waitFor(() => expect(onCompleted).toHaveBeenCalledTimes(1));
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/setup"),
      expect.objectContaining({ method: "POST" }),
    );
    const body = JSON.parse(String(fetchMock.mock.calls[0]?.[1]?.body ?? "{}"));
    expect(body.preset).toBe("minimal_standalone");
    expect(body.instance_name).toBe("Friend Home Hub");
    expect(body.setup_completed).toBe(true);
    expect(body.integrations?.home_assistant_url).toBe("https://YOUR_HA_HOST:8123");
  });

  it("supports dismissing with Skip for now", () => {
    const onClose = vi.fn();
    render(
      <I18nProvider>
        <SetupWizardModal open onClose={onClose} onCompleted={vi.fn()} />
      </I18nProvider>,
    );
    fireEvent.click(screen.getAllByText("Skip for now")[0]!);
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});
