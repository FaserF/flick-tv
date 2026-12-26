import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { apiUrl, isPreviewMode } from "./api";
import { hasSessionAuth } from "./sessionAuth";
import {
  approveHandoff,
  controlHandoff,
  dispatchHandoff,
  fetchHandoffTargets,
  fetchLiveActivities,
  fetchProximityState,
  pullHandoffFromDevice,
  rejectHandoff,
  saveProximityRule,
} from "./handoffApi";
import {
  normalizeApprovalRequest,
  normalizeClipboardEntry,
  normalizeHandoffTarget,
  normalizeLiveActivity,
} from "./handoffNormalize";
import {
  getOrCreateWebDeviceId,
  type ActiveHandoffSession,
  type ClipboardEntry,
  type HandoffApprovalRequest,
  type HandoffDeviceGroup,
  type HandoffProtocol,
  type HandoffTargetInfo,
  type LiveActivityRecord,
  type ProximitySuggestion,
  type RoomAutoHandoffRule,
  type TogetherRoomState,
  type UniversalHandoffPayload,
} from "./handoffTypes";

export interface UseHandoffBusOptions {
  activeApp: string;
  room?: string;
  deviceName?: string;
  onIncomingHandoff?: (payload: UniversalHandoffPayload) => void;
  exportLocalState?: () => UniversalHandoffPayload;
}

function buildPlaybackWsUrl(): string | null {
  if (typeof window === "undefined" || typeof WebSocket === "undefined") return null;
  const proto = window.location.protocol === "https:" ? "wss:" : "ws:";
  const pathname = window.location.pathname || "/";
  const baseDir = pathname.endsWith("/") ? pathname : `${pathname.slice(0, pathname.lastIndexOf("/") + 1)}`;
  const rel = apiUrl("/api/ws/playback");
  try {
    return new URL(rel, `${proto}//${window.location.host}${baseDir}`).toString();
  } catch {
    return `${proto}//${window.location.host}${baseDir}api/ws/playback`;
  }
}

export function attachRemotePlayback(
  mediaEl: HTMLMediaElement | null,
  onPromptFallback?: () => void,
): (() => void) | undefined {
  if (!mediaEl) return undefined;
  const remote = (mediaEl as HTMLMediaElement & {
    remote?: {
      prompt?: () => Promise<void>;
      watchAvailability?: (cb: (available: boolean) => void) => Promise<number>;
      cancelWatchAvailability?: (id?: number) => Promise<void>;
    };
  }).remote;
  if (!remote?.watchAvailability) return undefined;
  let watchId: number | undefined;
  let cancelled = false;
  remote
    .watchAvailability(() => {
      // Availability observed for Remote Playback capable outputs
    })
    .then((id) => {
      if (cancelled) {
        remote.cancelWatchAvailability?.(id).catch(() => {});
      } else {
        watchId = id;
      }
    })
    .catch(() => {
      if (!cancelled) onPromptFallback?.();
    });
  return () => {
    cancelled = true;
    if (watchId !== undefined) remote.cancelWatchAvailability?.(watchId).catch(() => {});
  };
}

