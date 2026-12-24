import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { CommsView } from "../components/CommsView";
import { I18nProvider } from "../i18n";

describe("CommsView", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("renders notifications, webhooks, calls, and lets users dismiss a notification", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/chats/threads") && !url.includes("/messages")) {
        return new Response(JSON.stringify({ threads: [{ thread_id: "t1", title: "Infra", topic_slug: "infra", badge: "🛡️ Infra" }] }), { status: 200 });
      }
      if (url.includes("/messages")) {
        return new Response(JSON.stringify({ messages: [{ msg_id: "m1", thread_id: "t1", role: "assistant", content: "Cluster healthy" }] }), { status: 200 });
      }
      if (url.includes("/api/v1/notifications") && !url.includes("/state")) {
        return new Response(JSON.stringify({ notifications: [{ id: "n1", title: "Backup OK", body: "Nightly snapshot finished" }] }), { status: 200 });
      }
      if (url.includes("/api/calls/pending")) {
        return new Response(JSON.stringify({ calls: [{ id: "c1", caller: "Front Door" }] }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(
      <I18nProvider>
        <CommsView health={{ status: "ok", service: "hub", features: { calls: true, webhooks: true }, upstreams: {} }} />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("Backup OK")).toBeTruthy());
    expect(screen.getByText("Cluster healthy")).toBeTruthy();
    expect(screen.getByText(/Front Door/)).toBeTruthy();
    expect(screen.getByText("Home Assistant")).toBeTruthy();

    fireEvent.click(screen.getByLabelText("Dismiss"));
    await waitFor(() => expect(screen.queryByText("Backup OK")).toBeNull());
    expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/api/v1/notifications/n1/state"), expect.any(Object));
  });

  it("renders graceful empty states when APIs are offline", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValue(new Error("offline"));
    render(
      <I18nProvider>
        <CommsView health={null} />
      </I18nProvider>,
    );
    await waitFor(() => expect(screen.getByText("No recent notifications.")).toBeTruthy());
    expect(screen.getByText("No incoming calls pending.")).toBeTruthy();
  });
});
