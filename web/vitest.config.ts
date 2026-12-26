import { existsSync } from "node:fs";
import { resolve } from "node:path";
import { defineConfig } from "vitest/config";

const hasFaserfNotifications = existsSync(
  resolve(__dirname, "node_modules/@faserf/notifications/dist/index.js"),
);
const faserfNotificationsEntry = hasFaserfNotifications
  ? resolve(__dirname, "node_modules/@faserf/notifications/dist/index.js")
  : resolve(__dirname, "src/lib/faserf-notifications/index.ts");

export default defineConfig({
  resolve: {
    alias: {
      "@faserf/notifications": faserfNotificationsEntry,
    },
    dedupe: ["react", "react-dom", "lucide-react"],
  },
  test: {
    environment: "jsdom",
    globals: true,
    exclude: ["node_modules/**", "dist/**", "e2e/**"],
  },
});
