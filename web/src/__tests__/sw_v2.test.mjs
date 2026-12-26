import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import vm from "node:vm";
import { describe, expect, it } from "vitest";

const HERE = dirname(fileURLToPath(import.meta.url));

describe("sw.js v2 rich push mesh", () => {
  it("handles rich push, clear_notification, and notificationclick forwarding", async () => {
    const swCode = readFileSync(resolve(HERE, "../../public/sw.js"), "utf-8");
    const listeners = {};
    const closed = [];
    const shown = [];
    const posted = [];

    const sandbox = {
      URL,
      caches: { open: async () => ({ addAll: async () => undefined }), keys: async () => [], match: async () => undefined },
      self: {
        location: { origin: "https://example.test" },
        skipWaiting: () => undefined,
        clients: {
          claim: () => undefined,
          matchAll: async () => [
            {
              focus: async () => "focused",
              postMessage: (msg) => posted.push(msg),
            },
          ],
          openWindow: async () => undefined,
        },
        registration: {
          showNotification: async (title, options) => {
            shown.push({ title, options });
          },
          getNotifications: async ({ tag }) => [
            { tag, close: () => closed.push(tag) },
          ],
        },
        addEventListener: (type, fn) => {
          listeners[type] = fn;
        },
      },
    };
    vm.runInNewContext(swCode, sandbox);

    let pending = Promise.resolve();
    listeners.push({
      data: {
        json: () => ({
          id: "env-1",
          title: "Rich Alert",
          message: "Camera snapshot",
          media_url: "https://example.test/cam.jpg",
          badge: "HA",
          replace_tag: "cam-front",
          actions: [{ id: "reply", label: "Reply", is_inline_reply: true, reply_hint: "Say hi" }],
        }),
      },
      waitUntil: (p) => {
        pending = p;
      },
    });
    await pending;
    expect(shown).toHaveLength(1);
    expect(shown[0].options.image).toBe("https://example.test/cam.jpg");
    expect(shown[0].options.tag).toBe("cam-front");
    expect(shown[0].options.badge).toBe("./pwa-192.png");
    expect(shown[0].options.actions).toEqual([
      { action: "reply", title: "Reply", type: "text", placeholder: "Say hi" },
    ]);

    listeners.push({
      data: {
        json: () => ({ clear_notification: true, replace_tag: "cam-front" }),
      },
      waitUntil: (p) => {
        pending = p;
      },
    });
    await pending;
    expect(closed).toEqual(["cam-front"]);

    listeners.notificationclick({
      action: "reply",
      reply: "Hello!",
      notification: {
        tag: "cam-front",
        data: { notificationId: "env-1", url: "./" },
        close: () => undefined,
      },
      waitUntil: (p) => {
        pending = p;
      },
    });
    await pending;
    expect(posted).toEqual([
      {
        type: "hermes.notification_click",
        notificationId: "env-1",
        action: "reply",
        replyText: "Hello!",
      },
    ]);
  });
});
