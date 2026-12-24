import { apiJson, apiUrl } from "./api";
import type { ChatMessageDTO, ChatThreadDTO, ThreadActionResponse } from "./chatTypes";

export async function fetchChatThreads(): Promise<ChatThreadDTO[]> {
  try {
    const res = await apiJson<{ threads?: ChatThreadDTO[] }>("/api/v1/chats/threads");
    return res.threads ?? [];
  } catch {
    const res = await apiJson<{ threads?: ChatThreadDTO[] }>("/api/v1/threads");
    return res.threads ?? [];
  }
}

export async function fetchThreadMessages(
  threadId: string,
  limit = 50,
): Promise<{ thread: ChatThreadDTO | null; messages: ChatMessageDTO[] }> {
  try {
    const res = await apiJson<{ thread?: ChatThreadDTO; messages?: ChatMessageDTO[] }>(
      `/api/v1/chats/threads/${encodeURIComponent(threadId)}/messages?limit=${limit}`,
    );
    return { thread: res.thread ?? null, messages: res.messages ?? [] };
  } catch {
    const res = await apiJson<{ thread?: ChatThreadDTO; messages?: ChatMessageDTO[] }>(
      `/api/v1/threads/${encodeURIComponent(threadId)}/messages?limit=${limit}`,
    );
    return { thread: res.thread ?? null, messages: res.messages ?? [] };
  }
}

export async function sendThreadMessage(
  threadId: string,
  message: string,
  onDraft?: (draftText: string) => void,
): Promise<ChatMessageDTO | null> {
  const url = apiUrl(`/api/v1/chats/threads/${encodeURIComponent(threadId)}/messages?stream=true`);
  const resp = await fetch(url, {
    method: "POST",
    credentials: "same-origin",
    headers: { "Content-Type": "application/json", Accept: "text/event-stream" },
    body: JSON.stringify({ message, stream: true }),
  });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  const ctype = resp.headers.get("content-type") ?? "";
  if (!ctype.includes("text/event-stream") || !resp.body) {
    const data = (await resp.json()) as { assistant_message?: ChatMessageDTO } & ChatMessageDTO;
    return data.assistant_message ?? (data.msg_id ? data : null);
  }
  const reader = resp.body.getReader();
  const decoder = new TextDecoder("utf-8");
  let buf = "";
  let finalMsg: ChatMessageDTO | null = null;
  let currentEvent = "message";
  while (true) {
    const { value, done } = await reader.read();
    if (done) break;
    buf += decoder.decode(value, { stream: true });
    let idx = buf.indexOf("\n");
    while (idx >= 0) {
      const line = buf.slice(0, idx).trim();
      buf = buf.slice(idx + 1);
      if (line.startsWith("event:")) {
        currentEvent = line.slice(6).trim();
      } else if (line.startsWith("data:")) {
        try {
          const parsed = JSON.parse(line.slice(5).trim()) as Record<string, unknown>;
          if (currentEvent === "draft" && typeof parsed.text === "string") onDraft?.(parsed.text);
          if (currentEvent === "message" && parsed.role === "assistant") {
            finalMsg = parsed as unknown as ChatMessageDTO;
          }
          if (currentEvent === "done" && parsed.assistant_message) {
            finalMsg = parsed.assistant_message as ChatMessageDTO;
          }
        } catch {
          // ignore malformed SSE chunk
        }
      }
      idx = buf.indexOf("\n");
    }
  }
  return finalMsg;
}

export async function runThreadAction(
  threadId: string,
  payload: { message_id: string; action_id: string; confirm_token?: string | null },
): Promise<ThreadActionResponse> {
  return apiJson<ThreadActionResponse>(`/api/v1/chats/threads/${encodeURIComponent(threadId)}/actions`, {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export function subscribeThreadStream(handlers: {
  onDraft?: (payload: { thread_id?: string; text?: string }) => void;
  onMessage?: (msg: ChatMessageDTO) => void;
  onActionSync?: (payload: { thread_id?: string; message_id?: string; resolved_by?: string }) => void;
  onPinUpdate?: (payload: { thread_id?: string; pinned_card?: ChatThreadDTO["pinned_card"] }) => void;
}): () => void {
  if (typeof EventSource === "undefined") return () => {};
  const es = new EventSource(apiUrl("/api/v1/chats/threads/stream"), { withCredentials: true });
  const parse = (ev: Event) => {
    try {
      return JSON.parse((ev as MessageEvent).data) as Record<string, unknown>;
    } catch {
      return null;
    }
  };
  es.addEventListener("draft", (ev) => {
    const d = parse(ev);
    if (d) handlers.onDraft?.(d as { thread_id?: string; text?: string });
  });
  es.addEventListener("message", (ev) => {
    const d = parse(ev);
    if (d) handlers.onMessage?.(d as unknown as ChatMessageDTO);
  });
  es.addEventListener("action_sync", (ev) => {
    const d = parse(ev);
    if (d) handlers.onActionSync?.(d as { thread_id?: string; message_id?: string; resolved_by?: string });
  });
  es.addEventListener("pin_update", (ev) => {
    const d = parse(ev);
    if (d) handlers.onPinUpdate?.(d as { thread_id?: string; pinned_card?: ChatThreadDTO["pinned_card"] });
  });
  return () => es.close();
}
