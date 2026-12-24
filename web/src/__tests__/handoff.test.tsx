import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { I18nProvider } from "../i18n";
import {
  deduplicateAndRankTargets,
  type HandoffTargetInfo,
} from "../lib/handoffTypes";
import { evaluateClipboardPrivacy } from "../lib/useClipboardSync";
import { HandoffPickerModal } from "../components/handoff/HandoffPickerModal";
import { ActiveHandoffBar } from "../components/handoff/ActiveHandoffBar";
import { WanApprovalDialog } from "../components/handoff/WanApprovalDialog";
import { ProximityHandoffBanner } from "../components/handoff/ProximityHandoffBanner";
import { ContinuityDockBar } from "../components/handoff/ContinuityDockBar";
import {
  buildReceiverView,
  extractTokenFromCastMessage,
  extractTokenFromSearch,
  parseReceiverSession,
  sanitizeHttpUrl,
} from "../cast-receiver/receiverSession";

describe("handoffTypes deduplication & protocol ranking", () => {
  it("merges same host across protocols and ranks faserf_peer above google_cast and dlna_upnp", () => {
    const targets: HandoffTargetInfo[] = [
      { id: "dlna_tv", name: "Living Room TV", protocol: "dlna_upnp", host: "198.51.100.50", supports_video: true },
      { id: "cc_tv", name: "Living Room TV", protocol: "google_cast", host: "198.51.100.50", supports_video: true },
      { id: "peer_tv", name: "Living Room TV", protocol: "faserf_peer", host: "198.51.100.50", supports_video: true },
      { id: "ha_spk", name: "Kitchen Speaker", protocol: "home_assistant", host: "198.51.100.60", supports_video: false },
      { id: "self_web", name: "This Browser", protocol: "faserf_peer", host: "198.51.100.70", supports_video: true },
    ];

    const audioGroups = deduplicateAndRankTargets("music_audio", targets, "self_web");
    expect(audioGroups).toHaveLength(2);
    expect(audioGroups[0].best_protocol).toBe("faserf_peer");
    expect(audioGroups[0].routes.map((r) => r.protocol)).toEqual(["faserf_peer", "google_cast", "dlna_upnp"]);

    const videoGroups = deduplicateAndRankTargets("cinema_video", targets, "self_web");
    expect(videoGroups).toHaveLength(1);
    expect(videoGroups[0].name).toBe("Living Room TV");
  });
});

describe("clipboard privacy filter", () => {
  it("blocks API keys, bearer/JWT tokens, password/OTP hints, sensitive flags, and kids mode", () => {
    expect(evaluateClipboardPrivacy("sk-proj-1234567890abcdef").allowed).toBe(false);
    const fakeJwt = [
      btoa('{"alg":"HS256","typ":"JWT"}').replace(/=+$/, ""),
      btoa('{"sub":"1234567890"}').replace(/=+$/, ""),
      "test-sig-value-placeholder-012345",
    ].join(".");
    expect(evaluateClipboardPrivacy(`Bearer ${fakeJwt}`).allowed).toBe(false);
    expect(evaluateClipboardPrivacy(fakeJwt).allowed).toBe(false);
    expect(evaluateClipboardPrivacy("password: SuperSecretValue").allowed).toBe(false);
    expect(evaluateClipboardPrivacy("Your verification code is 482910").allowed).toBe(false);
    expect(evaluateClipboardPrivacy("Normal text", { isSensitive: true }).allowed).toBe(false);
    expect(evaluateClipboardPrivacy("Normal text", { kidsMode: true }).allowed).toBe(false);

    expect(evaluateClipboardPrivacy("https://example.org/watch?v=1").allowed).toBe(true);
    expect(evaluateClipboardPrivacy("Meet at 18:30 near central station").allowed).toBe(true);
  });
});

