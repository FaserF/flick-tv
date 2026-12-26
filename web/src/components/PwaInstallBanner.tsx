import { useEffect, useState } from "react";
import { Download, X } from "lucide-react";
import { APP_IDENTITY } from "../config/appIdentity";

const DISMISS_STORAGE_ID = "shl_pwa_banner_dismissed_v1";

interface BeforeInstallPromptEvent extends Event {
  prompt: () => Promise<void>;
  userChoice: Promise<{ outcome: "accepted" | "dismissed" }>;
}

export function isIngressContext(): boolean {
  if (typeof window === "undefined") return false;
  return window.location.pathname.includes("/api/hassio_ingress/") || window.self !== window.top;
}

export function isStandalonePwa(): boolean {
  if (typeof window === "undefined") return false;
  const nav = window.navigator as Navigator & { standalone?: boolean };
  return (
    window.matchMedia?.("(display-mode: standalone)")?.matches === true ||
    window.matchMedia?.("(display-mode: window-controls-overlay)")?.matches === true ||
    nav.standalone === true
  );
}

function isIosSafari(): boolean {
  if (typeof navigator === "undefined") return false;
  const ua = navigator.userAgent;
  return /iphone|ipad|ipod/i.test(ua) && /safari/i.test(ua) && !/crios|fxios|edgios/i.test(ua);
}

function readDismissed(): boolean {
  try {
    return window.localStorage.getItem(DISMISS_STORAGE_ID) === "1";
  } catch {
    return false;
  }
}

function persistDismissed(): void {
  try {
    window.localStorage.setItem(DISMISS_STORAGE_ID, "1");
  } catch {
    // ignore storage errors
  }
}

export function PwaInstallBanner() {
  const [deferred, setDeferred] = useState<BeforeInstallPromptEvent | null>(null);
  const [dismissed, setDismissed] = useState(readDismissed);
  const iosHint = isIosSafari() && !isStandalonePwa() && !isIngressContext() && !dismissed;

  useEffect(() => {
    if (isIngressContext() || isStandalonePwa() || dismissed) return;
    const handler = (event: Event) => {
      event.preventDefault();
      setDeferred(event as BeforeInstallPromptEvent);
    };
    window.addEventListener("beforeinstallprompt", handler);
    return () => window.removeEventListener("beforeinstallprompt", handler);
  }, [dismissed]);

  if ((!deferred && !iosHint) || dismissed || isIngressContext() || isStandalonePwa()) return null;

  const handleInstall = async () => {
    if (!deferred) return;
    await deferred.prompt();
    const choice = await deferred.userChoice;
    if (choice.outcome === "accepted") {
      setDeferred(null);
    } else {
      persistDismissed();
      setDismissed(true);
    }
  };

  const handleDismiss = () => {
    persistDismissed();
    setDismissed(true);
  };

  return (
    <div className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 py-2 text-xs text-[var(--faserf-text)] backdrop-blur-xl">
      <div className="flex min-w-0 items-center gap-2.5">
        <Download className="h-4 w-4 shrink-0 text-[var(--faserf-accent)]" />
        <span className="truncate">
          {iosHint && !deferred
            ? `Install ${APP_IDENTITY.displayName}: tap Share → "Add to Home Screen".`
            : `Install ${APP_IDENTITY.displayName} as an app for offline shell & quick launch.`}
        </span>
      </div>
      <div className="flex shrink-0 items-center gap-1.5">
        {deferred && (
          <button
            type="button"
            onClick={() => void handleInstall()}
            className="min-h-[34px] rounded-full bg-[var(--faserf-accent)] px-3.5 font-semibold text-on-accent transition hover:brightness-110"
          >
            Install
          </button>
        )}
        <button
          type="button"
          aria-label="Dismiss install banner"
          onClick={handleDismiss}
          className="grid min-h-[34px] min-w-[34px] place-items-center rounded-full text-[var(--faserf-text-muted)] transition hover:bg-[var(--faserf-glass-surface-3)] hover:text-[var(--faserf-text)]"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>
    </div>
  );
}
