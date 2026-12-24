import { resolve } from "node:path";
import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import tailwindcss from "@tailwindcss/vite";

export default defineConfig({
  base: "./",
  plugins: [
    react(),
    tailwindcss(),
    {
      name: "cast-receiver-dev-alias",
      configureServer(server) {
        server.middlewares.use((req, _res, next) => {
          if (req.url === "/cast-receiver.js") {
            req.url = "/src/cast-receiver/receiver.ts";
          }
          next();
        });
      },
    },
  ],
  build: {
    outDir: "dist",
    assetsDir: "assets",
    sourcemap: false,
    rollupOptions: {
      input: {
        main: resolve(__dirname, "index.html"),
        "cast-receiver": resolve(__dirname, "src/cast-receiver/receiver.ts"),
      },
      output: {
        entryFileNames: (chunk) =>
          chunk.name === "cast-receiver" ? "cast-receiver.js" : "assets/[name]-[hash].js",
      },
    },
  },
  server: {
    proxy: {
      "/api": "http://127.0.0.1:8198",
      "/ws": { target: "ws://127.0.0.1:8198", ws: true },
    },
  },
});