describe("HandoffPickerModal", () => {
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("renders deduplicated targets, supports manual protocol override, multi-room, and together toggle", async () => {
    const onDispatch = vi.fn().mockResolvedValue({ ok: true, status: "dispatched" });
    const onPull = vi.fn().mockResolvedValue({ ok: true });
    const onClose = vi.fn();

    const targets: HandoffTargetInfo[] = [
      { id: "peer_tv", name: "Living Room TV", protocol: "faserf_peer", host: "198.51.100.50", supports_video: true, supports_multi_room: true, active_app: "media", active_title: "Night Drive" },
      { id: "cc_tv", name: "Living Room TV", protocol: "google_cast", host: "198.51.100.50", supports_video: true },
      { id: "air_spk", name: "Studio Speaker", protocol: "airplay_2", host: "198.51.100.61", supports_video: false, requires_pairing: true, pairing_kind: "airplay" },
    ];

    render(
      <I18nProvider>
        <HandoffPickerModal
          open
          payload={{ kind: "music_audio", title: "Midnight City" }}
          targets={targets}
          localDeviceId="web_local"
          onClose={onClose}
          onRefresh={vi.fn()}
          onDispatch={onDispatch}
          onPull={onPull}
        />
      </I18nProvider>,
    );

    expect(screen.getAllByText("Living Room TV").length).toBeGreaterThanOrEqual(1);
    fireEvent.click(screen.getByLabelText("Protocol Override: Living Room TV"));
    fireEvent.click(screen.getByText("Google Cast"));
    fireEvent.click(screen.getByLabelText("Multi-Room Audio: Studio Speaker"));
    fireEvent.click(screen.getByLabelText("Play in Together Mode"));
    fireEvent.click(screen.getAllByRole("button", { name: "Send" })[0]);

    await waitFor(() => expect(onDispatch).toHaveBeenCalledTimes(1));
    expect(onDispatch).toHaveBeenCalledWith(
      expect.objectContaining({
        forcedProtocol: "google_cast",
        targetIds: expect.arrayContaining(["cc_tv", "air_spk"]),
        payload: expect.objectContaining({ together_room_id: "HOME" }),
      }),
    );
    expect(onClose).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByText("Night Drive"));
    await waitFor(() => expect(onPull).toHaveBeenCalledWith("peer_tv"));
  });

  it("blocks sensitive clipboard snippet in FaserF Drop", () => {
    const onDispatch = vi.fn().mockResolvedValue({ ok: true });
    render(
      <I18nProvider>
        <HandoffPickerModal
          open
          payload={{ kind: "music_audio", title: "Midnight City" }}
          targets={[{ id: "peer_1", name: "Phone", protocol: "faserf_peer", host: "198.51.100.90" }]}
          localDeviceId="web_local"
          onClose={vi.fn()}
          onRefresh={vi.fn()}
          onDispatch={onDispatch}
          onPull={vi.fn()}
        />
      </I18nProvider>,
    );

    fireEvent.change(screen.getByPlaceholderText("Paste URL or clipboard snippet…"), {
      target: { value: "sk-secretkey1234567890" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Send" }));

    expect(screen.getByRole("status").textContent).toContain("Blocked by Privacy Filter");
    expect(onDispatch).not.toHaveBeenCalled();
  });
});

describe("ActiveHandoffBar, WanApprovalDialog, ProximityHandoffBanner, ContinuityDockBar", () => {
  it("handles media controls and virtual app sync banner in ActiveHandoffBar", () => {
    const onControl = vi.fn();
    const onPullHere = vi.fn();
    const onDisconnect = vi.fn();

    const { rerender } = render(
      <I18nProvider>
        <ActiveHandoffBar
          session={{
            target_id: "peer_tv",
            target_name: "Living Room TV",
            protocol: "faserf_peer",
            payload: { kind: "music_audio", title: "Starlight" },
            is_playing: true,
            position_ms: 15000,
            duration_ms: 180000,
            volume: 0.5,
            is_virtual_app: false,
          }}
          onControl={onControl}
          onPullHere={onPullHere}
          onDisconnect={onDisconnect}
        />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByLabelText("Pause"));
    expect(onControl).toHaveBeenCalledWith("pause");
    fireEvent.click(screen.getByText("Pull Here"));
    expect(onPullHere).toHaveBeenCalledWith("peer_tv");
    fireEvent.click(screen.getByLabelText("Disconnect remote session"));
    expect(onDisconnect).toHaveBeenCalledTimes(1);

    rerender(
      <I18nProvider>
        <ActiveHandoffBar
          session={{
            target_id: "cc_tv",
            target_name: "Kitchen Display",
            protocol: "google_cast",
            payload: { kind: "virtual_app", title: "DBF Departures" },
            is_playing: false,
            position_ms: 0,
            duration_ms: 0,
            volume: 0.5,
            is_virtual_app: true,
          }}
          onControl={onControl}
          onPullHere={onPullHere}
          onSyncVirtualApp={vi.fn()}
          onDisconnect={onDisconnect}
        />
      </I18nProvider>,
    );
    expect(screen.getByText("Opened on Kitchen Display")).toBeTruthy();
  });

  it("handles WAN approval approve and reject actions", () => {
    const onApprove = vi.fn();
    const onReject = vi.fn();
    render(
      <I18nProvider>
        <WanApprovalDialog
          request={{
            handoff_id: "hf_1",
            sender_name: "Travel Phone",
            sender_ip: "203.0.113.10",
            trust_zone: "remote_wan",
            payload: { kind: "cinema_video", title: "Inception" },
          }}
          onApprove={onApprove}
          onReject={onReject}
        />
      </I18nProvider>,
    );
    expect(screen.getByText("Remote WAN")).toBeTruthy();
    fireEvent.click(screen.getByText("Approve"));
    expect(onApprove).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByText("Reject"));
    expect(onReject).toHaveBeenCalledTimes(1);
  });

  it("renders ProximityHandoffBanner with auto-switch toggle", () => {
    const onAccept = vi.fn();
    const onToggle = vi.fn();
    const onDismiss = vi.fn();
    render(
      <I18nProvider>
        <ProximityHandoffBanner
          suggestion={{
            id: "prox_1",
            room: "Office",
            target_id: "desk_pc",
            target_name: "Desk PC",
            auto_switch: false,
          }}
          onAccept={onAccept}
          onDismiss={onDismiss}
          onToggleAutoSwitch={onToggle}
        />
      </I18nProvider>,
    );
    expect(screen.getByText("Moved to Office — Handoff to Desk PC?")).toBeTruthy();
    fireEvent.click(screen.getByRole("checkbox"));
    expect(onToggle).toHaveBeenCalledWith("Office", "desk_pc", true);
    fireEvent.click(screen.getByText("Switch"));
    expect(onAccept).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByLabelText("Dismiss"));
    expect(onDismiss).toHaveBeenCalledTimes(1);
  });

  it("toggles Clipboard 2.0 drawer and renders live activities in ContinuityDockBar", () => {
    const onPushClip = vi.fn();
    render(
      <I18nProvider>
        <ContinuityDockBar
          activities={[{ id: "act_1", kind: "dbf", title: "S6 Zorneding", device_id: "phone_1", device_name: "Phone" }]}
          clipboardEntries={[{ id: "c1", text: "Hello Continuity", created_at: Date.now() }]}
          filterWarning={null}
          lastCopiedId={null}
          connected
          onPullActivity={vi.fn()}
          onPushActivity={vi.fn()}
          onCoUseActivity={vi.fn()}
          onCopyClip={vi.fn()}
          onPushClipText={onPushClip}
          onDeleteClip={vi.fn()}
          onClearClip={vi.fn()}
          onSendClipToPicker={vi.fn()}
        />
      </I18nProvider>,
    );
    expect(screen.getByText("S6 Zorneding")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /Clipboard/i }));
    expect(screen.getByText("Hello Continuity")).toBeTruthy();
    fireEvent.change(screen.getByPlaceholderText("Add text or URL to shared clipboard…"), {
      target: { value: "Shared snippet" },
    });
    fireEvent.click(screen.getByText("Share"));
    expect(onPushClip).toHaveBeenCalledWith("Shared snippet");
  });
});

describe("CAF v3 Cast Receiver session parsing", () => {
  it("parses tokens, virtual app JSON state, and sanitizes unsafe URLs", () => {
    expect(extractTokenFromSearch("?token=tok_abc123")).toBe("tok_abc123");
    expect(extractTokenFromCastMessage(JSON.stringify({ token: "msg_tok" }))).toBe("msg_tok");
    expect(sanitizeHttpUrl("javascript:alert(1)")).toBeNull();
    expect(sanitizeHttpUrl("https://example.org/dashboard")).toBe("https://example.org/dashboard");

    const parsed = parseReceiverSession({
      session: {
        token: "tok_abc123",
        kind: "virtual_app",
        title: "DBF Departures",
        virtual_app_id: "dbf_departures",
        virtual_app_state_json: JSON.stringify({
          departures: [{ line: "S6", time: "14:12", platform: "Gleis 2" }],
        }),
        web_url: "javascript:bad()",
      },
    });
    expect(parsed).not.toBeNull();
    const view = buildReceiverView(parsed);
    expect(view.view).toBe("dbf_departures");
    expect(view.safeUrl).toBeNull();
    expect(view.entries[0]).toEqual({ label: "S6", value: "14:12", meta: "Gleis 2" });
  });
});
