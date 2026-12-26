import React from "react";
import { createRoot } from "react-dom/client";
import { MotionConfig } from "framer-motion";
import "./index.css";
import { I18nProvider } from "./i18n";
import { App } from "./App";

const rootEl = document.getElementById("root");
if (rootEl) {
  createRoot(rootEl).render(
    <React.StrictMode>
      <MotionConfig reducedMotion="user">
        <I18nProvider>
          <App />
        </I18nProvider>
      </MotionConfig>
    </React.StrictMode>,
  );
}

if (typeof window !== "undefined" && "serviceWorker" in navigator) {
  const inIngress = window.location.pathname.includes("/api/hassio_ingress/");
  if (!inIngress && (window.isSecureContext || window.location.hostname === "localhost")) {
    window.addEventListener("load", () => {
      navigator.serviceWorker.register("./sw.js", { scope: "./" }).catch(() => undefined);
    });
  }
}
