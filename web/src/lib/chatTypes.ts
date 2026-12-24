export interface InlineActionSpec {
  id: string;
  label: string;
  callback_data?: string;
  copy_text?: string;
  url?: string;
  destructive?: boolean;
}

export interface PinnedCardDTO {
  badge?: string;
  title: string;
  lead?: string;
  metrics?: Array<{ label: string; value: string }>;
  updated_at?: string;
}

export interface ChatThreadDTO {
  thread_id: string;
  title: string;
  topic_slug: string;
  specialist_slug?: string;
  badge?: string;
  persona?: string;
  unread_count?: number;
  rbac_role?: string;
  telegram_topic_id?: number;
  pinned_card?: PinnedCardDTO | null;
  updated_at?: number;
}

export interface ChatMessageDTO {
  msg_id: string;
  thread_id: string;
  role: "user" | "assistant" | "system";
  content: string;
  origin_client_id?: string;
  expandable_details?: string;
  actions?: InlineActionSpec[];
  resolved_by?: string;
  occurrence_count?: number;
  thought_text?: string;
  created_at?: number;
}

export interface ThreadActionResponse {
  ok: boolean;
  requires_confirmation: boolean;
  confirm_token: string | null;
  message: ChatMessageDTO | null;
  resolved_by: string;
}

export const CANONICAL_TOPICS: Array<{ slug: string; title: string; badge: string }> = [
  { slug: "infra", title: "Infra & Ops", badge: "🛡️ Infra" },
  { slug: "code", title: "Code & Architecture", badge: "💻 Code" },
  { slug: "smarthome", title: "Smart Home & Media", badge: "🏠 Smart Home" },
  { slug: "comms", title: "Comms & Office", badge: "📬 Comms & Office" },
  { slug: "qa", title: "QA & Inspection", badge: "🔍 QA" },
  { slug: "finance", title: "Finance, Contracts & Shopping", badge: "💶 Finance" },
  { slug: "devices", title: "Devices & Gaming PC", badge: "🎮 Devices" },
  { slug: "commute", title: "Health, Commute & Weather", badge: "🚆 Mobility & Wetter" },
  { slug: "janitor", title: "Janitor & Self-Healing", badge: "🧹 Janitor" },
  { slug: "assistant", title: "Assistenz & Diverses", badge: "✨ Assistenz" },
];
