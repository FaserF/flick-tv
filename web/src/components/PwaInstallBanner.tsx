import { useEffect, useState } from "react";
import { Download, X } from "lucide-react";
import { APP_IDENTITY } from "../config/appIdentity";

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
  return window.matchMedia?.("(display-mode: standalone)")?.matches === true || nav.standalone === true;
}

export function PwaInstallBanner() {
  const [deferred, setDeferred] = useState<BeforeInstallPromptEvent | null>(null);
  const [dismissed, setDismissed] = useState(false);

  useEffect(() => {
    if (isIngressContext() || isStandalonePwa()) return;
    const handler = (event: Event) => {
      event.preventDefault();
      setDeferred(event as BeforeInstallPromptEvent);
    };
    window.addEventListener("beforeinstallprompt", handler);
    return () => window.removeEventListener("beforeinstallprompt", handler);
  }, []);

  if (!deferred || dismissed || isIngressContext() || isStandalonePwa()) return null;

  const handleInstall = async () => {
    await deferred.prompt();
    const choice = await deferred.userChoice;
    if (choice.outcome === "accepted") setDeferred(null);
    else setDismissed(true);
  };

  return (
    <div className="flex items-center justify-between gap-3 rounded-xl border border-emerald-500/30 bg-emerald-500/10 px-3 py-2 text-xs text-text">
      <div className="flex items-center gap-2">
        <Download className="h-4 w-4 text-emerald-400" />
        <span>Install {APP_IDENTITY.displayName} as an app for offline shell &amp; quick launch.</span>
      </div>
      <div className="flex items-center gap-2">
        <button
          type="button"
          onClick={() => void handleInstall()}
          className="rounded-lg bg-emerald-500 px-2.5 py-1 font-semibold text-on-accent hover:bg-emerald-400"
        >
          Install
        </button>
        <button
          type="button"
          aria-label="Dismiss install banner"
          onClick={() => setDismissed(true)}
          className="rounded-lg p-1 text-text-muted hover:bg-surface-2 hover:text-text"
        >
          <X className="h-3.5 w-3.5" />
        </button>
      </div>
    </div>
  );
}
