import React, { useCallback, useEffect, useState } from "react";
import { Bell, Check, Clock, Copy, MessageSquare, PhoneCall, RefreshCw, Send, Webhook, X } from "lucide-react";
import { useI18n } from "../i18n";
import { WebPhoneLinkPanel } from "./phonelink/WebPhoneLinkPanel";
import {
  MeshDraftReplyBox,
  MeshReflexPromptBox,
  MeshSourceBadge,
} from "./MeshNotificationExtras";
import {
  normalizeNotificationSource,
  respondToMeshReflex,
  sendMeshDraftReply,
} from "../lib/notificationsMesh";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import type { HubHealth } from "../lib/api";
import { apiUrl } from "../lib/api";
import { fetchChatThreads, fetchThreadMessages, sendThreadMessage, subscribeThreadStream } from "../lib/chatApi";
import { CANONICAL_TOPICS, type ChatMessageDTO, type ChatThreadDTO } from "../lib/chatTypes";
import {
  fetchNotifications,
  fetchPendingCalls,
  updateNotificationState,
  type NotificationItem,
  type PendingCall,
} from "../lib/ecosystemApi";

const WEBHOOK_ENDPOINTS = [
  { id: "homeassistant", label: "Home Assistant", path: "/api/webhook/homeassistant" },
  { id: "jellyfin", label: "Jellyfin", path: "/api/webhook/jellyfin" },
  { id: "arr", label: "Sonarr / Radarr", path: "/api/webhook/arr" },
  { id: "paperless", label: "Paperless-ngx", path: "/api/webhook/paperless" },
  { id: "openwrt", label: "OpenWrt", path: "/api/webhook/openwrt" },
  { id: "github", label: "GitHub", path: "/api/webhook/github" },
  { id: "whatsapp", label: "WhatsApp", path: "/api/webhook/whatsapp" },
  { id: "m365", label: "M365 / Gmail", path: "/api/webhook/m365" },
];

function fallbackThreads(): ChatThreadDTO[] {
  return CANONICAL_TOPICS.slice(0, 6).map((topic) => ({
    thread_id: `sp_local_${topic.slug}`,
    title: topic.title,
    topic_slug: topic.slug,
    badge: topic.badge,
    unread_count: 0,
  }));
}

