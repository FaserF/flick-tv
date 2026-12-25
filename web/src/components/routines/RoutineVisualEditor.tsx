// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { RoutineStepCard } from "@faserf/addon-ui";
import { Bell, Clock, Film, Home, Lightbulb, Music, Tv, Zap } from "lucide-react";
import { describeStep, type RoutineRule, type RoutineStepJson } from "./routineModel";

export function stepIcon(stepType: string) {
  switch (stepType) {
    case "cron":
    case "alarm":
    case "wait":
    case "time_window":
      return <Clock className="h-4 w-4" />;
    case "play_media":
    case "eq":
    case "media_cmd":
      return <Music className="h-4 w-4" />;
    case "media_lifecycle":
    case "av_mode":
    case "sponsorblock":
      return <Film className="h-4 w-4" />;
    case "ambilight":
      return <Lightbulb className="h-4 w-4" />;
    case "cast_session":
    case "cast_transfer":
      return <Tv className="h-4 w-4" />;
    case "ha":
      return <Home className="h-4 w-4" />;
    case "notice":
    case "sound":
      return <Bell className="h-4 w-4" />;
    default:
      return <Zap className="h-4 w-4" />;
  }
}

const TRIGGER_QUICK_PICKS: Array<{ label: string; step: RoutineStepJson }> = [
  { label: "+ Video Start", step: { t: "media_lifecycle", k: "STARTED", src: "video" } },
  { label: "+ Schedule 20:00", step: { t: "cron", expr: "20:00" } },
  { label: "+ Cast Connected", step: { t: "cast_session", conn: true } },
  { label: "+ Sleep Timer", step: { t: "sleep_timer" } },
];

const ACTION_QUICK_PICKS: Array<{ label: string; step: RoutineStepJson }> = [
  { label: "+ Play Media", step: { t: "play_media", uri: "radio://morning", mode: "audio", dev: "local" } },
  { label: "+ Ambilight", step: { t: "ambilight", preset: "cinema" } },
  { label: "+ Cast Transfer", step: { t: "cast_transfer", dev: "Living Room TV" } },
  { label: "+ Audio EQ", step: { t: "eq", profile: "cinema" } },
  { label: "+ HA Light", step: { t: "ha", d: "light", s: "turn_on", dev: "area.living_room" } },
  { label: "+ Delay 2s", step: { t: "wait", ms: 2000 } },
  { label: "+ Notice", step: { t: "notice", m: "Routine active" } },
];

export function RoutineVisualEditor({
  rule,
  onSave,
  onCancel,
}: {
  rule: RoutineRule;
  onSave: (updated: RoutineRule) => void;
  onCancel: () => void;
}) {
  const [name, setName] = useState(rule.name);
  const [triggers, setTriggers] = useState<RoutineStepJson[]>(rule.triggers);
  const [conditions, setConditions] = useState<RoutineStepJson[]>(rule.conditions);
  const [actions, setActions] = useState<RoutineStepJson[]>(rule.actions);
  const [exitActions] = useState<RoutineStepJson[]>(rule.exit_actions);

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h2 className="text-lg font-semibold text-[var(--faserf-text)]">Visual Step Builder</h2>
        <div className="flex gap-2">
          <button type="button" onClick={onCancel} className="min-h-[44px] rounded-full border border-[var(--faserf-border)] px-4 text-xs text-[var(--faserf-text)]">
            Cancel
          </button>
          <button
            type="button"
            onClick={() =>
              onSave({ ...rule, name: name.trim() || rule.name, triggers, conditions, actions, exit_actions: exitActions })
            }
            className="min-h-[44px] rounded-full bg-[var(--faserf-accent)] px-4 text-xs font-semibold text-[var(--faserf-bg,#090d16)]"
          >
            Save Routine
          </button>
        </div>
      </div>

      <input
        type="text"
        value={name}
        onChange={(e) => setName(e.target.value)}
        aria-label="Routine Name"
        className="min-h-[44px] w-full rounded-xl border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 text-sm text-[var(--faserf-text)]"
      />

      <section className="space-y-2">
        <div className="text-xs font-semibold uppercase tracking-wide text-[var(--faserf-text-muted)]">When (Triggers)</div>
        <div className="flex gap-2 overflow-x-auto pb-1">
          {TRIGGER_QUICK_PICKS.map((q) => (
            <button
              key={q.label}
              type="button"
              onClick={() => setTriggers((prev) => [...prev, q.step])}
              className="min-h-[38px] shrink-0 whitespace-nowrap rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 text-xs text-[var(--faserf-text)]"
            >
              {q.label}
            </button>
          ))}
        </div>
        {triggers.map((t, idx) => {
          const d = describeStep("trigger", t);
          return (
            <RoutineStepCard
              key={`t-${idx}`}
              role="trigger"
              stepNumber={idx + 1}
              title={d.title}
              summary={d.summary}
              categoryLabel={d.categoryLabel}
              icon={stepIcon(t.t)}
              onDelete={() => setTriggers((prev) => prev.filter((_, i) => i !== idx))}
            />
          );
        })}
      </section>

      {conditions.length > 0 && (
        <section className="space-y-2">
          <div className="text-xs font-semibold uppercase tracking-wide text-[var(--faserf-text-muted)]">Only If (Conditions)</div>
          {conditions.map((c, idx) => {
            const d = describeStep("condition", c);
            return (
              <RoutineStepCard
                key={`c-${idx}`}
                role="condition"
                stepNumber={idx + 1}
                title={d.title}
                summary={d.summary}
                categoryLabel={d.categoryLabel}
                icon={stepIcon(c.t)}
                onDelete={() => setConditions((prev) => prev.filter((_, i) => i !== idx))}
              />
            );
          })}
        </section>
      )}

      <section className="space-y-2">
        <div className="text-xs font-semibold uppercase tracking-wide text-[var(--faserf-text-muted)]">Then (Actions)</div>
        <div className="flex gap-2 overflow-x-auto pb-1">
          {ACTION_QUICK_PICKS.map((q) => (
            <button
              key={q.label}
              type="button"
              onClick={() => setActions((prev) => [...prev, q.step])}
              className="min-h-[38px] shrink-0 whitespace-nowrap rounded-full border border-[var(--faserf-border)] bg-[var(--faserf-surface)] px-3 text-xs text-[var(--faserf-text)]"
            >
              {q.label}
            </button>
          ))}
        </div>
        {actions.map((a, idx) => {
          const d = describeStep("action", a);
          return (
            <RoutineStepCard
              key={`a-${idx}`}
              role="action"
              stepNumber={idx + 1}
              title={d.title}
              summary={d.summary}
              categoryLabel={d.categoryLabel}
              icon={stepIcon(a.t)}
              onDelete={() => setActions((prev) => prev.filter((_, i) => i !== idx))}
            />
          );
        })}
      </section>

      {exitActions.length > 0 && (
        <section className="space-y-2">
          <div className="text-xs font-semibold uppercase tracking-wide text-[var(--faserf-text-muted)]">On Exit</div>
          {exitActions.map((e, idx) => {
            const d = describeStep("exit", e);
            return (
              <RoutineStepCard
                key={`e-${idx}`}
                role="exit"
                stepNumber={idx + 1}
                title={d.title}
                summary={d.summary}
                categoryLabel={d.categoryLabel}
                icon={stepIcon(e.t)}
              />
            );
          })}
        </section>
      )}
    </div>
  );
}
