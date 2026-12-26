import { useEffect, useId, useState } from "react";
import { createPortal } from "react-dom";
import { X, Cast, Link2, QrCode, Tv } from "lucide-react";
import { approveTvQrCode, createPassQr, mintSignedCastUrl } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";

export function MediaCastModal() {
  const mp = useMediaPlayer();
  const [includeVirtual, setIncludeVirtual] = useState(false);
  const [signedUrl, setSignedUrl] = useState<string | null>(null);
  const [passQr, setPassQr] = useState<string | null>(null);
  const [tvCode, setTvCode] = useState("");
  const titleId = useId();
  const [feedback, setFeedback] = useState<string | null>(null);

  useEffect(() => {
    if (!mp.castModalOpen) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === "Escape") mp.setCastModalOpen(false);
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, [mp.castModalOpen, mp.setCastModalOpen]);

  if (!mp.castModalOpen) return null;

  const handleMintUrl = async () => {
    if (!mp.currentTrack) return;
    try {
      const res = await mintSignedCastUrl({
        title: mp.currentTrack.title,
        stream_url: mp.currentTrack.stream_url ?? "",
        artwork: mp.currentTrack.artwork,
      });
      setSignedUrl(res.url ?? null);
      setFeedback(res.url ? "Signed remote cast URL generated." : res.error || "Failed to generate URL.");
    } catch {
      setFeedback("Signed URL endpoint unavailable.");
    }
  };

  const handleCreatePass = async () => {
    try {
      const res = await createPassQr();
      setPassQr(res.qr_png_base64 ?? null);
      setFeedback(res.uri ? "Scan this Pass QR from your mobile app." : "Could not create Pass QR.");
    } catch {
      setFeedback("Pass QR requires admin authentication.");
    }
  };

  const handleApproveTv = async () => {
    if (!tvCode.trim()) return;
    try {
      const res = await approveTvQrCode(tvCode.trim());
      setFeedback(res.ok ? "TV sign-in approved." : "Approval failed.");
      if (res.ok) setTvCode("");
    } catch {
      setFeedback("Could not approve TV code.");
    }
  };

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby={titleId}
      onClick={() => mp.setCastModalOpen(false)}
      className="fixed inset-0 z-50 flex items-center justify-center bg-[var(--faserf-overlay,rgba(0,0,0,0.6))] p-4 backdrop-blur-sm"
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-lg space-y-4 rounded-2xl border border-[var(--faserf-border-strong)] bg-[var(--faserf-surface)] p-5 text-xs text-[var(--faserf-text)] shadow-2xl"
      >
        <div className="flex items-center justify-between">
          <h3 id={titleId} className="flex items-center gap-2 text-sm font-semibold"><Cast className="h-4 w-4 text-emerald-400" /> Cast, AirPlay &amp; Device Pairing</h3>
          <button type="button" onClick={() => mp.setCastModalOpen(false)} aria-label="Close cast modal" className="rounded p-1 hover:bg-[var(--faserf-surface-2)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--faserf-accent)]"><X className="h-4 w-4" /></button>
        </div>

        <label className="flex items-center gap-2 rounded-xl bg-surface-2/70 px-3 py-2">
          <input type="checkbox" checked={includeVirtual} onChange={(e) => setIncludeVirtual(e.target.checked)} />
          <span>Show virtual Home Assistant media players</span>
        </label>

        <div className="grid gap-2 sm:grid-cols-2">
          <button type="button" onClick={() => void handleMintUrl()} className="flex items-center justify-center gap-1.5 rounded-xl bg-surface-2 px-3 py-2 font-medium hover:bg-surface-3">
            <Link2 className="h-3.5 w-3.5" /> Mint Signed Cast URL
          </button>
          <button type="button" onClick={() => void handleCreatePass()} className="flex items-center justify-center gap-1.5 rounded-xl bg-surface-2 px-3 py-2 font-medium hover:bg-surface-3">
            <QrCode className="h-3.5 w-3.5" /> Show PassSender QR
          </button>
        </div>

        {signedUrl && (
          <div className="break-all rounded-lg bg-overlay/60 p-2 font-mono text-[11px] text-ok">{signedUrl}</div>
        )}

        {passQr && (
          <div className="flex justify-center rounded-xl bg-white p-3">
            <img src={`data:image/png;base64,${passQr}`} alt="Pass QR" className="h-40 w-40" />
          </div>
        )}

        <div className="space-y-2 rounded-xl bg-surface-2/70 p-3">
          <div className="flex items-center gap-1.5 font-semibold"><Tv className="h-3.5 w-3.5 text-ok" /> Approve TV QR Sign-In</div>
          <div className="flex gap-2">
            <input
              type="text"
              value={tvCode}
              onChange={(e) => setTvCode(e.target.value.toUpperCase())}
              placeholder="Enter TV code (e.g. ABCD-1234)"
              className="flex-1 rounded-lg border border-border bg-overlay/60 px-2.5 py-1.5 font-mono text-xs"
            />
            <button type="button" onClick={() => void handleApproveTv()} className="rounded-lg bg-emerald-500 px-3 py-1.5 font-semibold text-on-accent">
              Approve
            </button>
          </div>
        </div>

        {feedback && <div role="status" className="rounded-lg bg-emerald-500/10 px-3 py-2 text-ok">{feedback}</div>}
      </div>
    </div>,
    document.body,
  );
}
