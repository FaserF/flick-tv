/**
 * Custom Service Worker extensions for Smart Home Launcher Hub PWA (v11.3.0).
 * Loaded by Workbox generateSW via `importScripts: ["sw-custom.js"]`.
 * Handles rich push envelopes, CUSM-style actionUrls routing + NAVIGATE fallback,
 * and background sync flush broadcasts.
 */

const ACTION_ROUTES = {
  media: "./#media",
  radio: "./#radio",
  smarthome: "./#smarthome",
  hermes: "./#hermes",
  switchcraft: "./#switchcraft",
  nexscore: "./#nexscore",
  settings: "./#settings",
};

function resolveScopeUrl(rawPath) {
  const path = String(rawPath || "./");
  if (path.startsWith("http://") || path.startsWith("https://")) return path;
  const scopeBase = new URL(self.registration.scope).pathname.replace(/\/$/, "");
  const clean = path.replace(/^\.\//, "/");
  const joined = scopeBase && !clean.startsWith(scopeBase)
    ? `${scopeBase}${clean.startsWith("/") ? clean : `/${clean}`}`
    : clean;
  return new URL(joined || "/", self.location.origin).toString();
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
  const tag = String(payload.tag || payload.replace_tag || data.tag || notificationId || "shl-notification");

  if (payload.clear_notification || data.clear_notification) {
    event.waitUntil(
      self.registration.getNotifications({ tag }).then((list) => Promise.all(list.map((n) => n.close()))),
    );
    return;
  }

  if (typeof payload.badge_count === "number" && self.navigator) {
    if (payload.badge_count > 0 && self.navigator.setAppBadge) {
      self.navigator.setAppBadge(payload.badge_count).catch(() => undefined);
    } else if (payload.badge_count <= 0 && self.navigator.clearAppBadge) {
      self.navigator.clearAppBadge().catch(() => undefined);
    }
  }

  const rawActions = Array.isArray(payload.actions || data.actions) ? (payload.actions || data.actions) : [];
  const actions = rawActions.slice(0, 3).map((act) => ({
    action: String(act.action || act.id || ""),
    title: String(act.title || act.label || act.action || ""),
    ...(act.type === "text" || act.is_inline_reply ? { type: "text", placeholder: String(act.reply_hint || "Reply...") } : {}),
  }));

  event.waitUntil(
    self.registration.showNotification(payload.title || "Smart Home Launcher", {
      body: payload.body || payload.message || "",
      icon: payload.icon || "./pwa-192.png",
      badge: "./pwa-192.png",
      ...(payload.image || payload.media_url ? { image: payload.image || payload.media_url } : {}),
      tag,
      renotify: Boolean(payload.tag || payload.replace_tag),
      silent: Boolean(payload.silent && payload.triage_tier !== "critical"),
      requireInteraction: Boolean(payload.requireInteraction || payload.triage_tier === "critical"),
      actions,
      data: {
        url: payload.url || data.url || "./",
        actionUrls: data.actionUrls || payload.actionUrls || ACTION_ROUTES,
        notificationId: notificationId || tag,
        ...data,
      },
    }),
  );
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  if (event.action === "dismiss") return;
  const data = event.notification.data && typeof event.notification.data === "object" ? event.notification.data : {};
  const actionUrls = data.actionUrls || ACTION_ROUTES;
  const rawTarget = (event.action && actionUrls[event.action]) || data.url || "./";
  const targetUrl = resolveScopeUrl(rawTarget);
  const replyText = typeof event.reply === "string" ? event.reply : "";

  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then(async (clients) => {
      for (const client of clients) {
        if (client.url.startsWith(self.location.origin) && "focus" in client) {
          let navigated = false;
          if ("navigate" in client && client.url !== targetUrl) {
            navigated = Boolean(await client.navigate(targetUrl).catch(() => null));
          }
          if (!navigated) {
            try {
              client.postMessage({ type: "NAVIGATE", url: targetUrl });
            } catch {
              // ignore defunct client
            }
          }
          client.postMessage({
            type: "hermes.notification_click",
            notificationId: String(data.notificationId || event.notification.tag || ""),
            action: event.action || "",
            replyText,
          });
          return client.focus();
        }
      }
      if (self.clients.openWindow) return self.clients.openWindow(targetUrl);
      return undefined;
    }),
  );
});

self.addEventListener("sync", (event) => {
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((clients) => {
      clients.forEach((c) => {
        try {
          c.postMessage({ type: "FASERF_SYNC_FLUSH", tag: event.tag || "offline-queue" });
        } catch {
          // ignore
        }
      });
    }),
  );
});

self.addEventListener("periodicsync", (event) => {
  event.waitUntil(
    self.clients.matchAll({ type: "window", includeUncontrolled: true }).then((clients) => {
      clients.forEach((c) => {
        try {
          c.postMessage({ type: "FASERF_PERIODIC_SYNC", tag: event.tag || "refresh" });
        } catch {
          // ignore
        }
      });
    }),
  );
});

self.addEventListener("message", (event) => {
  if (event.data && event.data.type === "SKIP_WAITING") {
    self.skipWaiting();
  }
});
