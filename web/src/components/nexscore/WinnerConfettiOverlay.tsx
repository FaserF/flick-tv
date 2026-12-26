// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { prefersReducedMotion } from "../../lib/nexscore/sfx";

interface ConfettiPiece {
  left: number;
  delay: number;
  duration: number;
  size: number;
  color: string;
  rotate: number;
}

const COLORS = ["bg-pink-500", "bg-cyan-400", "bg-yellow-400", "bg-emerald-400", "bg-purple-500", "bg-rose-500"];

export function WinnerConfettiOverlay({
  active,
  onDone,
}: {
  active: boolean;
  onDone?: () => void;
}) {
  const [pieces, setPieces] = useState<ConfettiPiece[]>([]);

  useEffect(() => {
    if (!active || prefersReducedMotion()) {
      setPieces([]);
      if (active) {
        const doneTimer = window.setTimeout(() => onDone?.(), 100);
        return () => window.clearTimeout(doneTimer);
      }
      return;
    }
    const list = Array.from({ length: 36 }).map(() => ({
      left: Math.random() * 100,
      delay: Math.random() * 0.8,
      duration: 2.0 + Math.random() * 1.8,
      size: 6 + Math.random() * 7,
      color: COLORS[Math.floor(Math.random() * COLORS.length)],
      rotate: Math.random() * 360,
    }));
    setPieces(list);
    const doneTimer = window.setTimeout(() => {
      setPieces([]);
      onDone?.();
    }, 3600);
    return () => window.clearTimeout(doneTimer);
  }, [active, onDone]);

  if (!active || pieces.length === 0) return null;

  const content = (
    <div aria-hidden="true" className="pointer-events-none fixed inset-0 z-50 overflow-hidden">
      <style>{`@keyframes nx-confetti-fall{0%{transform:translateY(-5vh) rotate(0deg);opacity:1}100%{transform:translateY(105vh) rotate(720deg);opacity:0}}`}</style>
      {pieces.map((p, idx) => (
        <div
          key={idx}
          className={`absolute rounded-sm ${p.color}`}
          style={{
            left: `${p.left}%`,
            top: "-5%",
            width: `${p.size}px`,
            height: `${p.size * 0.6}px`,
            animation: `nx-confetti-fall ${p.duration}s linear ${p.delay}s forwards`,
            transform: `rotate(${p.rotate}deg)`,
          }}
        />
      ))}
    </div>
  );

  if (typeof document !== "undefined") {
    return createPortal(content, document.body);
  }
  return content;
}