export function CommsView({
  health,
  onHandoff,
}: {
  health?: HubHealth | null;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}) {
  const { t } = useI18n();
  const [threads, setThreads] = useState<ChatThreadDTO[]>(fallbackThreads);
  const [activeThreadId, setActiveThreadId] = useState<string>(fallbackThreads()[0].thread_id);
  const [threadMsgs, setThreadMsgs] = useState<ChatMessageDTO[]>([]);
  const [quickMsg, setQuickMsg] = useState("");
  const [sending, setSending] = useState(false);
  const [statusNote, setStatusNote] = useState<string | null>(null);
  const [notifications, setNotifications] = useState<NotificationItem[]>([]);
  const [calls, setCalls] = useState<PendingCall[]>([]);
  const [copiedId, setCopiedId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const callsEnabled = health?.features?.calls !== false;
  const webhooksEnabled = health?.features?.webhooks !== false;
  const activeThread = threads.find((th) => th.thread_id === activeThreadId) ?? threads[0];

  const loadAll = useCallback(async () => {
    setLoading(true);
    const [threadsRes, notifsRes, callsRes] = await Promise.allSettled([
      fetchChatThreads(),
      fetchNotifications(15),
      callsEnabled ? fetchPendingCalls() : Promise.resolve([]),
    ]);
    if (threadsRes.status === "fulfilled" && threadsRes.value.length > 0) {
      setThreads(threadsRes.value);
      setActiveThreadId((prev) =>
        threadsRes.value.some((th) => th.thread_id === prev) ? prev : threadsRes.value[0].thread_id,
      );
    }
    if (notifsRes.status === "fulfilled") {
      setNotifications(notifsRes.value.filter((n) => n.state !== "dismissed"));
    } else {
      setNotifications([]);
    }
    if (callsRes.status === "fulfilled") {
      setCalls(callsRes.value);
    } else {
      setCalls([]);
    }
    setLoading(false);
  }, [callsEnabled]);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  useEffect(() => {
    const refreshActiveThread = (threadId?: string) => {
      if (!threadId || threadId === activeThreadId) {
        fetchThreadMessages(activeThreadId, 6)
          .then((res) => setThreadMsgs(res.messages.slice(-4)))
          .catch(() => undefined);
      }
    };
    const unsubscribeSse = subscribeThreadStream({
      onMessage: (msg) => {
        if (!msg.thread_id || msg.thread_id === activeThreadId) {
          setThreadMsgs((prev) =>
            prev.some((existing) => existing.msg_id === msg.msg_id) ? prev : [...prev.slice(-3), msg],
          );
        }
      },
      onActionSync: (payload) => refreshActiveThread(payload.thread_id),
      onPinUpdate: (payload) => refreshActiveThread(payload.thread_id),
    });

    let ws: WebSocket | null = null;
    if (typeof window !== "undefined" && typeof WebSocket !== "undefined") {
      try {
        const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
        const relPath = apiUrl("/api/v1/sync/ws").replace(/^\.\//, "");
        const baseDir = window.location.pathname.endsWith("/")
          ? window.location.pathname
          : window.location.pathname.replace(/[^/]*$/, "");
        const wsUrl = `${proto}//${window.location.host}${baseDir}${relPath}`;
        ws = new WebSocket(wsUrl);
        ws.onmessage = (ev) => {
          try {
            const frame = JSON.parse(String(ev.data)) as { type?: string };
            if (
              frame.type === "notification.created" ||
              frame.type === "notification.state_changed" ||
              frame.type === "notifications.marked_all_read"
            ) {
              void loadAll();
            }
          } catch {
            // ignore non-JSON frames
          }
        };
      } catch {
        // WebSocket unavailable in isolated environments
      }
    }

    return () => {
      unsubscribeSse();
      if (ws) {
        try {
          ws.close();
        } catch {
          // ignore close errors
        }
      }
    };
  }, [activeThreadId, loadAll]);

  useEffect(() => {
    if (!activeThreadId) return;
    fetchThreadMessages(activeThreadId, 6)
      .then((res) => setThreadMsgs(res.messages.slice(-4)))
      .catch(() => setThreadMsgs([]));
  }, [activeThreadId]);

  const handleSend = async (e: React.FormEvent) => {
    e.preventDefault();
    const text = quickMsg.trim();
    if (!text || !activeThread || sending) return;
    setSending(true);
    setQuickMsg("");
    try {
      const reply = await sendThreadMessage(activeThread.thread_id, text);
      setThreadMsgs((prev) => [
        ...prev.slice(-3),
        { msg_id: `u_${Date.now()}`, thread_id: activeThread.thread_id, role: "user", content: text },
        ...(reply ? [reply] : []),
      ]);
      setStatusNote(t("comms.telegram_sent", { topic: activeThread.badge ?? activeThread.title }));
    } catch {
      setStatusNote(t("common.error"));
    } finally {
      setSending(false);
    }
  };

  const handleNotifAction = async (id: string, state: "read" | "dismissed" | "snoozed") => {
    if (state === "dismissed") {
      setNotifications((prev) => prev.filter((n) => n.id !== id));
    } else {
      setNotifications((prev) => prev.map((n) => (n.id === id ? { ...n, state } : n)));
    }
    try {
      await updateNotificationState(id, state, state === "snoozed" ? 3600 : 0);
    } catch {
      // Keep optimistic UI state when offline
    }
  };

  const copyWebhook = (id: string, path: string) => {
    navigator.clipboard?.writeText(path).catch(() => {});
    setCopiedId(id);
    window.setTimeout(() => setCopiedId(null), 1600);
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="text-xl font-semibold text-text">{t("comms.title")}</h1>
          <p className="text-sm text-text-muted">{t("comms.subtitle")}</p>
        </div>
        <div className="flex items-center gap-2">
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: calls.length > 0 ? "voice_call" : "virtual_app",
              title: calls.length > 0 ? calls[0].caller || t("comms.calls") : t("comms.title"),
              virtual_app_id: "comms",
              virtual_app_route: "comms",
              virtual_app_state_json: JSON.stringify({ thread_id: activeThread?.thread_id, pending_calls: calls.length }),
            }}
          />
          <button
            type="button"
            onClick={() => void loadAll()}
            aria-label={t("comms.refresh")}
            title={t("comms.refresh")}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface px-3 py-2 text-xs font-medium text-text hover:bg-surface-2"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>{t("comms.refresh")}</span>
          </button>
        </div>
      </div>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-3">
          <div className="flex items-center justify-between">
            <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
              <MessageSquare className="h-4 w-4 text-sky-400" aria-hidden="true" />
              {t("comms.telegram")}
            </h2>
            {statusNote && <span className="text-xs text-emerald-400">{statusNote}</span>}
          </div>

          <div className="flex flex-wrap gap-1.5">
            {threads.slice(0, 8).map((th) => {
              const active = th.thread_id === activeThread?.thread_id;
              return (
                <button
                  key={th.thread_id}
                  type="button"
                  onClick={() => setActiveThreadId(th.thread_id)}
                  aria-pressed={active}
                  className={`rounded-xl px-3 py-1.5 text-xs font-medium transition ${
                    active
                      ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                      : "border border-border bg-bg/60 text-text-muted hover:bg-surface-2"
                  }`}
                >
                  {th.badge ?? th.title}
                </button>
              );
            })}
          </div>

          <div className="space-y-1.5 rounded-xl border border-border bg-bg/50 p-3 min-h-[96px]">
            {threadMsgs.length === 0 ? (
              <p className="text-xs text-text-muted">{t("comms.telegram_empty")}</p>
            ) : (
              threadMsgs.map((m) => (
                <div key={m.msg_id} className="truncate text-xs text-text">
                  <span className="mr-1.5 font-semibold text-accent-text">{m.role === "user" ? "›" : "◆"}</span>
                  {m.content}
                </div>
              ))
            )}
          </div>

          <form onSubmit={(e) => void handleSend(e)} className="flex gap-2">
            <input
              value={quickMsg}
              onChange={(e) => setQuickMsg(e.target.value)}
              placeholder={t("comms.telegram_placeholder")}
              className="flex-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text placeholder-zinc-500 focus:border-sky-400/50 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-400/60"
            />
            <button
              type="submit"
              disabled={sending || !quickMsg.trim()}
              aria-label={t("comms.telegram_send")}
              className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
            >
              <Send className="h-3.5 w-3.5" aria-hidden="true" />
              <span>{t("comms.telegram_send")}</span>
            </button>
          </form>
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-3">
          <div className="flex items-center justify-between">
            <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
              <Bell className="h-4 w-4 text-amber-400" aria-hidden="true" />
              {t("comms.notifications")}
            </h2>
            <span className="text-xs text-text-muted">{notifications.length}</span>
          </div>

          {loading ? (
            <p className="text-xs text-text-muted">{t("common.loading")}</p>
          ) : notifications.length === 0 ? (
            <p className="rounded-xl border border-dashed border-border p-4 text-xs text-text-muted">
              {t("comms.notifications_empty")}
            </p>
          ) : (
            <ul className="space-y-2 max-h-64 overflow-y-auto pr-1">
              {notifications.map((n) => (
                <li key={n.id} className="rounded-xl border border-border bg-bg/60 p-3">
                  <div className="flex items-start justify-between gap-2">
                    <div className="min-w-0">
                      <div className="flex flex-wrap items-center gap-1.5">
                        <span className="text-xs font-semibold text-text">{n.title ?? n.category ?? "Hermes"}</span>
                        <MeshSourceBadge source={n.source} />
                      </div>
                      <p className="text-xs text-text-muted">{n.body ?? n.message ?? ""}</p>
                      {n.ai_draft_reply && (
                        <MeshDraftReplyBox
                          id={n.id}
                          draft={n.ai_draft_reply}
                          onSendDraft={(id, text) =>
                            void sendMeshDraftReply(id, text, normalizeNotificationSource(n.source)).catch(() => undefined)
                          }
                        />
                      )}
                      {n.ai_reflex_prompt && (
                        <MeshReflexPromptBox
                          id={n.id}
                          prompt={n.ai_reflex_prompt}
                          onRespond={(id, patternId, approved) =>
                            void respondToMeshReflex(id, patternId, approved).catch(() => undefined)
                          }
                        />
                      )}
                    </div>
                    <div className="flex shrink-0 gap-1">
                      <button
                        type="button"
                        onClick={() => void handleNotifAction(n.id, "read")}
                        aria-label={t("comms.notification_read")}
                        title={t("comms.notification_read")}
                        className="rounded-lg border border-border bg-surface px-2 py-1 text-ok hover:bg-surface-2"
                      >
                        <Check className="h-3.5 w-3.5" aria-hidden="true" />
                      </button>
                      <button
                        type="button"
                        onClick={() => void handleNotifAction(n.id, "snoozed")}
                        aria-label={t("comms.notification_snooze")}
                        title={t("comms.notification_snooze")}
                        className="rounded-lg border border-border bg-surface px-2 py-1 text-warn hover:bg-surface-2"
                      >
                        <Clock className="h-3.5 w-3.5" aria-hidden="true" />
                      </button>
                      <button
                        type="button"
                        onClick={() => void handleNotifAction(n.id, "dismissed")}
                        aria-label={t("comms.notification_dismiss")}
                        title={t("comms.notification_dismiss")}
                        className="rounded-lg border border-border bg-surface px-2 py-1 text-err hover:bg-surface-2"
                      >
                        <X className="h-3.5 w-3.5" aria-hidden="true" />
                      </button>
                    </div>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-3">
        <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-2">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
            <PhoneCall className="h-4 w-4 text-emerald-400" aria-hidden="true" />
            {t("comms.calls")}
          </h2>
          {!callsEnabled ? (
            <p className="text-xs text-text-muted">{t("comms.calls_disabled")}</p>
          ) : calls.length === 0 ? (
            <p className="text-xs text-text-muted">{t("comms.calls_idle")}</p>
          ) : (
            <div className="space-y-1.5">
              <p className="text-xs font-medium text-ok">{t("comms.calls_pending", { count: calls.length })}</p>
              {calls.map((c) => (
                <div key={c.id} className="rounded-xl border border-emerald-400/20 bg-emerald-950/30 px-3 py-2 text-xs text-emerald-100">
                  {c.caller ?? c.id} {c.reason ? `· ${c.reason}` : ""}
                </div>
              ))}
            </div>
          )}
        </section>

        <section className="lg:col-span-2 rounded-2xl border border-border bg-surface/50 p-5 space-y-3">
          <div className="flex items-center justify-between">
            <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
              <Webhook className="h-4 w-4 text-violet-400" aria-hidden="true" />
              {t("comms.webhooks")}
            </h2>
            <span className={`text-xs font-medium ${webhooksEnabled ? "text-emerald-400" : "text-text-subtle"}`}>
              {webhooksEnabled ? t("comms.webhooks_active") : t("comms.webhooks_disabled")}
            </span>
          </div>
          <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
            {WEBHOOK_ENDPOINTS.map((wh) => (
              <div
                key={wh.id}
                className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2"
              >
                <div className="min-w-0">
                  <div className="text-xs font-medium text-text">{wh.label}</div>
                  <div className="truncate font-mono text-[11px] text-text-subtle">{wh.path}</div>
                </div>
                <button
                  type="button"
                  onClick={() => copyWebhook(wh.id, wh.path)}
                  aria-label={`${t("comms.webhooks_copy")} ${wh.label}`}
                  title={t("comms.webhooks_copy")}
                  className="shrink-0 rounded-lg border border-border bg-surface px-2.5 py-1 text-[11px] text-text-muted hover:bg-surface-2"
                >
                  {copiedId === wh.id ? (
                    <span className="inline-flex items-center gap-1 text-ok">
                      <Check className="h-3 w-3" aria-hidden="true" />
                      {t("comms.webhooks_copied")}
                    </span>
                  ) : (
                    <Copy className="h-3.5 w-3.5" aria-hidden="true" />
                  )}
                </button>
              </div>
            ))}
          </div>
        </section>
      </div>
      <WebPhoneLinkPanel />
    </div>
  );
}
