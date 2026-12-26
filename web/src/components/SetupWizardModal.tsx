import { useEffect, useState } from "react";
import { createPortal } from "react-dom";
import { Check, Layers, Server, Sliders, X } from "lucide-react";
import { useI18n } from "../i18n";
import { saveSetupConfig, type PresetId, type SetupConfig } from "../lib/api";

interface SetupWizardModalProps {
  open: boolean;
  initialConfig?: Partial<SetupConfig> | null;
  onClose: () => void;
  onCompleted: (config: SetupConfig) => void;
}

const PRESET_OPTIONS: Array<{ id: PresetId; titleKey: string; descKey: string }> = [
  { id: "minimal_standalone", titleKey: "settings.preset_minimal", descKey: "settings.preset_minimal_desc" },
  { id: "default", titleKey: "settings.preset_default", descKey: "settings.preset_default_desc" },
  { id: "faserf_default", titleKey: "settings.preset_faserf", descKey: "settings.preset_faserf_desc" },
];

export function SetupWizardModal({ open, initialConfig, onClose, onCompleted }: SetupWizardModalProps) {
  const { t } = useI18n();
  const [step, setStep] = useState<0 | 1 | 2>(0);
  const [preset, setPreset] = useState<PresetId>(initialConfig?.preset ?? "default");
  const [instanceName, setInstanceName] = useState(initialConfig?.instance_name ?? "Smart Home Launcher Hub");
  const [defaultLocale, setDefaultLocale] = useState(initialConfig?.default_locale ?? "en");
  const [allowLocalAuth, setAllowLocalAuth] = useState(Boolean(initialConfig?.allow_local_auth));
  const [multiUserEnabled, setMultiUserEnabled] = useState(initialConfig?.multi_user_enabled ?? true);
  const [haUrl, setHaUrl] = useState(initialConfig?.integrations?.home_assistant_url ?? "");
  const [jellyfinUrl, setJellyfinUrl] = useState(initialConfig?.integrations?.jellyfin_url ?? "");
  const [seerrUrl, setSeerrUrl] = useState(initialConfig?.integrations?.seerr_url ?? "");
  const [omnirouteUrl, setOmnirouteUrl] = useState(initialConfig?.integrations?.omniroute_url ?? "");
  const [hermesUrl, setHermesUrl] = useState(initialConfig?.integrations?.hermes_url ?? "");
  const [saving, setSaving] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    if (!open) return;
    setStep(0);
    setPreset(initialConfig?.preset ?? "default");
    setInstanceName(initialConfig?.instance_name ?? "Smart Home Launcher Hub");
    setDefaultLocale(initialConfig?.default_locale ?? "en");
    setAllowLocalAuth(Boolean(initialConfig?.allow_local_auth));
    setMultiUserEnabled(initialConfig?.multi_user_enabled ?? true);
    setNotice(null);
  }, [open, initialConfig]);

  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [open, onClose]);

  if (!open) return null;

  const handleFinish = async () => {
    setSaving(true);
    setNotice(null);
    const integrations: Record<string, string> = {};
    if (haUrl.trim()) integrations.home_assistant_url = haUrl.trim();
    if (jellyfinUrl.trim()) integrations.jellyfin_url = jellyfinUrl.trim();
    if (seerrUrl.trim()) integrations.seerr_url = seerrUrl.trim();
    if (omnirouteUrl.trim()) integrations.omniroute_url = omnirouteUrl.trim();
    if (hermesUrl.trim()) integrations.hermes_url = hermesUrl.trim();

    const payload: SetupConfig = {
      preset,
      instance_name: instanceName.trim() || "Smart Home Launcher Hub",
      default_locale: defaultLocale,
      allow_local_auth: allowLocalAuth,
      multi_user_enabled: multiUserEnabled,
      integrations,
      setup_completed: true,
    };

    try {
      const res = await saveSetupConfig(payload);
      onCompleted(res.config ? { ...payload, ...res.config, setup_completed: true } : payload);
    } catch {
      setNotice(t("setup.saved_offline"));
      onCompleted(payload);
    } finally {
      setSaving(false);
    }
  };

  const stepLabels = [
    { idx: 0 as const, label: t("setup.step_preset"), icon: <Layers className="h-3.5 w-3.5" aria-hidden="true" /> },
    { idx: 1 as const, label: t("setup.step_instance"), icon: <Sliders className="h-3.5 w-3.5" aria-hidden="true" /> },
    { idx: 2 as const, label: t("setup.step_integrations"), icon: <Server className="h-3.5 w-3.5" aria-hidden="true" /> },
  ];

  if (typeof document === "undefined") return null;

  return createPortal(
    <div
      role="dialog"
      aria-modal="true"
      aria-labelledby="setup-wizard-title"
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-sm"
    >
      <div className="w-full max-w-xl rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] p-6 shadow-2xl space-y-5">
        <div className="flex items-start justify-between gap-3">
          <div>
            <h2 id="setup-wizard-title" className="text-lg font-bold text-[var(--faserf-text)]">
              {t("setup.title")}
            </h2>
            <p className="text-xs text-[var(--faserf-text-muted)]">{t("setup.subtitle")}</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label={t("setup.skip")}
            className="rounded-full border border-[var(--faserf-glass-border)] p-1.5 text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
          >
            <X className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>

        <div className="flex flex-wrap gap-2">
          {stepLabels.map((item) => (
            <button
              key={item.idx}
              type="button"
              onClick={() => setStep(item.idx)}
              className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-semibold transition ${
                step === item.idx
                  ? "bg-[var(--faserf-accent)] text-[var(--faserf-on-accent)]"
                  : "border border-[var(--faserf-glass-border)] text-[var(--faserf-text-muted)]"
              }`}
            >
              {item.icon}
              <span>{item.label}</span>
            </button>
          ))}
        </div>

        {step === 0 && (
          <div className="space-y-2.5">
            {PRESET_OPTIONS.map((opt) => {
              const active = preset === opt.id;
              return (
                <button
                  key={opt.id}
                  type="button"
                  aria-pressed={active}
                  onClick={() => setPreset(opt.id)}
                  className={`flex w-full items-start justify-between gap-3 rounded-2xl border p-4 text-left transition ${
                    active
                      ? "border-[var(--faserf-accent)] bg-[var(--faserf-accent)]/10"
                      : "border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] hover:bg-[var(--faserf-glass-surface-2)]"
                  }`}
                >
                  <div>
                    <div className="text-sm font-semibold text-[var(--faserf-text)]">{t(opt.titleKey)}</div>
                    <div className="mt-0.5 text-xs text-[var(--faserf-text-muted)]">{t(opt.descKey)}</div>
                  </div>
                  {active && <Check className="h-4 w-4 shrink-0 text-[var(--faserf-accent)]" aria-hidden="true" />}
                </button>
              );
            })}
          </div>
        )}

        {step === 1 && (
          <div className="space-y-4">
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--faserf-text)]">{t("setup.instance_name")}</span>
              <input
                type="text"
                value={instanceName}
                onChange={(e) => setInstanceName(e.target.value)}
                className="w-full rounded-xl border border-[var(--faserf-glass-border)] bg-bg/60 px-3 py-2 text-sm text-[var(--faserf-text)]"
              />
            </label>
            <label className="block space-y-1 text-xs">
              <span className="font-medium text-[var(--faserf-text)]">{t("setup.locale")}</span>
              <select
                value={defaultLocale}
                onChange={(e) => setDefaultLocale(e.target.value)}
                className="w-full rounded-xl border border-[var(--faserf-glass-border)] bg-bg/60 px-3 py-2 text-sm text-[var(--faserf-text)]"
              >
                <option value="en">{t("settings.language_en")}</option>
                <option value="de">{t("settings.language_de")}</option>
              </select>
            </label>
            <div className="grid grid-cols-1 gap-2 sm:grid-cols-2">
              <label className="flex items-center justify-between rounded-xl border border-[var(--faserf-glass-border)] px-3 py-2.5 text-xs text-[var(--faserf-text)]">
                <span>{t("setup.allow_local_auth")}</span>
                <input
                  type="checkbox"
                  checked={allowLocalAuth}
                  onChange={(e) => setAllowLocalAuth(e.target.checked)}
                  className="h-4 w-4 accent-[var(--faserf-accent)]"
                />
              </label>
              <label className="flex items-center justify-between rounded-xl border border-[var(--faserf-glass-border)] px-3 py-2.5 text-xs text-[var(--faserf-text)]">
                <span>{t("setup.multi_user")}</span>
                <input
                  type="checkbox"
                  checked={multiUserEnabled}
                  onChange={(e) => setMultiUserEnabled(e.target.checked)}
                  className="h-4 w-4 accent-[var(--faserf-accent)]"
                />
              </label>
            </div>
          </div>
        )}

        {step === 2 && (
          <div className="space-y-3">
            <p className="text-xs text-[var(--faserf-text-muted)]">{t("setup.integrations_hint")}</p>
            {[
              { id: "ha", label: t("setup.ha_url"), val: haUrl, set: setHaUrl, ph: "https://YOUR_HA_HOST:8123" },
              { id: "jf", label: t("setup.jellyfin_url"), val: jellyfinUrl, set: setJellyfinUrl, ph: "https://YOUR_JELLYFIN_HOST" },
              { id: "seerr", label: t("setup.seerr_url"), val: seerrUrl, set: setSeerrUrl, ph: "https://YOUR_SEERR_HOST" },
              { id: "omni", label: t("setup.omniroute_url"), val: omnirouteUrl, set: setOmnirouteUrl, ph: "https://YOUR_OMNIROUTE_HOST/v1" },
              { id: "hermes", label: t("setup.hermes_url"), val: hermesUrl, set: setHermesUrl, ph: "https://YOUR_HERMES_HOST" },
            ].map((field) => (
              <label key={field.id} className="block space-y-1 text-xs">
                <span className="font-medium text-[var(--faserf-text)]">{field.label}</span>
                <input
                  type="url"
                  value={field.val}
                  onChange={(e) => field.set(e.target.value)}
                  placeholder={field.ph}
                  className="w-full rounded-xl border border-[var(--faserf-glass-border)] bg-bg/60 px-3 py-2 font-mono text-xs text-[var(--faserf-text)]"
                />
              </label>
            ))}
          </div>
        )}

        {notice && <p className="text-xs text-warn">{notice}</p>}

        <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-[var(--faserf-glass-border)]">
          <button
            type="button"
            onClick={onClose}
            className="rounded-xl px-3 py-2 text-xs font-medium text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
          >
            {t("setup.skip")}
          </button>
          <div className="flex items-center gap-2">
            {step > 0 && (
              <button
                type="button"
                onClick={() => setStep((s) => (s === 2 ? 1 : 0))}
                className="rounded-xl border border-[var(--faserf-glass-border)] px-3.5 py-2 text-xs font-semibold text-[var(--faserf-text)]"
              >
                {t("setup.back")}
              </button>
            )}
            {step < 2 ? (
              <button
                type="button"
                onClick={() => setStep((s) => (s === 0 ? 1 : 2))}
                className="rounded-xl bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-[var(--faserf-on-accent)]"
              >
                {t("setup.next")}
              </button>
            ) : (
              <button
                type="button"
                disabled={saving}
                onClick={() => void handleFinish()}
                className="rounded-xl bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-[var(--faserf-on-accent)] disabled:opacity-50"
              >
                {saving ? t("setup.saving") : t("setup.finish")}
              </button>
            )}
          </div>
        </div>
      </div>
    </div>,
    document.body,
  );
}
