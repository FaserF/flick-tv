import { useEffect } from "react";
import { LayoutGrid, Monitor, Moon, PhoneCall, Puzzle, Settings, Share2, Sparkles, Sun } from "lucide-react";
import { ModalSheet } from "@faserf/addon-ui";
import { useI18n } from "../i18n";
import type { AppRouteId } from "../lib/routeResolver";
import type { ThemeMode } from "../lib/theme";

export interface MoreNavigationSheetProps {
  open: boolean;
  onClose: () => void;
  activeRoute: AppRouteId;
  onNavigate: (route: AppRouteId) => void;
  onOpenHandoff: () => void;
  theme: ThemeMode;
  onThemeChange: (next: ThemeMode) => void;
  meshEnabled: boolean;
  onToggleMesh: () => void;
}

/**
 * Mobile Liquid Glass overflow sheet for secondary Hub routes & quick display toggles.
 */
export function MoreNavigationSheet({
  open,
  onClose,
  activeRoute,
  onNavigate,
  onOpenHandoff,
  theme,
  onThemeChange,
  meshEnabled,
  onToggleMesh,
}: MoreNavigationSheetProps) {
  const { t } = useI18n();

  useEffect(() => {
    if (!open) return;
    const onKey = (ev: KeyboardEvent) => {
      if (ev.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  const items: Array<{ id: AppRouteId; label: string; icon: typeof LayoutGrid }> = [
    { id: "apps", label: t("nav.apps"), icon: LayoutGrid },
    { id: "plugins", label: t("nav.plugins"), icon: Puzzle },
    { id: "comms", label: t("nav.comms"), icon: PhoneCall },
    { id: "settings", label: t("nav.settings"), icon: Settings },
  ];

  const handleGo = (route: AppRouteId) => {
    onNavigate(route);
    onClose();
  };

  return (
    <ModalSheet open={open} onClose={onClose} title={t("app.title")} maxWidthClass="max-w-md">
      <div className="space-y-4">
        <div className="grid grid-cols-2 gap-2.5">
          {items.map(({ id, label, icon: Icon }) => {
            const active = activeRoute === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => handleGo(id)}
                className={`flex min-h-[52px] items-center gap-3 rounded-2xl border px-3.5 py-3 text-left text-sm font-semibold transition ${
                  active
                    ? "border-[var(--faserf-accent)]/40 bg-[color-mix(in_oklch,var(--faserf-accent)_16%,transparent)] text-[var(--faserf-text)]"
                    : "border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                <Icon className="h-5 w-5 shrink-0" />
                <span className="truncate">{label}</span>
              </button>
            );
          })}
        </div>

        <button
          type="button"
          onClick={() => {
            onClose();
            onOpenHandoff();
          }}
          className="flex min-h-[48px] w-full items-center justify-center gap-2 rounded-2xl border border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_14%,transparent)] px-4 text-sm font-semibold text-[var(--faserf-text)] transition hover:brightness-110"
        >
          <Share2 className="h-4 w-4 text-[var(--faserf-accent)]" />
          <span>{t("handoff.button")}</span>
        </button>

        <div className="space-y-2 border-t border-[var(--faserf-glass-border)] pt-3">
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-medium text-[var(--faserf-text-muted)]">{t("settings.theme")}</span>
            <div className="flex gap-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-0.5">
              {([
                ["system", Monitor, t("settings.theme_system")],
                ["dark", Moon, t("settings.theme_dark")],
                ["light", Sun, t("settings.theme_light")],
              ] as const).map(([id, Icon, label]) => (
                <button
                  key={id}
                  type="button"
                  aria-label={label}
                  aria-pressed={theme === id}
                  onClick={() => onThemeChange(id)}
                  className={`grid min-h-[36px] min-w-[36px] place-items-center rounded-full transition ${
                    theme === id
                      ? "bg-[var(--faserf-accent)] text-on-accent"
                      : "text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                  }`}
                >
                  <Icon className="h-4 w-4" />
                </button>
              ))}
            </div>
          </div>
          <button
            type="button"
            aria-pressed={meshEnabled}
            onClick={onToggleMesh}
            className="flex min-h-[44px] w-full items-center justify-between rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] px-3.5 text-xs font-medium text-[var(--faserf-text)]"
          >
            <span className="flex items-center gap-2">
              <Sparkles className="h-4 w-4 text-[var(--faserf-accent)]" />
              Dynamic Mesh Backdrop
            </span>
            <span className={meshEnabled ? "font-semibold text-[var(--faserf-text)]" : "text-[var(--faserf-text-muted)]"}>
              {meshEnabled ? t("common.enabled") : t("common.disabled")}
            </span>
          </button>
        </div>
      </div>
    </ModalSheet>
  );
}
