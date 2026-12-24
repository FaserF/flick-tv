/* Ingress-safe Service Worker for Smart Home Launcher Hub PWA */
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

self.addEventListener("push", (event) => {
  let payload = {};
  if (event.data) {
    try {
      payload = event.data.json();
    } catch {
      payload = { title: "Hermes", body: event.data.text() };
    }
  }
  const title = payload.title || "Hermes";
  const data = payload.data && typeof payload.data === "object" ? payload.data : {};
  const options = {
    body: payload.body || payload.message || "",
    icon: payload.icon || "./pwa-192.png",
    badge: payload.badge || "./pwa-192.png",
    tag: payload.tag || data.replace_tag || data.id || "hermes-notification",
    renotify: Boolean(payload.tag || data.replace_tag),
    data: { url: payload.url || data.url || "./", ...data },
    actions: Array.isArray(payload.actions) ? payload.actions.slice(0, 3) : [],
  };
  event.waitUntil(self.registration.showNotification(title, options));
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  const data = event.notification.data || {};
  const targetUrl = new URL(data.url || "./", self.location.origin).href;
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((clients) => {
      for (const client of clients) {
        if ("focus" in client) {
          client.postMessage({
            type: "hermes.notification_click",
            action: event.action || "",
            data,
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
