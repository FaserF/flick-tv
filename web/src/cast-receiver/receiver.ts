import { apiFetch } from "../lib/api";
import {
  HANDOFF_CAST_NAMESPACE,
  buildReceiverView,
  extractTokenFromCastMessage,
  extractTokenFromSearch,
  parseReceiverSession,
  type ParsedReceiverView,
} from "./receiverSession";

interface CastFramework {
  framework: {
    CastReceiverContext: {
      getInstance: () => {
        addCustomMessageListener: (
          namespace: string,
          listener: (event: { data: unknown }) => void,
        ) => void;
        start: (options?: Record<string, unknown>) => void;
      };
    };
  };
}

function el<K extends keyof HTMLElementTagNameMap>(
  tag: K,
  className: string,
  text?: string,
): HTMLElementTagNameMap[K] {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function renderReceiverView(root: HTMLElement, view: ParsedReceiverView, previewMode: boolean) {
  root.replaceChildren();
  const shell = el("div", "receiver-shell");
  const header = el("header", "receiver-header");
  const titleWrap = el("div", "receiver-title-wrap");
  titleWrap.append(
    el("h1", "receiver-title", view.title),
    el("p", "receiver-subtitle", view.subtitle),
  );
  const badge = el("span", "receiver-badge", previewMode ? "Preview Mode" : "Cast Live");
  header.append(titleWrap, badge);
  shell.append(header);

  const body = el("main", "receiver-body");

  if (view.view === "music") {
    const card = el("section", "glass-card music-card");
    if (view.safeArtworkUrl) {
      const img = el("img", "music-art");
      img.src = view.safeArtworkUrl;
      img.alt = view.title;
      card.append(img);
    }
    const meta = el("div", "music-meta");
    meta.append(el("div", "music-title", view.title), el("div", "music-sub", view.subtitle));
    if (view.lyrics) meta.append(el("pre", "music-lyrics", view.lyrics));
    card.append(meta);
    body.append(card);
  } else if (view.view === "video" || view.view === "cameras") {
    const card = el("section", "glass-card media-card");
    if (view.safeStreamUrl) {
      const video = el("video", "media-video");
      video.src = view.safeStreamUrl;
      video.controls = true;
      video.autoplay = true;
      card.append(video);
    } else if (view.safeArtworkUrl) {
      const img = el("img", "media-video");
      img.src = view.safeArtworkUrl;
      img.alt = view.title;
      card.append(img);
    } else {
      card.append(el("p", "empty-text", "Awaiting video stream URL…"));
    }
    body.append(card);
  } else if (view.view === "clipboard") {
    const card = el("section", "glass-card");
    card.append(el("pre", "clip-text", view.clipboardText ?? ""));
    body.append(card);
  } else if (view.entries.length > 0) {
    const grid = el("section", "entry-grid");
    for (const item of view.entries) {
      const row = el("div", "glass-card entry-row");
      const left = el("div", "entry-label", item.label);
      const right = el("div", "entry-right");
      right.append(el("span", "entry-value", item.value));
      if (item.meta) right.append(el("span", "entry-meta", item.meta));
      row.append(left, right);
      grid.append(row);
    }
    body.append(grid);
  } else if (view.safeUrl) {
    const frame = el("iframe", "web-frame");
    frame.src = view.safeUrl;
    frame.title = view.title;
    frame.setAttribute("sandbox", "allow-scripts allow-same-origin allow-forms");
    body.append(frame);
  } else {
    const card = el("section", "glass-card idle-card");
    card.append(
      el("h2", "idle-heading", "Connected to Smart Home Launcher"),
      el("p", "empty-text", "Send media, DBF departures, cameras, Hermes status, or any dashboard from your phone or Web Hub."),
    );
    body.append(card);
  }

  shell.append(body);
  root.append(shell);
}

async function loadSessionByToken(root: HTMLElement, token: string, previewMode: boolean) {
  try {
    const resp = await apiFetch(`./api/v1/handoff/receiver-session/${encodeURIComponent(token)}`);
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
    const data = (await resp.json()) as unknown;
    const session = parseReceiverSession(data);
    renderReceiverView(root, buildReceiverView(session), previewMode);
  } catch {
    renderReceiverView(
      root,
      {
        ...buildReceiverView(null),
        title: "Session unavailable",
        subtitle: "Receiver token expired or backend unreachable",
      },
      previewMode,
    );
  }
}

export function bootstrapCastReceiver() {
  const root = document.getElementById("receiver-root");
  if (!root) return;

  const castGlobal = (window as unknown as { cast?: CastFramework }).cast;
  const hasCastSdk = Boolean(castGlobal?.framework?.CastReceiverContext);
  const queryToken = extractTokenFromSearch(window.location.search);

  renderReceiverView(root, buildReceiverView(null), !hasCastSdk);

  if (queryToken) {
    void loadSessionByToken(root, queryToken, !hasCastSdk);
  }

  if (hasCastSdk && castGlobal) {
    try {
      const ctx = castGlobal.framework.CastReceiverContext.getInstance();
      ctx.addCustomMessageListener(HANDOFF_CAST_NAMESPACE, (event) => {
        const directSession = parseReceiverSession(event.data);
        if (directSession && !extractTokenFromCastMessage(event.data)) {
          renderReceiverView(root, buildReceiverView(directSession), false);
          return;
        }
        const token = extractTokenFromCastMessage(event.data);
        if (token) void loadSessionByToken(root, token, false);
      });
      ctx.start({ disableIdleTimeout: true });
    } catch {
      renderReceiverView(root, buildReceiverView(null), true);
    }
  }
}

if (typeof document !== "undefined") {
  bootstrapCastReceiver();
}
