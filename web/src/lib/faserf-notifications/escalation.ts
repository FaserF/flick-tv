import type { EscalationPreset, EscalationSpec, EscalationTier } from './types';

interface PresetConfig {
  maxSnoozes: number;
  repromptSeconds: number[];
  holdMs: number;
  startsAt: EscalationTier;
  requireAck: boolean;
}

const PRESETS: Record<EscalationPreset, PresetConfig> = {
  default: { maxSnoozes: 3, repromptSeconds: [600, 300, 180], holdMs: 0, startsAt: 'standard', requireAck: false },
  shorts_aggressive: { maxSnoozes: 1, repromptSeconds: [120, 60, 45], holdMs: 3000, startsAt: 'nagging', requireAck: true },
  eye_care_firm: { maxSnoozes: 2, repromptSeconds: [300, 180, 90], holdMs: 2000, startsAt: 'standard', requireAck: true },
  stand_up_gentle_to_firm: { maxSnoozes: 3, repromptSeconds: [480, 240, 120], holdMs: 1500, startsAt: 'ambient', requireAck: false },
};

const NEXT_TIER: Record<EscalationTier, EscalationTier> = {
  ambient: 'standard',
  standard: 'nagging',
  nagging: 'critical_overlay',
  critical_overlay: 'critical_overlay',
};

export function createEscalation(preset: EscalationPreset = 'default'): EscalationSpec {
  const cfg = PRESETS[preset];
  return {
    tier: cfg.startsAt,
    preset,
    step_index: 0,
    snooze_count: 0,
    max_snoozes: cfg.maxSnoozes,
    hold_to_dismiss_ms: cfg.startsAt === 'critical_overlay' ? cfg.holdMs : 0,
    reprompt_after_s: cfg.repromptSeconds[0] ?? 300,
    require_ack: cfg.requireAck && cfg.startsAt === 'critical_overlay',
  };
}

export function escalateStep(current: EscalationSpec): EscalationSpec {
  const cfg = PRESETS[current.preset] ?? PRESETS.default;
  const tier = NEXT_TIER[current.tier];
  const nextStep = current.step_index + 1;
  return {
    ...current,
    tier,
    step_index: nextStep,
    hold_to_dismiss_ms: tier === 'critical_overlay' ? cfg.holdMs : 0,
    reprompt_after_s: cfg.repromptSeconds[Math.min(nextStep, cfg.repromptSeconds.length - 1)] ?? 60,
    require_ack: cfg.requireAck && tier === 'critical_overlay',
  };
}

export function snoozeEscalation(current: EscalationSpec): EscalationSpec {
  const cfg = PRESETS[current.preset] ?? PRESETS.default;
  const nextSnooze = current.snooze_count + 1;
  if (nextSnooze > cfg.maxSnoozes) {
    return {
      ...current,
      tier: 'critical_overlay',
      snooze_count: nextSnooze,
      step_index: current.step_index + 1,
      hold_to_dismiss_ms: cfg.holdMs,
      require_ack: cfg.requireAck,
    };
  }
  return {
    ...current,
    snooze_count: nextSnooze,
    reprompt_after_s: cfg.repromptSeconds[Math.min(nextSnooze - 1, cfg.repromptSeconds.length - 1)] ?? 300,
  };
}

export function canSnooze(spec: EscalationSpec): boolean {
  return spec.snooze_count < spec.max_snoozes;
}
