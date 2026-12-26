import React, { useCallback, useEffect, useState } from "react";
import { Folder, Image as ImageIcon, Monitor, Phone, RefreshCw, Send, Smartphone } from "lucide-react";
import { apiJson } from "../../lib/api";
import {
  MeshDraftReplyBox,
  MeshReflexPromptBox,
  MeshSourceBadge,
} from "../MeshNotificationExtras";
import {
  normalizeNotificationSource,
  respondToMeshReflex,
  sendMeshDraftReply,
} from "../../lib/notificationsMesh";
import {
  dialMobileCall,
  dismissMobileNotification,
  fetchMobileFiles,
  fetchMobilePhotos,
  fetchMobileStatus,
  replyMobileNotification,
  sendMobileCommand,
  sendMobileSms,
  sendRemoteInput,
  startWebRtcSession,
  stopWebRtcSession,
  type CallEntry,
  type LinkedDevice,
  type MobileNotification,
  type PhotoEntry,
  type RemoteFileEntry,
  type SmsEntry,
} from "../../lib/phoneLinkApi";

type TabId = "inbox" | "notifs" | "photos" | "files" | "screen";

export function WebPhoneLinkPanel() {
  const [tab, setTab] = useState<TabId>("inbox");
  const [devices, setDevices] = useState<LinkedDevice[]>([]);
  const [deviceId, setDeviceId] = useState("");
  const [notifs, setNotifs] = useState<MobileNotification[]>([]);
  const [sms, setSms] = useState<SmsEntry[]>([]);
  const [calls, setCalls] = useState<CallEntry[]>([]);
  const [photos, setPhotos] = useState<PhotoEntry[]>([]);
  const [files, setFiles] = useState<RemoteFileEntry[]>([]);
  const [smsTo, setSmsTo] = useState("");
  const [smsBody, setSmsBody] = useState("");
  const [dialNum, setDialNum] = useState("");
  const [clipText, setClipText] = useState("");
  const [replyDrafts, setReplyDrafts] = useState<Record<string, string>>({});
  const [sessionId, setSessionId] = useState("");
  const [frameSrc, setFrameSrc] = useState("");
  const [status, setStatus] = useState("");

  const load = useCallback(async (dev?: string) => {
    try {
      const st = await fetchMobileStatus(dev || undefined);
      setDevices(st.devices ?? []);
      const nextDev = dev || st.devices?.[0]?.device_id || "";
      if (!dev && nextDev) setDeviceId(nextDev);
      setNotifs(st.notifications ?? []);
      setSms(st.sms ?? []);
      setCalls(st.calls ?? []);
      setPhotos(st.photos ?? []);
    } catch {
      setStatus("Phone Link offline");
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  useEffect(() => {
    if (!sessionId) return;
    let cancelled = false;
    let timer: number | undefined;
    let controller: AbortController | null = null;
    let failures = 0;

    const schedule = (delayMs: number) => {
      if (cancelled) return;
      if (timer !== undefined) window.clearTimeout(timer);
      timer = window.setTimeout(() => void poll(), delayMs);
    };

    const poll = async () => {
      if (cancelled) return;
      if (typeof document !== "undefined" && document.hidden) {
        schedule(1500);
        return;
      }
      controller?.abort();
      const ac = new AbortController();
      controller = ac;
      try {
        const res = await apiJson<{
          ok: boolean;
          has_frame: boolean;
          frame_b64?: string;
          mime?: string;
          protected?: boolean;
        }>(`/api/v1/remote/webrtc/frame/${encodeURIComponent(sessionId)}`, {
          signal: ac.signal,
        });
        if (cancelled || ac.signal.aborted) return;
        failures = 0;
        if (res.has_frame && res.frame_b64) {
          setFrameSrc(`data:${res.mime || "image/webp"};base64,${res.frame_b64}`);
        }
        schedule(350);
      } catch {
        if (cancelled || ac.signal.aborted) return;
        failures = Math.min(failures + 1, 6);
        schedule(Math.min(10000, 350 * 2 ** failures));
      } finally {
        if (controller === ac) controller = null;
      }
    };

    const onVisibility = () => {
      if (!cancelled && !document.hidden && !controller) {
        schedule(0);
      }
    };

    if (typeof document !== "undefined") {
      document.addEventListener("visibilitychange", onVisibility);
    }
    void poll();

    return () => {
      cancelled = true;
      if (timer !== undefined) window.clearTimeout(timer);
      controller?.abort();
      if (typeof document !== "undefined") {
        document.removeEventListener("visibilitychange", onVisibility);
      }
    };
  }, [sessionId]);

  const loadPhotos = async () => {
    if (!deviceId) return;
    const res = await fetchMobilePhotos(deviceId);
    setPhotos(res.result?.photos ?? res.photos ?? []);
  };

  const loadFiles = async () => {
    if (!deviceId) return;
    const res = await fetchMobileFiles(deviceId, "download");
    setFiles(res.result?.files ?? res.files ?? []);
  };

  const toggleStream = async () => {
    if (!deviceId) return;
    if (sessionId) {
      await stopWebRtcSession(sessionId).catch(() => {});
      setSessionId("");
      setFrameSrc("");
      return;
    }
    try {
      const res = await startWebRtcSession(deviceId);
      if (res.blocked) {
        setStatus(`Telegram approval required (${res.session_id || ""})`);
        return;
      }
      const sid = res.session?.session_id || "";
      setSessionId(sid);
      setStatus(sid ? "Streaming active" : "Stream started");
    } catch {
      setStatus("Stream failed (check approval / device online)");
    }
  };

  const handleScreenClick = (e: React.MouseEvent<HTMLButtonElement>) => {
    if (!deviceId) return;
    if (e.detail === 0) {
      void sendRemoteInput(deviceId, "ui_tap_pct", { x_pct: 0.5, y_pct: 0.5 });
      return;
    }
    const rect = e.currentTarget.getBoundingClientRect();
    const xPct = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
    const yPct = Math.max(0, Math.min(1, (e.clientY - rect.top) / rect.height));
    void sendRemoteInput(deviceId, "ui_tap_pct", { x_pct: xPct, y_pct: yPct });
  };

  return (
    <section className="space-y-4 rounded-2xl border border-border bg-surface/60 p-5">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-text">
          <Smartphone className="h-5 w-5 text-accent-text" aria-hidden="true" />
          <h2 className="text-base font-semibold">Phone Link & Remote Screen</h2>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <select
            aria-label="Select linked device"
            value={deviceId}
            onChange={(e) => {
              setDeviceId(e.target.value);
              void load(e.target.value);
            }}
            className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-text"
          >
            {devices.length === 0 && <option value="">No device linked</option>}
            {devices.map((d) => (
              <option key={d.device_id} value={d.device_id}>
                {d.name} {d.ws_connected ? "(online)" : "(offline)"}
              </option>
            ))}
          </select>
          <button
            type="button"
            aria-label="Refresh Phone Link"
            onClick={() => void load(deviceId)}
            className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface-2 px-3 py-1.5 text-xs text-text"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" /> Refresh
          </button>
        </div>
      </div>

      <div className="flex flex-wrap gap-2">
        {([
          ["inbox", "SMS & Calls"],
          ["notifs", "Notifications"],
          ["photos", "Photos"],
          ["files", "Files"],
          ["screen", "Live Screen"],
        ] as Array<[TabId, string]>).map(([id, label]) => (
          <button
            key={id}
            type="button"
            onClick={() => {
              setTab(id);
              if (id === "photos") void loadPhotos();
              if (id === "files") void loadFiles();
            }}
            className={`rounded-lg px-3 py-1.5 text-xs font-medium ${
              tab === id ? "bg-accent-soft text-accent-text ring-1 ring-accent/40" : "bg-bg text-text-muted hover:text-text"
            }`}
          >
            {label}
          </button>
        ))}
        <input
          aria-label="Clipboard text"
          value={clipText}
          onChange={(e) => setClipText(e.target.value)}
          placeholder="Clipboard sync..."
          className="ml-auto rounded-lg border border-border bg-bg px-2.5 py-1 text-xs text-text"
        />
        <button
          type="button"
          onClick={() => deviceId && void sendMobileCommand(deviceId, "set_clipboard", { text: clipText })}
          className="rounded-lg border border-border bg-surface-2 px-2.5 py-1 text-xs text-text"
        >
          Push Clip
        </button>
      </div>

      {status && <div className="text-xs text-accent-text">{status}</div>}

      {tab === "inbox" && (
        <div className="space-y-3">
          <div className="flex flex-wrap gap-2">
            <input aria-label="SMS recipient" value={smsTo} onChange={(e) => setSmsTo(e.target.value)} placeholder="Number" className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-text" />
            <input aria-label="SMS body" value={smsBody} onChange={(e) => setSmsBody(e.target.value)} placeholder="SMS message..." className="flex-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-text" />
            <button
              type="button"
              onClick={() => {
                if (!deviceId || !smsTo || !smsBody) return;
                void sendMobileSms(deviceId, smsTo, smsBody).then((r) => setStatus(r.ok ? "SMS sent" : r.error || "Failed"));
                setSmsBody("");
              }}
              className="inline-flex items-center gap-1 rounded-lg bg-accent px-3 py-1.5 text-xs font-medium text-on-accent"
            >
              <Send className="h-3.5 w-3.5" aria-hidden="true" /> Send SMS
            </button>
          </div>
          <div className="flex gap-2">
            <input aria-label="Call number" value={dialNum} onChange={(e) => setDialNum(e.target.value)} placeholder="Dial number..." className="flex-1 rounded-lg border border-border bg-bg px-2.5 py-1.5 text-xs text-text" />
            <button
              type="button"
              onClick={() => deviceId && dialNum && void dialMobileCall(deviceId, dialNum)}
              className="inline-flex items-center gap-1 rounded-lg border border-border bg-surface-2 px-3 py-1.5 text-xs text-text"
            >
              <Phone className="h-3.5 w-3.5" aria-hidden="true" /> Call
            </button>
          </div>
          <div className="grid grid-cols-1 gap-2 md:grid-cols-2">
            {sms.slice(0, 8).map((m, i) => (
              <div key={i} className="rounded-xl border border-border bg-bg/60 p-3 text-xs">
                <div className="font-semibold text-text">{m.sender || m.address || "SMS"}</div>
                <div className="text-text-muted">{m.body}</div>
              </div>
            ))}
            {calls.slice(0, 6).map((c, i) => (
              <div key={`c-${i}`} className="rounded-xl border border-border bg-bg/60 p-3 text-xs">
                <div className="font-semibold text-text">{c.name || c.number}</div>
                <div className="text-text-muted">{c.type} · {c.duration ?? 0}s</div>
              </div>
            ))}
          </div>
        </div>
      )}

      {tab === "notifs" && (
        <div className="space-y-2">
          {notifs.map((n, i) => {
            const key = n.key || n.id || String(i);
            return (
              <div key={key} className="space-y-2 rounded-xl border border-border bg-bg/60 p-3 text-xs">
                <div className="flex items-start justify-between gap-2">
                  <div>
                    <div className="flex flex-wrap items-center gap-1.5">
                      <span className="font-semibold text-text">{n.app || n.pkg} · {n.title}</span>
                      <MeshSourceBadge source={n.source} />
                    </div>
                    <div className="text-text-muted">{n.text}</div>
                  </div>
                  <button type="button" onClick={() => deviceId && void dismissMobileNotification(deviceId, key)} className="rounded bg-surface-2 px-2 py-1 text-text">Dismiss</button>
                </div>
                {n.ai_draft_reply && (
                  <MeshDraftReplyBox
                    id={key}
                    draft={n.ai_draft_reply}
                    onSendDraft={(id, text) =>
                      void sendMeshDraftReply(id, text, normalizeNotificationSource(n.source)).catch(() => undefined)
                    }
                  />
                )}
                {n.ai_reflex_prompt && (
                  <MeshReflexPromptBox
                    id={key}
                    prompt={n.ai_reflex_prompt}
                    onRespond={(id, patternId, approved) =>
                      void respondToMeshReflex(id, patternId, approved).catch(() => undefined)
                    }
                  />
                )}
                {n.has_inline_reply && (
                  <div className="flex gap-2">
                    <input
                      aria-label={`Reply to ${n.title || "notification"}`}
                      value={replyDrafts[key] || ""}
                      onChange={(e) => setReplyDrafts((p) => ({ ...p, [key]: e.target.value }))}
                      placeholder="Reply inline..."
                      className="flex-1 rounded border border-border bg-surface px-2 py-1 text-text"
                    />
                    <button
                      type="button"
                      onClick={() => {
                        const txt = replyDrafts[key];
                        if (!txt || !deviceId) return;
                        void replyMobileNotification(deviceId, key, txt);
                        setReplyDrafts((p) => ({ ...p, [key]: "" }));
                      }}
                      className="rounded bg-accent px-2.5 py-1 font-medium text-on-accent"
                    >
                      Reply
                    </button>
                  </div>
                )}
              </div>
            );
          })}
        </div>
      )}

      {tab === "photos" && (
        <div className="grid grid-cols-3 gap-2 sm:grid-cols-6">
          {photos.map((p) => (
            <div key={p.id} className="overflow-hidden rounded-lg border border-border bg-bg">
              {p.thumb_b64 ? (
                <img src={`data:image/webp;base64,${p.thumb_b64}`} alt={p.name || "Photo"} className="aspect-square w-full object-cover" />
              ) : (
                <div className="flex aspect-square items-center justify-center text-text-subtle"><ImageIcon className="h-5 w-5" /></div>
              )}
            </div>
          ))}
        </div>
      )}

      {tab === "files" && (
        <div className="space-y-2">
          {files.map((f) => (
            <div key={f.name} className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs text-text">
              <span className="inline-flex items-center gap-2"><Folder className="h-3.5 w-3.5 text-accent-text" /> {f.name}</span>
              <span className="text-text-subtle">{Math.round((f.size ?? 0) / 1024)} KB</span>
            </div>
          ))}
        </div>
      )}

      {tab === "screen" && (
        <div className="space-y-3">
          <div className="flex flex-wrap gap-2">
            <button type="button" onClick={() => void toggleStream()} className="inline-flex items-center gap-1 rounded-lg bg-accent px-3 py-1.5 text-xs font-medium text-on-accent">
              <Monitor className="h-3.5 w-3.5" aria-hidden="true" /> {sessionId ? "Stop Stream" : "Start Screen Stream"}
            </button>
            <button type="button" onClick={() => deviceId && void sendRemoteInput(deviceId, "ui_press_back")} className="rounded-lg border border-border bg-surface-2 px-2.5 py-1.5 text-xs text-text">Back</button>
            <button type="button" onClick={() => deviceId && void sendRemoteInput(deviceId, "ui_press_home")} className="rounded-lg border border-border bg-surface-2 px-2.5 py-1.5 text-xs text-text">Home</button>
            <button type="button" onClick={() => deviceId && void sendRemoteInput(deviceId, "ui_press_recents")} className="rounded-lg border border-border bg-surface-2 px-2.5 py-1.5 text-xs text-text">Recents</button>
          </div>
          <div className="flex min-h-[260px] items-center justify-center rounded-xl border border-border bg-bg p-2">
            {frameSrc ? (
              <button
                type="button"
                aria-label="Live remote screen (press Enter or Space to tap center, or click to tap coordinates)"
                onClick={handleScreenClick}
                className="cursor-crosshair rounded-lg p-0 border-0 bg-transparent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-accent"
              >
                <img src={frameSrc} alt="Live remote screen" className="block max-h-[420px] rounded-lg" />
              </button>
            ) : (
              <span className="text-xs text-text-subtle">Click Start Screen Stream to view and control the selected device.</span>
            )}
          </div>
        </div>
      )}
    </section>
  );
}
