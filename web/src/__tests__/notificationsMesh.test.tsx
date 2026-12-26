import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { NotificationCenterHost } from "../components/NotificationCenterHost";
import { CommsView } from "../components/CommsView";
import { WebPhoneLinkPanel } from "../components/phonelink/WebPhoneLinkPanel";
import { I18nProvider } from "../i18n";
import {
  formatPluginKindLabel,
  matchesStoreFilter,
  type SyncedPluginItem,
} from "../lib/pluginsApi";
import {
  fetchMeshNotifications,
  respondToMeshReflex,
  sendMeshDraftReply,
} from "../lib/notificationsMesh";

function makeMeshSample() {
  return [
    {
      id: "n-active",
      topic: "chat",
      title: "Redroid Ping",
      message: "Incoming message from Android testbed",
      source: "redroid",
      triage_tier: "normal",
      sync_state: "active",
      ai_draft_reply: { text: "On my way!", confidence: 0.91 },
      ai_reflex_prompt: {
        pattern_id: "pat-redroid-1",
        question: "Auto-mute chat promos?",
        proposed_action: "mute_topic",
      },
    },
    {
      id: "n-snoozed",
      topic: "ha",
      title: "Garage Door",
      message: "Still open for 15m",
      source: "ha",
      triage_tier: "urgent",
      sync_state: "snoozed",
    },
    {
      id: "n-dismissed",
      topic: "windows",
      title: "Build Done",
      message: "Compile succeeded",
      source: "windows",
      triage_tier: "ambient",
      sync_state: "dismissed_ai",
    },
    {
      id: "n-critical",
      topic: "wellbeing",
      title: "Eye Break Now",
      message: "Look away for 20 seconds",
      source: "wellbeing",
      triage_tier: "critical",
      sync_state: "active",
      escalation: {
        tier: "critical_overlay",
        preset: "eye_care_firm",
        step_index: 3,
        snooze_count: 2,
        max_snoozes: 2,
        hold_to_dismiss_ms: 2000,
        reprompt_after_s: 90,
        require_ack: true,
      },
    },
  ];
}

