/* Ingress-safe Service Worker for Smart Home Launcher Hub PWA (v2 rich push mesh) */
const CACHE_NAME = "smarthome-launcher-hub-v2";
const SHELL_ASSETS = ["./", "./index.html", "./manifest.webmanifest", "./pwa-192.png", "./favicon.png"];

self.addEventListener("install", (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(SHELL_ASSETS).catch(() => undefined)),
  );
  self.skipWaiting();
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys().then((keys) =>
      Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))),
    ),
  );
  self.clients.claim();
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  if (url.pathname.includes("/api/") || url.pathname.includes("/ws") || url.pathname.includes("/api/v1/stream/")) {
    return;
  }
  event.respondWith(
    caches.match(req).then((cached) => {
      const network = fetch(req)
        .then((resp) => {
          if (resp.ok && resp.type === "basic") {
            const copy = resp.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(req, copy)).catch(() => undefined);
          }
          return resp;
        })
        .catch(() => cached || caches.match("./index.html"));
      return cached || network;
    }),
  );
});

function isIconPath(value) {
  return (
    typeof value === "string" &&
    (value.startsWith("./") || value.startsWith("/") || value.startsWith("https://") || value.startsWith("http://"))
  );
}

function normalizePushActions(rawActions) {
  if (!Array.isArray(rawActions)) return [];
  return rawActions.slice(0, 3).map((act) => {
    const id = act && typeof act === "object" ? String(act.action || act.id || "") : "";
    const title = act && typeof act === "object" ? String(act.title || act.label || id) : "";
    const out = { action: id, title };
    if (act && typeof act === "object" && (act.type === "text" || act.is_inline_reply)) {
      out.type = "text";
      if (act.reply_hint || act.placeholder) out.placeholder = String(act.reply_hint || act.placeholder);
    }
    return out;
  });
}

self.addEventListener("push", (event) => {
  let payload = {};
  if (event.data) {
    try {
      payload = event.data.json();
    } catch {
      payload = { title: "Hermes", body: event.data.text() };
    }
  }
  const data = payload.data && typeof payload.data === "object" ? payload.data : {};
  const notificationId = String(payload.id || data.notificationId || data.id || "");
  const tag = String(
    payload.tag ||
      payload.replace_tag ||
      data.tag ||
      data.replace_tag ||
      payload.dismiss_id ||
      data.dismiss_id ||
      notificationId ||
      "hermes-notification",
  );

  if (payload.clear_notification || data.clear_notification) {
    event.waitUntil(
      self.registration
        .getNotifications({ tag })
        .then((list) => Promise.all(list.map((n) => n.close()))),
    );
    return;
  }

  const title = payload.title || "Hermes";
  const image = payload.image || payload.media_url || data.image || data.media_url || undefined;
  const badgeIcon = isIconPath(payload.badge_icon)
    ? payload.badge_icon
    : isIconPath(payload.badge)
      ? payload.badge
      : isIconPath(data.badge_icon)
        ? data.badge_icon
        : "./pwa-192.png";
  const badgeLabel = !isIconPath(payload.badge) && typeof payload.badge === "string"
    ? payload.badge
    : typeof data.badge === "string"
      ? data.badge
      : undefined;
  const isCritical =
    payload.triage_tier === "critical" ||
    (payload.escalation && payload.escalation.tier === "critical_overlay");
  const options = {
    body: payload.body || payload.message || "",
    icon: isIconPath(payload.icon) ? payload.icon : "./pwa-192.png",
    badge: badgeIcon,
    ...(image ? { image } : {}),
    tag,
    renotify: Boolean(payload.tag || payload.replace_tag || data.replace_tag),
    silent: Boolean(payload.silent && !isCritical),
    requireInteraction: Boolean(payload.requireInteraction || isCritical),
    data: {
      url: payload.url || data.url || "./",
      notificationId: notificationId || tag,
      ...(badgeLabel ? { badge: badgeLabel } : {}),
      ...(payload.source ? { source: payload.source } : {}),
      ...data,
    },
    actions: normalizePushActions(payload.actions || data.actions),
  };
  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const data = event.notification.data && typeof event.notification.data === "object"
    ? event.notification.data
    : {};
  const notificationId = String(data.notificationId || data.id || event.notification.tag || "");
  const action = event.action || "";
  const replyText = typeof event.reply === "string" ? event.reply : "";
  const targetUrl = new URL(data.url || "./", self.location.origin).href;
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((clients) => {
      for (const client of clients) {
        if ("focus" in client) {
          client.postMessage({
            type: "hermes.notification_click",
            notificationId,
            action,
            replyText,
          });
          return client.focus();
        }
      }
      if (self.clients.openWindow) {
        return self.clients.openWindow(targetUrl);
      }
      return undefined;
    }),
  );
});
