import { resolve } from "node:path";
import { defineConfig } from "vitest/config";
import { ensureStatsPlaceholders } from "./scripts/ensureStatsAssets.mjs";

const faserfNotificationsEntry = resolve(__dirname, "src/lib/faserf-notifications/index.ts");
ensureStatsPlaceholders(resolve(__dirname, "src/assets"));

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
