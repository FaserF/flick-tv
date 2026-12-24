import { useState } from "react";
import { X, Cookie, Globe, KeyRound } from "lucide-react";
import { submitProviderCookieLogin } from "../../media/mediaHubApi";

export function ProviderLoginModal({ open, onClose }: { open: boolean; onClose: () => void }) {
  const [provider, setProvider] = useState<"spotify" | "youtube_music">("spotify");
  const [cookie, setCookie] = useState("");
  const [status, setStatus] = useState<string | null>(null);

  if (!open) return null;

  const handleSubmit = async () => {
    if (!cookie.trim()) return;
    setStatus("Submitting...");
    try {
      const res = await submitProviderCookieLogin(provider, cookie.trim());
      setStatus(res.ok ? "Provider session saved." : res.error || "Login failed.");
      if (res.ok) setCookie("");
    } catch {
      setStatus("Could not reach server auth endpoint.");
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm">
      <div className="w-full max-w-md space-y-4 rounded-2xl border border-white/15 bg-[#101018] p-5 text-xs text-zinc-100 shadow-2xl">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-sm font-semibold"><KeyRound className="h-4 w-4 text-emerald-400" /> Connect Music Provider</h3>
          <button type="button" onClick={onClose} aria-label="Close login modal" className="rounded p-1 hover:bg-white/10"><X className="h-4 w-4" /></button>
        </div>

        <div className="flex gap-2">
          <button type="button" onClick={() => setProvider("spotify")} className={`flex-1 rounded-lg py-1.5 font-medium ${provider === "spotify" ? "bg-emerald-500 text-zinc-950" : "bg-white/10"}`}>
            Spotify
          </button>
          <button type="button" onClick={() => setProvider("youtube_music")} className={`flex-1 rounded-lg py-1.5 font-medium ${provider === "youtube_music" ? "bg-emerald-500 text-zinc-950" : "bg-white/10"}`}>
            YouTube Music
          </button>
        </div>

        <div className="space-y-2 rounded-xl bg-white/5 p-3">
          <div className="flex items-center gap-1.5 font-semibold"><Cookie className="h-3.5 w-3.5 text-emerald-300" /> Quick Cookie Import</div>
          <p className="text-[11px] text-zinc-400">
            {provider === "spotify" ? "Paste your sp_dc cookie value." : "Paste your SAPISID / cookie header."}
          </p>
          <textarea
            value={cookie}
            onChange={(e) => setCookie(e.target.value)}
            rows={3}
            placeholder="Paste cookie value here..."
            className="w-full rounded-lg border border-white/10 bg-black/40 p-2 font-mono text-[11px]"
          />
          <button type="button" onClick={() => void handleSubmit()} className="w-full rounded-lg bg-emerald-500 py-1.5 font-semibold text-zinc-950">
            Save Session
          </button>
        </div>

        <div className="flex flex-wrap gap-2">
          <a href="./api/v1/auth/oidc/login" target="_blank" rel="noreferrer" className="flex items-center gap-1 rounded-lg border border-white/15 bg-white/5 px-3 py-1.5 hover:bg-white/15">
            <Globe className="h-3.5 w-3.5" /> OIDC Sign-In
          </a>
        </div>

        {status && <div role="status" className="rounded-lg bg-white/5 px-3 py-2 text-emerald-300">{status}</div>}
      </div>
    </div>
  );
}
