export type NotificationSource = 'native' | 'ha' | 'redroid' | 'windows' | 'hub' | 'wellbeing' | 'system';
export type NotificationAccessMode = 'read_only' | 'full_access';

export interface NotificationSourceCapabilities {
  access_mode: NotificationAccessMode;
  can_dismiss_remote: boolean;
  can_inline_reply: boolean;
  can_execute_actions: boolean;
  can_mark_read: boolean;
  can_configure?: boolean;
}
export type TriageTier = 'silent' | 'ambient' | 'normal' | 'digest' | 'urgent' | 'critical';
export type SyncState = 'active' | 'ai_digest' | 'snoozed' | 'dismissed_ai' | 'dismissed_user';
export type EscalationTier = 'ambient' | 'standard' | 'nagging' | 'critical_overlay';
export type EscalationPreset = 'default' | 'shorts_aggressive' | 'eye_care_firm' | 'stand_up_gentle_to_firm';
export type NotificationTab = 'active' | 'digest' | 'snoozed' | 'dismissed';
export type WellbeingKind = 'stand_up' | 'eye_care_20_20_20' | 'hydration_stretch' | 'shorts_limit';

export interface NotifyAction {
  id: string;
  label: string;
  url?: string;
  callback_url?: string;
  callback_data?: string;
  destructive?: boolean;
  undo?: boolean;
  is_inline_reply?: boolean;
  reply_hint?: string;
  semantic_action?: string;
  copy_text?: string;
}

export interface EscalationSpec {
  tier: EscalationTier;
  preset: EscalationPreset;
  step_index: number;
  snooze_count: number;
  max_snoozes: number;
  hold_to_dismiss_ms: number;
  reprompt_after_s: number;
  require_ack: boolean;
}

export interface ProgressSegment {
  length: number;
  color_hex?: string;
}

export interface LiveCardSpec {
  progress?: number | null;
  eta_text?: string;
  status_text?: string;
  checklist?: Array<{ id: string; label: string; checked: boolean }>;
  undo_action_id?: string;
}

export interface AiDraftReplySpec {
  text: string;
  confidence?: number;
  context_summary?: string;
  model_tier?: string;
}

export interface AiReflexPromptSpec {
  pattern_id: string;
  question: string;
  proposed_action: string;
}

export interface NotificationEnvelope {
  id: string;
  replace_tag?: string;
  dismiss_id?: string;
  clear_notification?: boolean;
  thread_id?: string;
  topic: string;
  snooze_topic?: string;
  title?: string;
  message: string;
  badge?: string;
  occurrence_count?: number;
  triage_tier: TriageTier;
  silent?: boolean;
  accent_hex?: string;
  media_url?: string;
  duration_s?: number;
  timestamp_ms?: number;
  source?: NotificationSource;
  source_device_id?: string;
  source_package?: string;
  source_plugin_id?: string;
  source_capabilities?: NotificationSourceCapabilities | null;
  mesh_dedup_key?: string;
  origin_os_keys?: Record<string, string>;
  sync_state?: SyncState;
  dismissed_at_ms?: number;
  dismissed_expires_at_ms?: number;
  actions?: NotifyAction[];
  live_card?: LiveCardSpec | null;
  ai_draft_reply?: AiDraftReplySpec | null;
  ai_reflex_prompt?: AiReflexPromptSpec | null;
  escalation?: EscalationSpec | null;
  progress_segments?: ProgressSegment[];
}

export interface WellbeingState {
  kind: WellbeingKind;
  enabled: boolean;
  interval_minutes: number;
  elapsed_minutes: number;
  snooze_until_ms: number;
  escalation: EscalationSpec;
}
