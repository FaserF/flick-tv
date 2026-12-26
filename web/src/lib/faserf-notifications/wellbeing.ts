import { createEscalation, escalateStep, snoozeEscalation } from './escalation';
import type { NotificationEnvelope, WellbeingKind, WellbeingState } from './types';

export const DEFAULT_WELLBEING_PRESETS: Record<WellbeingKind, WellbeingState> = {
  stand_up: { kind: 'stand_up', enabled: true, interval_minutes: 50, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('stand_up_gentle_to_firm') },
  eye_care_20_20_20: { kind: 'eye_care_20_20_20', enabled: true, interval_minutes: 20, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('eye_care_firm') },
  hydration_stretch: { kind: 'hydration_stretch', enabled: true, interval_minutes: 75, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('stand_up_gentle_to_firm') },
  shorts_limit: { kind: 'shorts_limit', enabled: true, interval_minutes: 15, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation('shorts_aggressive') },
};

export interface WellbeingTickResult {
  state: WellbeingState;
  envelope: NotificationEnvelope | null;
}

const COPY: Record<WellbeingKind, { title: string; body: string; badge: string }> = {
  stand_up: { title: 'Time to stand up', body: 'Stretch briefly and check your posture.', badge: 'POSTURE' },
  eye_care_20_20_20: { title: '20-20-20 Eye Break', body: 'Look 20 ft away for 20 seconds.', badge: 'EYES' },
  hydration_stretch: { title: 'Hydrate & Stretch', body: 'Drink water and loosen your shoulders.', badge: 'WELLBEING' },
  shorts_limit: { title: 'Shorts limit reached', body: 'Time for a mindful break from short video.', badge: 'SHORTS' },
};

export function evaluateWellbeingTick(state: WellbeingState, deltaMinutes: number, nowMs = Date.now()): WellbeingTickResult {
  if (!state.enabled) return { state, envelope: null };
  const elapsed = Math.max(0, state.elapsed_minutes + Math.max(0, deltaMinutes));
  if (state.snooze_until_ms > nowMs) {
    return { state: { ...state, elapsed_minutes: elapsed }, envelope: null };
  }
  if (elapsed < state.interval_minutes) {
    return { state: { ...state, elapsed_minutes: elapsed }, envelope: null };
  }
  const escalation = state.elapsed_minutes >= state.interval_minutes
    ? escalateStep(state.escalation)
    : createEscalation(state.escalation.preset);
  const nextState: WellbeingState = { ...state, elapsed_minutes: elapsed, escalation };
  const copy = COPY[state.kind];
  const critical = escalation.tier === 'critical_overlay';
  const envelope: NotificationEnvelope = {
    id: `wellbeing_${state.kind}`,
    replace_tag: `wellbeing_${state.kind}`,
    topic: 'wellbeing',
    title: copy.title,
    message: `${copy.body} (${elapsed} min)`,
    badge: copy.badge,
    triage_tier: critical ? 'critical' : escalation.tier === 'nagging' ? 'urgent' : escalation.tier === 'ambient' ? 'ambient' : 'normal',
    silent: escalation.tier === 'ambient',
    source: 'wellbeing',
    timestamp_ms: nowMs,
    escalation,
    live_card: { progress: Math.min(100, Math.round((elapsed / Math.max(1, state.interval_minutes)) * 100)), status_text: `${elapsed}m` },
    actions: [
      { id: `wb:ack:${state.kind}`, label: 'Done', semantic_action: 'mark_done' },
      ...(escalation.snooze_count < escalation.max_snoozes ? [{ id: `wb:snooze:${state.kind}`, label: '5 min', semantic_action: 'snooze' }] : []),
    ],
  };
  return { state: nextState, envelope };
}

export function ackWellbeing(state: WellbeingState): WellbeingState {
  return { ...state, elapsed_minutes: 0, snooze_until_ms: 0, escalation: createEscalation(state.escalation.preset) };
}

export function snoozeWellbeing(state: WellbeingState, snoozeMinutes = 5, nowMs = Date.now()): WellbeingState {
  const esc = snoozeEscalation(state.escalation);
  const until = esc.tier === 'critical_overlay' ? nowMs : nowMs + Math.max(1, snoozeMinutes) * 60_000;
  return { ...state, snooze_until_ms: until, escalation: esc };
}
