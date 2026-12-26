import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

const apiFetchMock = vi.fn();
vi.mock("../lib/api", () => ({
  apiFetch: (...args: unknown[]) => apiFetchMock(...args),
}));

import { bootstrapCastReceiver } from "../cast-receiver/receiver";

describe("Cast Receiver bootstrap & session loading", () => {
  beforeEach(() => {
    apiFetchMock.mockReset();
    document.body.innerHTML = `<div id="receiver-root"></div>`;
    window.history.replaceState({}, "", "/cast-receiver.html");
    delete (window as unknown as { cast?: unknown }).cast;
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("renders preview idle view when no token or Cast SDK is present", () => {
    bootstrapCastReceiver();
    const root = document.getElementById("receiver-root")!;
    expect(root.textContent).toContain("Preview Mode");
    expect(root.textContent).toContain("Connected to Smart Home Launcher");
    expect(apiFetchMock).not.toHaveBeenCalled();
  });

  it("loads session via apiFetch when token query parameter is provided", async () => {
    window.history.replaceState({}, "", "/cast-receiver.html?token=abc-123");
    apiFetchMock.mockResolvedValue({
      ok: true,
      json: async () => ({
        kind: "clipboard_text",
        title: "Synced Clipboard",
        subtitle: "From Phone",
        clipboard_text: "Hello Cast TV",
      }),
    });

    bootstrapCastReceiver();
    await vi.waitFor(() => {
      expect(apiFetchMock).toHaveBeenCalledWith("./api/v1/handoff/receiver-session/abc-123");
    });
    await vi.waitFor(() => {
      expect(document.getElementById("receiver-root")?.textContent).toContain("Hello Cast TV");
    });
  });

  it("renders unavailable fallback when apiFetch fails or returns non-ok", async () => {
    window.history.replaceState({}, "", "/cast-receiver.html?token=expired-1");
    apiFetchMock.mockResolvedValue({ ok: false, status: 404 });

    bootstrapCastReceiver();
    await vi.waitFor(() => {
      expect(document.getElementById("receiver-root")?.textContent).toContain("Session unavailable");
    });
  });

  it("uses CastReceiverContext custom message listener when SDK exists", () => {
    const startMock = vi.fn();
    const addListenerMock = vi.fn();
    (window as unknown as { cast?: unknown }).cast = {
      framework: {
        CastReceiverContext: {
          getInstance: () => ({
            addCustomMessageListener: addListenerMock,
            start: startMock,
          }),
        },
      },
    };

    bootstrapCastReceiver();
    expect(document.getElementById("receiver-root")?.textContent).toContain("Cast Live");
    expect(addListenerMock).toHaveBeenCalledTimes(1);
    expect(startMock).toHaveBeenCalledWith({ disableIdleTimeout: true });
  });
});