export function useHandoffBus(options: UseHandoffBusOptions) {
  const { activeApp, room = "default", deviceName, onIncomingHandoff, exportLocalState } = options;
  const deviceId = useMemo(() => getOrCreateWebDeviceId(), []);
  const resolvedDeviceName = useMemo(
    () => deviceName || `Web Hub (${deviceId.slice(-4)})`,
    [deviceName, deviceId],
  );
  const wsRef = useRef<WebSocket | null>(null);
  const incomingRef = useRef(onIncomingHandoff);
  const exportRef = useRef(exportLocalState);
  incomingRef.current = onIncomingHandoff;
  exportRef.current = exportLocalState;

  const [connected, setConnected] = useState(false);
  const [targets, setTargets] = useState<HandoffTargetInfo[]>([]);
  const [groups, setGroups] = useState<HandoffDeviceGroup[]>([]);
  const [activeSession, setActiveSession] = useState<ActiveHandoffSession | null>(null);
  const [pendingApproval, setPendingApproval] = useState<HandoffApprovalRequest | null>(null);
  const [proximitySuggestion, setProximitySuggestion] = useState<ProximitySuggestion | null>(null);
  const [proximityRules, setProximityRules] = useState<RoomAutoHandoffRule[]>([]);
  const [liveActivities, setLiveActivities] = useState<LiveActivityRecord[]>([]);
  const [wsClipboard, setWsClipboard] = useState<ClipboardEntry[]>([]);
  const [togetherState, setTogetherState] = useState<TogetherRoomState | null>(null);
  const [lastAck, setLastAck] = useState<{ ok: boolean; message?: string } | null>(null);

  const refreshTargets = useCallback(async () => {
    const res = await fetchHandoffTargets();
    setTargets(res.targets);
    setGroups(res.groups);
  }, []);

  const refreshContext = useCallback(async () => {
    if (await isPreviewMode()) return;
    if (!(await hasSessionAuth())) return;
    const [tRes, proxRes, actRes] = await Promise.all([
      fetchHandoffTargets(),
      fetchProximityState(),
      fetchLiveActivities(),
    ]);
    setTargets(tRes.targets);
    setGroups(tRes.groups);
    setProximityRules(proxRes.rules);
    if (proxRes.suggestion) setProximitySuggestion(proxRes.suggestion);
    setLiveActivities(actRes);
  }, []);

  useEffect(() => {
    void refreshContext();
  }, [refreshContext]);

  const sendRegistration = useCallback(
    (ws: WebSocket | null) => {
      if (!ws || ws.readyState !== WebSocket.OPEN) return;
      const activeState = exportRef.current ? exportRef.current() : undefined;
      ws.send(
        JSON.stringify({
          type: "register",
          device_id: deviceId,
          device_name: resolvedDeviceName,
          device_type: "web",
          room,
          capabilities: [
            "music_audio",
            "video_youtube",
            "cinema_video",
            "live_tv",
            "camera_stream",
            "virtual_app",
            "web_url",
            "clipboard_text",
            "shared_file",
            "together",
          ],
          active_app: activeApp,
          active_state: activeState,
        }),
      );
    },
    [activeApp, deviceId, resolvedDeviceName, room],
  );

  const sendRegistrationRef = useRef(sendRegistration);
  sendRegistrationRef.current = sendRegistration;

  useEffect(() => {
    const ws = wsRef.current;
    if (ws && ws.readyState === WebSocket.OPEN) {
      sendRegistrationRef.current(ws);
    }
  }, [activeApp, room, sendRegistration]);

  useEffect(() => {
    const wsUrl = buildPlaybackWsUrl();
    if (!wsUrl) return;
    let closed = false;
    let retryTimer: number | undefined;
    let attempts = 0;

    const handleMessage = (raw: string) => {
      let msg: Record<string, unknown>;
      try {
        msg = JSON.parse(raw) as Record<string, unknown>;
      } catch {
        return;
      }
      const type = String(msg.type ?? "");
      if (type === "handoff") {
        const handoff = (msg.handoff ?? msg) as Record<string, unknown>;
        const target = String(handoff.target_device ?? handoff.target_id ?? "");
        if (!target || target === deviceId || target === "web" || target === "all") {
          const payload = (handoff.payload ?? handoff) as UniversalHandoffPayload;
          if (payload?.kind) incomingRef.current?.(payload);
        }
      } else if (type === "handoff_approval_required") {
        const req = normalizeApprovalRequest(msg);
        if (req) setPendingApproval(req);
      } else if (type === "handoff_ack") {
        setLastAck({
          ok: msg.ok !== false,
          message: typeof msg.message === "string" ? msg.message : undefined,
        });
      } else if (type === "pull_request") {
        const reqObj =
          msg.request && typeof msg.request === "object"
            ? (msg.request as Record<string, unknown>)
            : msg;
        const requesterId = String(reqObj.requester_device_id ?? reqObj.target_device_id ?? "");
        const sourceId = String(reqObj.source_device_id ?? "");
        if (requesterId && requesterId !== deviceId && (!sourceId || sourceId === deviceId) && exportRef.current) {
          const snapshot = exportRef.current();
          void dispatchHandoff({ target_ids: [requesterId], source_device_id: deviceId, payload: snapshot });
        }
      } else if (type === "activity_snapshot") {
        if (Array.isArray(msg.activities)) {
          setLiveActivities(
            msg.activities.map(normalizeLiveActivity).filter((x): x is LiveActivityRecord => x !== null),
          );
        }
        const rawDevices = Array.isArray(msg.targets)
          ? msg.targets
          : Array.isArray(msg.devices)
            ? msg.devices
            : null;
        if (rawDevices) {
          const normTargets = rawDevices
            .map(normalizeHandoffTarget)
            .filter((x): x is HandoffTargetInfo => x !== null);
          setTargets(normTargets);
        }
      } else if (type === "live_activities") {
        if (Array.isArray(msg.activities)) {
          setLiveActivities(
            msg.activities.map(normalizeLiveActivity).filter((x): x is LiveActivityRecord => x !== null),
          );
        }
      } else if (type === "clipboard_sync") {
        const rawList = Array.isArray(msg.entries) ? msg.entries : msg.entry ? [msg.entry] : [];
        const entries = rawList
          .map(normalizeClipboardEntry)
          .filter((x): x is ClipboardEntry => x !== null);
        if (entries.length > 0) setWsClipboard(entries);
      } else if (type === "proximity_suggestion") {
        const suggestion = (msg.suggestion ?? msg) as ProximitySuggestion;
        if (suggestion?.room && suggestion?.target_id) setProximitySuggestion(suggestion);
      } else if (type === "together_sync") {
        const state = (msg.room ?? msg.state ?? msg) as TogetherRoomState;
        if (state?.room_id) {
          const now = Date.now();
          const rttMs =
            typeof state.client_ts_ms === "number" ? Math.max(0, now - state.client_ts_ms) : undefined;
          const drift =
            typeof state.server_ts_ms === "number" && rttMs !== undefined
              ? Math.round(now - rttMs / 2 - state.server_ts_ms)
              : undefined;
          setTogetherState({ ...state, drift_ms: drift });
        }
      }
    };

    const connect = () => {
      if (closed) return;
      try {
        const ws = new WebSocket(wsUrl);
        wsRef.current = ws;
        ws.onopen = () => {
          attempts = 0;
          setConnected(true);
          sendRegistrationRef.current(ws);
        };
        ws.onmessage = (ev) => handleMessage(String(ev.data ?? ""));
        ws.onerror = () => {
          ws.close();
        };
        ws.onclose = () => {
          if (wsRef.current === ws) wsRef.current = null;
          setConnected(false);
          if (!closed && wsRef.current === null && attempts < 8) {
            const delay = Math.min(30000, 1500 * 2 ** attempts);
            attempts += 1;
            if (retryTimer !== undefined) window.clearTimeout(retryTimer);
            retryTimer = window.setTimeout(connect, delay);
          }
        };
      } catch {
        setConnected(false);
      }
    };

    let previewMode = false;
    const triggerReconnect = () => {
      if (closed || previewMode) return;
      const cur = wsRef.current;
      if (cur && (cur.readyState === WebSocket.OPEN || cur.readyState === WebSocket.CONNECTING)) {
        return;
      }
      if (retryTimer !== undefined) {
        window.clearTimeout(retryTimer);
        retryTimer = undefined;
      }
      attempts = 0;
      connect();
    };

    window.addEventListener("online", triggerReconnect);
    window.addEventListener("focus", triggerReconnect);
    void Promise.all([isPreviewMode(), hasSessionAuth()]).then(([preview, authed]) => {
      previewMode = preview || !authed;
      if (!previewMode && !closed) connect();
    });
    return () => {
      closed = true;
      window.removeEventListener("online", triggerReconnect);
      window.removeEventListener("focus", triggerReconnect);
      if (retryTimer !== undefined) window.clearTimeout(retryTimer);
      wsRef.current?.close();
      wsRef.current = null;
    };
  }, [deviceId]);

  const sendControl = useCallback(
    async (
      action: "play" | "pause" | "seek" | "volume" | "previous" | "next" | "stop",
      extra?: { position_ms?: number; volume?: number },
    ) => {
      if (!activeSession) return { ok: false };
      setActiveSession((prev) =>
        prev
          ? {
              ...prev,
              is_playing: action === "play" ? true : action === "pause" || action === "stop" ? false : prev.is_playing,
              position_ms: extra?.position_ms ?? prev.position_ms,
              volume: extra?.volume ?? prev.volume,
            }
          : null,
      );
      return controlHandoff(activeSession.target_id, action, {
        ...extra,
        handoff_id: activeSession.handoff_id,
      });
    },
    [activeSession],
  );

  // Media Session API integration for active remote handoff control
  useEffect(() => {
    const ms = typeof navigator !== "undefined" ? navigator.mediaSession : undefined;
    if (!ms || !activeSession) return;
    if (typeof MediaMetadata !== "undefined") {
      ms.metadata = new MediaMetadata({
        title: activeSession.payload.title,
        artist: activeSession.payload.subtitle ?? activeSession.target_name,
        artwork: activeSession.payload.artwork_url
          ? [{ src: activeSession.payload.artwork_url }]
          : [],
      });
    }
    ms.playbackState = activeSession.is_playing ? "playing" : "paused";
    const safeSet = (action: MediaSessionAction, handler: MediaSessionActionHandler | null) => {
      try {
        ms.setActionHandler(action, handler);
      } catch {
        // Browser may not support all MediaSession actions
      }
    };
    safeSet("play", () => void sendControl("play"));
    safeSet("pause", () => void sendControl("pause"));
    safeSet("previoustrack", () => void sendControl("previous"));
    safeSet("nexttrack", () => void sendControl("next"));
    safeSet("seekto", (details) => {
      if (typeof details.seekTime === "number") {
        void sendControl("seek", { position_ms: Math.round(details.seekTime * 1000) });
      }
    });
    return () => {
      safeSet("play", null);
      safeSet("pause", null);
      safeSet("previoustrack", null);
      safeSet("nexttrack", null);
      safeSet("seekto", null);
    };
  }, [activeSession, sendControl]);

  const sendHandoff = useCallback(
    async (params: {
      targetIds: string[];
      targetName: string;
      protocol: HandoffProtocol;
      forcedProtocol?: HandoffProtocol | null;
      payload: UniversalHandoffPayload;
    }) => {
      const res = await dispatchHandoff({
        target_ids: params.targetIds,
        forced_protocol: params.forcedProtocol,
        source_device_id: deviceId,
        payload: params.payload,
      });
      if (res.ok && res.status !== "pending_approval") {
        setActiveSession({
          handoff_id: res.handoff_id,
          target_id: params.targetIds[0],
          target_name: params.targetName,
          protocol: (res.protocol_used as HandoffProtocol) || params.forcedProtocol || params.protocol,
          payload: params.payload,
          is_playing: params.payload.is_playing ?? true,
          position_ms: params.payload.position_ms ?? 0,
          duration_ms: params.payload.duration_ms ?? 240000,
          volume: params.payload.volume ?? 0.7,
          is_virtual_app: params.payload.kind === "virtual_app" || params.payload.kind === "web_url",
        });
      }
      return res;
    },
    [deviceId],
  );

  const pullHere = useCallback(
    async (sourceDeviceId: string, payload?: Partial<UniversalHandoffPayload>) => {
      const res = await pullHandoffFromDevice(sourceDeviceId, deviceId, payload);
      if (res.ok) setActiveSession(null);
      return res;
    },
    [deviceId],
  );

  const approvePending = useCallback(async () => {
    if (!pendingApproval) return;
    const req = pendingApproval;
    setPendingApproval(null);
    await approveHandoff(req.handoff_id);
    incomingRef.current?.(req.payload);
  }, [pendingApproval]);

  const rejectPending = useCallback(async () => {
    if (!pendingApproval) return;
    const id = pendingApproval.handoff_id;
    setPendingApproval(null);
    await rejectHandoff(id);
  }, [pendingApproval]);

  const setRoomAutoSwitch = useCallback(async (targetRoom: string, targetId: string | undefined, enabled: boolean) => {
    const rule: RoomAutoHandoffRule = {
      room: targetRoom,
      target_id: targetId,
      primary_target_id: targetId,
      auto_switch: enabled,
    };
    setProximityRules((prev) => [...prev.filter((r) => r.room !== targetRoom), rule]);
    setProximitySuggestion((prev) => (prev && prev.room === targetRoom ? { ...prev, auto_switch: enabled } : prev));
    await saveProximityRule(rule);
  }, []);

  return {
    deviceId,
    connected,
    targets,
    groups,
    activeSession,
    pendingApproval,
    proximitySuggestion,
    proximityRules,
    liveActivities,
    wsClipboard,
    togetherState,
    lastAck,
    refreshTargets,
    sendHandoff,
    sendControl,
    pullHere,
    approvePending,
    rejectPending,
    dismissProximity: () => setProximitySuggestion(null),
    setRoomAutoSwitch,
    disconnectSession: () => setActiveSession(null),
  };
}
