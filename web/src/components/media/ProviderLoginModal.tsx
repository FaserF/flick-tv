import { useEffect, useId, useState } from "react";
import { createPortal } from "react-dom";
import { X, Cookie, Globe, KeyRound } from "lucide-react";
import { submitProviderCookieLogin } from "../../media/mediaHubApi";
import { saveVideoAuthSync } from "../../media/videoApi";

export function ProviderLoginModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const titleId = useId();
  const [provider, setProvider] = useState<"spotify" | "youtube_music" | "youtube_oauth">("spotify");
  const [cookie, setCookie] = useState("");
  const [status, setStatus] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [open, onClose]);

  if (!open) return null;

  const handleSubmit = async () => {
    if (!cookie.trim()) return;
    setStatus("Submitting...");
    try {
      if (provider === "youtube_oauth") {
        const res = await saveVideoAuthSync({ token_json: cookie.trim(), sync_across_devices: true });
        setStatus(res.authenticated || res.ok ? "YouTube account synced across devices." : res.error || "Sync failed.");
        if (res.authenticated || res.ok) setCookie("");
        return;
      }
      const res = await submitProviderCookieLogin(provider, cookie.trim());
      setStatus(res.ok ? "Provider session saved." : res.error || "Login failed.");
      if (res.ok) setCookie("");
    } catch {
      setStatus("Could not reach server auth endpoint.");
    }
  };

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={onClose}
      className="fixed inset-0 z-50 flex items-center justify-center bg-[var(--faserf-overlay,rgba(0,0,0,0.6))] p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-md space-y-4 rounded-2xl border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] p-5 text-xs text-[var(--faserf-text)] shadow-2xl"
      >
        <div className="flex items-center justify-between">
          <h3 id={titleId} className="flex items-center gap-2 text-sm font-semibold"><KeyRound className="h-4 w-4 text-emerald-400" /> Connect Music Provider</h3>
          <button type="button" onClick={onClose} aria-label="Close login modal" className="rounded p-1 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"><X className="h-4 w-4" /></button>
        </div>

        <div className="flex gap-2">
          <button type="button" onClick={() => setProvider("spotify")} className={`flex-1 rounded-lg py-1.5 font-medium ${provider === "spotify" ? "bg-emerald-500 text-on-accent" : "bg-surface-2"}`}>
            Spotify
          </button>
          <button type="button" onClick={() => setProvider("youtube_music")} className={`flex-1 rounded-lg py-1.5 font-medium ${provider === "youtube_music" ? "bg-emerald-500 text-on-accent" : "bg-surface-2"}`}>
            YouTube Music
          </button>
          <button type="button" onClick={() => setProvider("youtube_oauth")} className={`flex-1 rounded-lg py-1.5 font-medium ${provider === "youtube_oauth" ? "bg-emerald-500 text-on-accent" : "bg-surface-2"}`}>
            YouTube
          </button>
        </div>

        <div className="space-y-2 rounded-xl bg-surface-2/70 p-3">
          <div className="flex items-center gap-1.5 font-semibold"><Cookie className="h-3.5 w-3.5 text-ok" /> {provider === "youtube_oauth" ? "Cross-Device YouTube OAuth Sync" : "Quick Cookie Import"}</div>
          <p className="text-[11px] text-text-muted">
            {provider === "spotify"
              ? "Paste your sp_dc cookie value."
              : provider === "youtube_oauth"
                ? "Paste your YouTube OAuth Token JSON or session cookie to sync across devices."
                : "Paste your SAPISID / cookie header."}
          </p>
          <textarea
            value={cookie}
            onChange={(e) => setCookie(e.target.value)}
            rows={3}
            placeholder="Paste cookie value here..."
            className="w-full rounded-lg border border-border bg-overlay/60 p-2 font-mono text-[11px]"
          />
          <button type="button" onClick={() => void handleSubmit()} className="w-full rounded-lg bg-emerald-500 py-1.5 font-semibold text-on-accent">
            Save Session
          </button>
        </div>

        <div className="flex flex-wrap gap-2">
          <a href="./api/v1/auth/oidc/login" target="_blank" rel="noreferrer" className="flex items-center gap-1 rounded-lg border border-border-strong bg-surface-2/70 px-3 py-1.5 hover:bg-surface-3/80">
            <Globe className="h-3.5 w-3.5" /> OIDC Sign-In
          </a>
        </div>

        {status && <div role="status" className="rounded-lg bg-surface-2/70 px-3 py-2 text-ok">{status}</div>}
      </div>
    </div>,
    document.body,
  );
}
