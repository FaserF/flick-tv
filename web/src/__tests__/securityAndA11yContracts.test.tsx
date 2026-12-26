import { describe, expect, it, vi, beforeEach, afterEach } from "vitest";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { buildApiHeaders } from "../lib/api";
import { Android18NotificationOverlay } from "../lib/faserf-notifications/ui/Android18NotificationOverlay";
import { AntigravityView } from "../components/AntigravityView";

describe("security and accessibility contract regressions", () => {
  const originalFetch = globalThis.fetch;

  beforeEach(() => {
    (window as unknown as { Telegram?: unknown }).Telegram = undefined;
  });

  afterEach(() => {
    globalThis.fetch = originalFetch;
    vi.restoreAllMocks();
  });

  it("buildApiHeaders attaches X-Telegram-Init-Data and preserves FormData boundary", () => {
    (window as unknown as { Telegram: { WebApp: { initData: string } } }).Telegram = {
      WebApp: { initData: "query_id=abc&user=%7B%22id%22%3A1%7D" },
    };

    const jsonHeaders = buildApiHeaders({ method: "POST", body: JSON.stringify({ ok: true }) });
    expect(jsonHeaders.get("X-Telegram-Init-Data")).toBe("query_id=abc&user=%7B%22id%22%3A1%7D");
    expect(jsonHeaders.get("Content-Type")).toBe("application/json");

    const fd = new FormData();
    fd.append("file", new Blob(["hello"], { type: "text/plain" }), "demo.txt");
    const fdHeaders = buildApiHeaders({ method: "POST", body: fd });
    expect(fdHeaders.get("X-Telegram-Init-Data")).toBe("query_id=abc&user=%7B%22id%22%3A1%7D");
    expect(fdHeaders.has("Content-Type")).toBe(false);
  });

  it("Android18NotificationOverlay dismisses on Escape and exposes accessible dismiss button", () => {
    const onDismiss = vi.fn();
    render(
      <Android18NotificationOverlay
        envelope={{
          id: "notif-1",
          topic: "ci",
          title: "Build finished",
          message: "All checks green",
          source: "system",
          triage_tier: "normal",
        }}
        onDismiss={onDismiss}
      />,
    );

    const dismissBtn = screen.getByRole("button", { name: "Dismiss" });
    expect(dismissBtn).toBeTruthy();

    fireEvent.keyDown(window, { key: "Escape" });
    expect(onDismiss).toHaveBeenCalledTimes(1);
    expect(onDismiss).toHaveBeenCalledWith(expect.objectContaining({ id: "notif-1" }));
  });

  it("AntigravityView applies execution mode prefix and passes node on account switch", async () => {
    const calls: Array<{ url: string; method?: string; body?: unknown }> = [];
    globalThis.fetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      const body = typeof init?.body === "string" ? JSON.parse(init.body) : init?.body;
      calls.push({ url, method: init?.method, body });
      if (url.includes("/api/agy/quotas")) {
        return new Response(
          JSON.stringify({
            nodes: {
              dell: { name: "Dell Worker", state: "idle", online: true, gemini_5h_pct: 80, active_account: "dev@example.com" },
            },
            accounts: [
              { email: "dev@example.com", tier_label: "Ultra", effective_pct: 80, is_active: true },
            ],
          }),
          { status: 200, headers: { "Content-Type": "application/json" } },
        );
      }
      if (url.includes("/api/paseo/agents")) return new Response(JSON.stringify({ agents: [] }), { status: 200 });
      if (url.includes("/api/agents")) return new Response(JSON.stringify({ sessions: [] }), { status: 200 });
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    }) as typeof fetch;

    render(<AntigravityView />);

    await waitFor(() => expect(screen.getByText(/1\/1 nodes online/)).toBeTruthy());

    fireEvent.click(screen.getByRole("button", { name: "Deep Sharded" }));
    const input = screen.getByPlaceholderText(/Ask Antigravity/);
    fireEvent.change(input, { target: { value: "audit repo" } });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    await waitFor(() => {
      const dispatch = calls.find((c) => c.url.includes("/api/hmas/dispatch"));
      expect(dispatch).toBeTruthy();
      expect(dispatch?.body).toEqual({ prompt: "/deep-review audit repo" });
    });

    fireEvent.click(screen.getByRole("button", { name: /Fleet/ }));
    fireEvent.click(screen.getByRole("button", { name: /dev@example\.com/ }));

    await waitFor(() => {
      const sw = calls.find((c) => c.url.includes("/api/agy/switch"));
      expect(sw).toBeTruthy();
      expect(sw?.body).toEqual({ account: "dev@example.com", email: "dev@example.com", node: "dell" });
    });
  });
});
