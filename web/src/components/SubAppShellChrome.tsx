// SPDX-License-Identifier: GPL-3.0-only
import { useState, type ReactNode } from "react";
import { ExternalLink, Grid2X2, Home, Search, Share2 } from "lucide-react";
import type { SubAppSpec, SubAppPublicConfig } from "../lib/subAppBridge";
import { NotificationCenterHost } from "./NotificationCenterHost";

export interface SubAppShellChromeProps {
  subApp: SubAppSpec;
  launcherOrigin: string | null;
  subAppConfig: SubAppPublicConfig | null;
  backdrop?: ReactNode;
  banners?: ReactNode;
  bottomBar?: ReactNode;
  mobileMiniBar?: ReactNode;
  onOpenPalette: () => void;
  onOpenHandoff: () => void;
  children: ReactNode;
}

/**
 * Locked, distraction-free native-style PWA shell for standalone Sub-App subdomains.
 * Hides the parent launcher sidebar/dock, honors Window Controls Overlay CSS env vars,
 * and offers an optional App Switcher popover to jump to sibling Sub-Apps or the main Hub.
 */
export function SubAppShellChrome({
  subApp,
  launcherOrigin,
  subAppConfig,
  backdrop,
  banners,
  bottomBar,
  mobileMiniBar,
  onOpenPalette,
  onOpenHandoff,
  children,
}: SubAppShellChromeProps) {
  const [switcherOpen, setSwitcherOpen] = useState(false);
  const links = subAppConfig?.links ?? {};
  const siblingLinks = Object.entries(links).filter(([id]) => id !== subApp.id);

  return (
    <div
      data-subapp-mode="standalone-subapp"
      data-subapp-id={subApp.id}
      className="relative flex min-h-screen flex-col bg-[var(--faserf-bg)] text-[var(--faserf-text)]"
    >
      {backdrop}
      <header
        style={{
          paddingLeft: "max(1rem, env(titlebar-area-x, 0px))",
          paddingRight: "1rem",
        }}
        className="sticky top-0 z-30 flex h-14 items-center justify-between gap-3 border-b border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)]/85 backdrop-blur-xl"
      >
        <div className="flex min-w-0 items-center gap-2.5">
          <div
            className="grid h-8 w-8 shrink-0 place-items-center rounded-xl text-xs font-bold text-white shadow-sm"
            style={{ backgroundColor: subApp.accentColorHex }}
            aria-hidden="true"
          >
            {subApp.shortTitle.slice(0, 2).toUpperCase()}
          </div>
          <div className="min-w-0">
            <div className="truncate text-sm font-semibold leading-tight">{subApp.title}</div>
            <div className="hidden truncate text-[11px] text-[var(--faserf-text-muted)] sm:block">
              {subApp.subtitle}
            </div>
          </div>
        </div>

        <div className="relative flex items-center gap-1.5">
          <button
            type="button"
            onClick={onOpenPalette}
            aria-label="Search"
            className="grid min-h-[36px] min-w-[36px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] transition hover:border-[var(--faserf-accent)]/50"
          >
            <Search className="h-4 w-4" aria-hidden="true" />
          </button>
          <NotificationCenterHost />
          <button
            type="button"
            onClick={onOpenHandoff}
            aria-label="Handoff"
            className="grid min-h-[36px] min-w-[36px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] transition hover:border-[var(--faserf-accent)]/50"
          >
            <Share2 className="h-4 w-4" aria-hidden="true" />
          </button>
          <button
            type="button"
            onClick={() => setSwitcherOpen((v) => !v)}
            aria-label="Switch app"
            aria-expanded={switcherOpen}
            className="grid min-h-[36px] min-w-[36px] place-items-center rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] transition hover:border-[var(--faserf-accent)]/50"
          >
            <Grid2X2 className="h-4 w-4" aria-hidden="true" />
          </button>

          {switcherOpen && (
            <div
              role="menu"
              className="absolute right-0 top-11 z-40 w-64 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] p-2 shadow-2xl backdrop-blur-2xl"
            >
              {launcherOrigin && (
                <a
                  href={launcherOrigin}
                  onClick={() => setSwitcherOpen(false)}
                  className="flex items-center gap-2.5 rounded-xl px-3 py-2 text-xs font-medium hover:bg-[var(--faserf-glass-surface-3)]"
                >
                  <Home className="h-4 w-4" aria-hidden="true" />
                  <span>Open Launcher Hub</span>
                  <ExternalLink className="ml-auto h-3.5 w-3.5 opacity-60" aria-hidden="true" />
                </a>
              )}
              {siblingLinks.length > 0 && (
                <div className="mt-1 max-h-64 space-y-0.5 overflow-y-auto border-t border-[var(--faserf-glass-border)] pt-1">
                  {siblingLinks.map(([id, url]) => (
                    <a
                      key={id}
                      href={url}
                      className="flex items-center justify-between rounded-xl px-3 py-1.5 text-xs hover:bg-[var(--faserf-glass-surface-3)]"
                    >
                      <span className="truncate capitalize">{id.replace(/_/g, " ")}</span>
                      <ExternalLink className="h-3 w-3 opacity-50" aria-hidden="true" />
                    </a>
                  ))}
                </div>
              )}
              {!launcherOrigin && siblingLinks.length === 0 && (
                <div className="px-3 py-2 text-xs text-[var(--faserf-text-muted)]">
                  Standalone Sub-App mode
                </div>
              )}
            </div>
          )}
        </div>
      </header>

      {banners && <div className="relative z-10 px-4 pt-3">{banners}</div>}
      <main className="relative z-10 flex-1 px-4 py-5 pb-24">{children}</main>
      {mobileMiniBar && <div className="fixed inset-x-3 bottom-3 z-20 md:hidden">{mobileMiniBar}</div>}
      {bottomBar && <div className="sticky bottom-0 z-20 hidden md:block">{bottomBar}</div>}
    </div>
  );
}