describe("notifications mesh & Wave 3 web integration", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("supports autonomous_assistant plugin kind label and filter", () => {
    expect(formatPluginKindLabel("autonomous_assistant")).toBe("Autonomous Assistant");
    const plugin: SyncedPluginItem = {
      id: "hermes-agent",
      name: "Hermes Autopilot",
      version: "2.0.0",
      enabled: true,
      installed: true,
      category: "builtin",
      kind: "autonomous_assistant",
    };
    expect(matchesStoreFilter(plugin, "community_ai")).toBe(true);
    expect(matchesStoreFilter(plugin, "media_audio")).toBe(false);
  });

  it("fetches mesh notifications and calls draft reply & reflex endpoints", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/notifications/mesh?")) {
        return new Response(JSON.stringify({ notifications: makeMeshSample() }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    const items = await fetchMeshNotifications();
    expect(items).toHaveLength(4);
    expect(items[0].source).toBe("redroid");

    await sendMeshDraftReply("n-active", "Edited reply", "redroid");
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/notifications/mesh/n-active/reply"),
      expect.objectContaining({ method: "POST" }),
    );

    await respondToMeshReflex("n-active", "pat-redroid-1", true);
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/notifications/mesh/n-active/reflex"),
      expect.objectContaining({ method: "POST" }),
    );
  });

  it("renders NotificationCenterHost bell badge, 4-tab drawer, critical overlay, and push button", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/notifications/mesh")) {
        return new Response(JSON.stringify({ notifications: makeMeshSample() }), { status: 200 });
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(<NotificationCenterHost />);

    await waitFor(() => expect(screen.getByTestId("notification-bell-badge").textContent).toBe("2"));
    expect(screen.getByRole("alertdialog")).toBeTruthy();
    expect(screen.getByText("Eye Break Now")).toBeTruthy();
    expect(screen.getByText("Hold (2s)")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /Notification Center/i }));
    expect(await screen.findByRole("dialog", { name: "Notification Center" })).toBeTruthy();
    expect(screen.getByText("Push Unavailable")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "AI Drafts & Digest" }));
    expect(screen.getByText("Redroid Ping")).toBeTruthy();
    expect(screen.getByText("On my way!")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Snoozed" }));
    expect(screen.getByText("Garage Door")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Dismissed 7d" }));
    expect(screen.getByText("Build Done")).toBeTruthy();
    expect(screen.getByRole("button", { name: "Restore" })).toBeTruthy();
  });

  it("shows source badges, editable AI Draft Reply, and reflex approval in CommsView", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/chats/threads")) {
        return new Response(JSON.stringify({ threads: [] }), { status: 200 });
      }
      if (url.includes("/api/v1/notifications") && !url.includes("/mesh/")) {
        return new Response(
          JSON.stringify({
            notifications: [
              {
                id: "c-n1",
                title: "Windows Alert",
                body: "Sync complete",
                source: "windows",
                ai_draft_reply: { text: "Thanks!", confidence: 0.85 },
                ai_reflex_prompt: {
                  pattern_id: "pat-win",
                  question: "Keep quiet after 22:00?",
                  proposed_action: "snooze",
                },
              },
            ],
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(
      <I18nProvider>
        <CommsView health={{ status: "ok", service: "hub", features: { calls: true, webhooks: true }, upstreams: {} }} />
      </I18nProvider>,
    );

    await waitFor(() => expect(screen.getByText("WINDOWS")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Edit" }));
    fireEvent.change(screen.getByLabelText("Edit AI draft reply"), {
      target: { value: "Got it, thanks!" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Send Draft" }));
    await waitFor(() =>
      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining("/api/v1/notifications/mesh/c-n1/reply"),
        expect.objectContaining({
          body: JSON.stringify({ text: "Got it, thanks!", from_draft: true, source: "windows" }),
        }),
      ),
    );

    expect(screen.getByText("Allow next time?")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Allow" }));
    await waitFor(() =>
      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining("/api/v1/notifications/mesh/c-n1/reflex"),
        expect.objectContaining({
          body: JSON.stringify({ pattern_id: "pat-win", approved: true }),
        }),
      ),
    );
  });

  it("shows REDROID/HA source badges, draft reply, and reflex buttons in WebPhoneLinkPanel", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/mobile/status")) {
        return new Response(
          JSON.stringify({
            ok: true,
            devices: [{ device_id: "dev1", name: "Test Phone", ws_connected: true }],
            notifications: [
              {
                key: "mob-1",
                app: "Chat",
                title: "Ping",
                text: "Dinner?",
                source: "redroid",
                ai_draft_reply: { text: "Yes at 19:00" },
                ai_reflex_prompt: {
                  pattern_id: "pat-mob",
                  question: "Prioritize VIP?",
                  proposed_action: "boost",
                },
              },
              {
                key: "mob-2",
                app: "Home",
                title: "Doorbell",
                text: "Motion detected",
                source: "ha",
              },
            ],
            sms: [],
            calls: [],
            photos: [],
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(<WebPhoneLinkPanel />);
    await waitFor(() => expect(screen.getByRole("option", { name: /Test Phone/ })).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Notifications" }));
    expect(screen.getByText("REDROID")).toBeTruthy();
    expect(screen.getByText("HA")).toBeTruthy();
    expect(screen.getByText("Yes at 19:00")).toBeTruthy();
    expect(screen.getByText("Allow next time?")).toBeTruthy();
  });

  it("supports notification_source kind label, READ-ONLY guard, and source filter chips", async () => {
    expect(formatPluginKindLabel("notification_source")).toBe("Notification Source");

    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/notifications/mesh")) {
        return new Response(
          JSON.stringify({
            notifications: [
              {
                id: "ro-deal",
                topic: "deals",
                title: "Deal Alert",
                message: "50% off headphones",
                source: "ha",
                source_plugin_id: "ha-mydealz-deals",
                triage_tier: "normal",
                sync_state: "active",
                source_capabilities: {
                  access_mode: "read_only",
                  can_dismiss_remote: false,
                  can_inline_reply: false,
                  can_execute_actions: false,
                  can_mark_read: false,
                },
                ai_draft_reply: { text: "Nice deal", confidence: 0.7 },
                actions: [{ id: "remote-act", label: "Upvote Deal" }],
              },
              {
                id: "mail-1",
                topic: "mail",
                title: "Inbox Mail",
                message: "Invoice attached",
                source: "ha",
                source_plugin_id: "ha-mail-hub-notify",
                triage_tier: "normal",
                sync_state: "active",
              },
            ],
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ ok: true }), { status: 200 });
    });

    render(<NotificationCenterHost />);
    await waitFor(() => expect(screen.getByTestId("notification-bell-badge").textContent).toBe("2"));
    fireEvent.click(screen.getByRole("button", { name: /Notification Center/i }));

    expect(await screen.findByText("READ-ONLY")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Upvote Deal" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Send Draft" })).toBeNull();
    expect(screen.getByRole("button", { name: "Archive" })).toBeTruthy();

    const chipGroup = within(screen.getByRole("group", { name: "Filter notifications by source" }));
    for (const label of ["HA", "MAIL", "MYDEALZ", "FOODSHARING", "KADERMANAGER", "REDROID", "WINDOWS", "PHONE"]) {
      expect(chipGroup.getByRole("button", { name: label })).toBeTruthy();
    }

    fireEvent.click(chipGroup.getByRole("button", { name: "MYDEALZ" }));
    expect(screen.getByText("Deal Alert")).toBeTruthy();
    expect(screen.queryByText("Inbox Mail")).toBeNull();

    fireEvent.click(chipGroup.getByRole("button", { name: "MAIL" }));
    expect(screen.getByText("Inbox Mail")).toBeTruthy();
    expect(screen.queryByText("Deal Alert")).toBeNull();
  });
});
