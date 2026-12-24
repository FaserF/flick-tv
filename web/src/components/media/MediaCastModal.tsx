import { useState } from "react";
import { X, Cast, Link2, QrCode, Tv } from "lucide-react";
import { approveTvQrCode, createPassQr, mintSignedCastUrl } from "../../media/mediaHubApi";
import { useMediaPlayer } from "../../media/MediaPlayerContext";

export function MediaCastModal() {
  const mp = useMediaPlayer();
  const [includeVirtual, setIncludeVirtual] = useState(false);
  const [signedUrl, setSignedUrl] = useState<string | null>(null);
  const [passQr, setPassQr] = useState<string | null>(null);
  const [tvCode, setTvCode] = useState("");
  const [feedback, setFeedback] = useState<string | null>(null);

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

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4 backdrop-blur-sm">
      <div className="w-full max-w-lg space-y-4 rounded-2xl border border-white/15 bg-[#101018] p-5 text-xs text-zinc-100 shadow-2xl">
        <div className="flex items-center justify-between">
          <h3 className="flex items-center gap-2 text-sm font-semibold"><Cast className="h-4 w-4 text-emerald-400" /> Cast, AirPlay &amp; Device Pairing</h3>
          <button type="button" onClick={() => mp.setCastModalOpen(false)} aria-label="Close cast modal" className="rounded p-1 hover:bg-white/10"><X className="h-4 w-4" /></button>
        </div>

        <label className="flex items-center gap-2 rounded-xl bg-white/5 px-3 py-2">
          <input type="checkbox" checked={includeVirtual} onChange={(e) => setIncludeVirtual(e.target.checked)} />
          <span>Show virtual Home Assistant media players</span>
        </label>

        <div className="grid gap-2 sm:grid-cols-2">
          <button type="button" onClick={() => void handleMintUrl()} className="flex items-center justify-center gap-1.5 rounded-xl bg-white/10 px-3 py-2 font-medium hover:bg-white/20">
            <Link2 className="h-3.5 w-3.5" /> Mint Signed Cast URL
          </button>
          <button type="button" onClick={() => void handleCreatePass()} className="flex items-center justify-center gap-1.5 rounded-xl bg-white/10 px-3 py-2 font-medium hover:bg-white/20">
            <QrCode className="h-3.5 w-3.5" /> Show PassSender QR
          </button>
        </div>

        {signedUrl && (
          <div className="break-all rounded-lg bg-black/40 p-2 font-mono text-[11px] text-emerald-300">{signedUrl}</div>
        )}

        {passQr && (
          <div className="flex justify-center rounded-xl bg-white p-3">
            <img src={`data:image/png;base64,${passQr}`} alt="Pass QR" className="h-40 w-40" />
          </div>
        )}

        <div className="space-y-2 rounded-xl bg-white/5 p-3">
          <div className="flex items-center gap-1.5 font-semibold"><Tv className="h-3.5 w-3.5 text-emerald-300" /> Approve TV QR Sign-In</div>
          <div className="flex gap-2">
            <input
              type="text"
              value={tvCode}
              onChange={(e) => setTvCode(e.target.value.toUpperCase())}
              placeholder="Enter TV code (e.g. ABCD-1234)"
              className="flex-1 rounded-lg border border-white/10 bg-black/40 px-2.5 py-1.5 font-mono text-xs"
            />
            <button type="button" onClick={() => void handleApproveTv()} className="rounded-lg bg-emerald-500 px-3 py-1.5 font-semibold text-zinc-950">
              Approve
            </button>
          </div>
        </div>

        {feedback && <div role="status" className="rounded-lg bg-emerald-500/10 px-3 py-2 text-emerald-200">{feedback}</div>}
      </div>
    </div>
  );
}
