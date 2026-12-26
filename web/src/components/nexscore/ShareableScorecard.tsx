// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Download, Share2, X } from "lucide-react";

export function ShareableScorecard({
  open,
  title,
  scores,
  onClose,
}: {
  open: boolean;
  title: string;
  scores: Array<{ name: string; score: number }>;
  onClose: () => void;
}) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  useEffect(() => {
    if (!open || !canvasRef.current) return;
    const canvas = canvasRef.current;
    const ctx = canvas.getContext("2d");
    if (!ctx) return;
    const cs = typeof window !== "undefined" ? window.getComputedStyle(document.documentElement) : null;
    const tok = (name: string, fallback: string) => cs?.getPropertyValue(name).trim() || fallback;
    const w = canvas.width;
    const h = canvas.height;
    const grad = ctx.createLinearGradient(0, 0, w, h);
    grad.addColorStop(0, tok("--faserf-bg", "oklch(0.141 0.005 286)"));
    grad.addColorStop(1, tok("--faserf-surface-2", "oklch(0.21 0.006 286)"));
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, w, h);

    ctx.fillStyle = tok("--faserf-accent", "oklch(0.72 0.14 235)");
    ctx.font = "bold 22px sans-serif";
    ctx.fillText("NexScore Match Result", 24, 42);
    ctx.fillStyle = tok("--faserf-text", "oklch(0.985 0 0)");
    ctx.font = "600 18px sans-serif";
    ctx.fillText(title, 24, 70);

    const sorted = [...scores].sort((a, b) => b.score - a.score).slice(0, 8);
    sorted.forEach((row, idx) => {
      const y = 112 + idx * 30;
      ctx.fillStyle = idx === 0 ? tok("--faserf-warn", "oklch(0.79 0.16 75)") : tok("--faserf-text-muted", "oklch(0.712 0.012 286)");
      ctx.font = idx === 0 ? "bold 16px sans-serif" : "15px sans-serif";
      ctx.fillText(`#${idx + 1} ${row.name}`, 28, y);
      ctx.textAlign = "right";
      ctx.fillText(String(row.score), w - 28, y);
      ctx.textAlign = "left";
    });

    ctx.fillStyle = tok("--faserf-text-subtle", "oklch(0.64 0.012 286)");
    ctx.font = "12px sans-serif";
    ctx.fillText(new Date().toISOString().slice(0, 16).replace("T", " "), 24, h - 18);
  }, [open, title, scores]);

  if (!open) return null;

  const handleDownload = () => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    try {
      const url = canvas.toDataURL("image/png");
      const a = document.createElement("a");
      a.href = url;
      a.download = `nexscore-${title.toLowerCase().replace(/[^a-z0-9]+/g, "-")}.png`;
      a.click();
      setNotice("PNG scorecard downloaded.");
    } catch {
      setNotice("Canvas export unavailable.");
    }
  };

  const handleShare = async () => {
    const text = `${title}: ${scores.map((s) => `${s.name} ${s.score}`).join(" · ")}`;
    try {
      if (typeof navigator !== "undefined" && typeof navigator.share === "function") {
        await navigator.share({ title: `NexScore: ${title}`, text });
        setNotice("Shared!");
        return;
      }
      await navigator?.clipboard?.writeText?.(text);
      setNotice("Summary copied to clipboard.");
    } catch {
      setNotice("Share cancelled or unavailable.");
    }
  };

  const content = (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Shareable scorecard"
      className="fixed inset-0 z-50 flex items-center justify-center bg-bg/80 p-4 backdrop-blur-sm"
    >
      <div className="w-full max-w-md space-y-3 rounded-2xl border border-border bg-surface p-4 shadow-xl">
        <div className="flex items-center justify-between">
          <h2 className="text-sm font-semibold text-text">Shareable Scorecard</h2>
          <button type="button" aria-label="Close scorecard" onClick={onClose} className="rounded-lg p-1 text-text-muted hover:text-text">
            <X className="h-4 w-4" />
          </button>
        </div>
        <canvas ref={canvasRef} width={440} height={360} className="w-full rounded-xl border border-border" />
        {notice && <p className="text-xs text-accent-text">{notice}</p>}
        <div className="flex gap-2">
          <button type="button" onClick={handleDownload} className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl bg-accent py-2 text-xs font-semibold text-on-accent hover:bg-accent-hover">
            <Download className="h-3.5 w-3.5" /> Export PNG
          </button>
          <button type="button" onClick={() => void handleShare()} className="inline-flex flex-1 items-center justify-center gap-1.5 rounded-xl border border-border bg-bg/70 py-2 text-xs font-semibold text-text hover:bg-surface-2">
            <Share2 className="h-3.5 w-3.5" /> Share
          </button>
        </div>
      </div>
    </div>
  );

  if (typeof document !== "undefined") {
    return createPortal(content, document.body);
  }
  return content;
}
