// SPDX-License-Identifier: GPL-3.0-only
import { useEffect } from "react";
import { createPortal } from "react-dom";
import { Award, X } from "lucide-react";
import type { GamificationAchievement } from "../../lib/nexscore/types";

export function AchievementToast({
  achievement,
  onClose,
}: {
  achievement: GamificationAchievement | null;
  onClose: () => void;
}) {
  useEffect(() => {
    if (!achievement) return;
    const id = window.setTimeout(onClose, 4500);
    return () => window.clearTimeout(id);
  }, [achievement, onClose]);

  if (!achievement) return null;

  const content = (
    <div
      role="status"
      aria-live="polite"
      data-achievement-toast="true"
      className="fixed right-4 bottom-4 z-50 flex max-w-sm items-start gap-3 rounded-2xl border border-amber-400/50 bg-surface p-3.5 shadow-2xl"
    >
      <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-amber-500/20 text-warn">
        <Award className="h-5 w-5" aria-hidden="true" />
      </div>
      <div className="min-w-0 flex-1 text-xs">
        <div className="text-[10px] font-semibold uppercase tracking-wide text-warn">
          Achievement Unlocked · +{achievement.exp_reward} XP
        </div>
        <div className="truncate font-bold text-text">{achievement.title}</div>
        <div className="text-text-muted">{achievement.description}</div>
      </div>
      <button type="button" aria-label="Dismiss achievement toast" onClick={onClose} className="text-text-muted hover:text-text">
        <X className="h-3.5 w-3.5" />
      </button>
    </div>
  );

  if (typeof document !== "undefined") {
    return createPortal(content, document.body);
  }
  return content;
}
