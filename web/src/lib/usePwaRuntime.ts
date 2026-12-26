import { useCallback, useEffect, useRef, useState } from "react";
import {
  FaserfPerformanceEngine,
  NetworkSupervisor,
  OfflineMutationQueue,
  WakeLockManager,
  observeLaunchQueueFiles,
  observeWindowControlsOverlay,
  parseIncomingShareParams,
  registerFaserfSW,
  setAppBadgeCount,
  updateStatusFavicon,
  type IncomingSharePayload,
  type PerformancePreference,
  type WindowControlsOverlayState,
} from "@faserf/pwa-core";

export interface PwaRuntimeState {
  needRefresh: boolean;
  offlineReady: boolean;
  isOnline: boolean;
  secondsToRetry: number;
  queuedCount: number;
  flushingQueue: boolean;
  perfMode: PerformancePreference;
  lowPerfActive: boolean;
  wco: WindowControlsOverlayState;
  incomingShare: IncomingSharePayload | null;
  launchedFiles: File[];
  applyUpdate: () => Promise<void>;
  dismissUpdate: () => void;
  dismissOfflineReady: () => void;
  flushQueue: () => Promise<void>;
  setPerfMode: (mode: PerformancePreference) => void;
  clearIncomingShare: () => void;
  clearLaunchedFiles: () => void;
}

const sharedOfflineQueue = new OfflineMutationQueue({
  appId: "shl",
  maxItems: 50,
  maxRetentionMs: 10 * 60 * 1000,
});

const sharedWakeLock = new WakeLockManager();

export function getSharedOfflineQueue(): OfflineMutationQueue {
  return sharedOfflineQueue;
}

export function getSharedWakeLock(): WakeLockManager {
  return sharedWakeLock;
}

export function usePwaRuntime(options: {
  unreadCount?: number;
  keepAwakeReason?: string | null;
  healthCheck?: () => Promise<boolean>;
}): PwaRuntimeState {
  const { unreadCount = 0, keepAwakeReason = null, healthCheck } = options;
  const [needRefresh, setNeedRefresh] = useState(false);
  const [offlineReady, setOfflineReady] = useState(false);
  const [isOnline, setIsOnline] = useState(() => (typeof navigator !== "undefined" ? navigator.onLine : true));
  const [secondsToRetry, setSecondsToRetry] = useState(15);
  const [queuedCount, setQueuedCount] = useState(() => sharedOfflineQueue.count());
  const [flushingQueue, setFlushingQueue] = useState(false);
  const [perfMode, setPerfModeState] = useState<PerformancePreference>("intelligent");
  const [lowPerfActive, setLowPerfActive] = useState(false);
  const [wco, setWco] = useState<WindowControlsOverlayState>({ visible: false, titlebarRect: null });
  const [incomingShare, setIncomingShare] = useState<IncomingSharePayload | null>(null);
  const [launchedFiles, setLaunchedFiles] = useState<File[]>([]);

  const swUpdateFn = useRef<(() => Promise<void>) | null>(null);
  const perfEngineRef = useRef<FaserfPerformanceEngine | null>(null);

  const flushQueue = useCallback(async () => {
    if (sharedOfflineQueue.count() === 0) return;
    setFlushingQueue(true);
    try {
      await sharedOfflineQueue.flush(async (item) => {
        const res = await fetch(item.url, {
          method: item.method,
          headers: { "Content-Type": "application/json", ...item.headers },
          body: item.data !== undefined ? JSON.stringify(item.data) : undefined,
          credentials: "same-origin",
        });
        return { ok: res.ok, status: res.status };
      });
    } finally {
      setQueuedCount(sharedOfflineQueue.count());
      setFlushingQueue(false);
    }
  }, []);

  useEffect(() => {
    const handle = registerFaserfSW({
      onNeedRefresh: (detail) => {
        swUpdateFn.current = detail.update;
        setNeedRefresh(true);
      },
      onOfflineReady: () => setOfflineReady(true),
    });
    if (!swUpdateFn.current) swUpdateFn.current = handle.update;

    const supervisor = new NetworkSupervisor({
      probe: async () => {
        if (healthCheck) return healthCheck();
        const r = await fetch("./api/health", { credentials: "same-origin" });
        return r.ok;
      },
      onStatusChange: (snap) => {
        const online = snap.status === "online";
        setIsOnline(online);
        setSecondsToRetry(snap.secondsToRetry);
        updateStatusFavicon(snap.status, snap.isRetrying);
      },
      onReconnect: () => {
        void flushQueue();
      },
    });
    supervisor.start();

    const engine = new FaserfPerformanceEngine({
      initialPreference: "intelligent",
      onChange: (lowPerf) => setLowPerfActive(lowPerf),
    });
    perfEngineRef.current = engine;
    engine.start();

    const stopWco = observeWindowControlsOverlay(setWco);
    const share = parseIncomingShareParams(window.location.search);
    if (share) setIncomingShare(share);
    observeLaunchQueueFiles((files) => setLaunchedFiles((prev) => [...prev, ...files]));

    const onQueueUpdate = () => setQueuedCount(sharedOfflineQueue.count());
    const onSwMessage = (ev: MessageEvent) => {
      if (ev.data?.type === "FASERF_SYNC_FLUSH") void flushQueue();
    };
    window.addEventListener("faserf:offline_queue_updated", onQueueUpdate);
    navigator.serviceWorker?.addEventListener?.("message", onSwMessage);

    return () => {
      supervisor.stop();
      engine.stop();
      stopWco();
      window.removeEventListener("faserf:offline_queue_updated", onQueueUpdate);
      navigator.serviceWorker?.removeEventListener?.("message", onSwMessage);
    };
  }, [flushQueue, healthCheck]);

  useEffect(() => {
    void setAppBadgeCount(unreadCount);
  }, [unreadCount]);

  useEffect(() => {
    if (keepAwakeReason) {
      void sharedWakeLock.acquire(keepAwakeReason);
      return () => {
        void sharedWakeLock.release(keepAwakeReason);
      };
    }
    return undefined;
  }, [keepAwakeReason]);

  const applyUpdate = useCallback(async () => {
    if (swUpdateFn.current) {
      await swUpdateFn.current();
    } else {
      window.location.reload();
    }
  }, []);

  const setPerfMode = useCallback((mode: PerformancePreference) => {
    setPerfModeState(mode);
    perfEngineRef.current?.setPreference(mode);
  }, []);

  return {
    needRefresh,
    offlineReady,
    isOnline,
    secondsToRetry,
    queuedCount,
    flushingQueue,
    perfMode,
    lowPerfActive,
    wco,
    incomingShare,
    launchedFiles,
    applyUpdate,
    dismissUpdate: () => setNeedRefresh(false),
    dismissOfflineReady: () => setOfflineReady(false),
    flushQueue,
    setPerfMode,
    clearIncomingShare: () => setIncomingShare(null),
    clearLaunchedFiles: () => setLaunchedFiles([]),
  };
}
