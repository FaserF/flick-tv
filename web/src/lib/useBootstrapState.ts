// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useState } from "react";
import {
  fetchClientBootstrap,
  fetchSetupStatus,
  readHideUnavailable,
  saveSetupConfig,
  writeHideUnavailable,
  type ClientBootstrapPayload,
  type PresetId,
  type SetupConfig,
} from "./api";

export function useBootstrapState(refreshHealth: () => void) {
  const [setupStatus, setSetupStatus] = useState<SetupConfig | null>(null);
  const [bootstrap, setBootstrap] = useState<ClientBootstrapPayload | null>(null);
  const [activePreset, setActivePreset] = useState<PresetId>("default");
  const [hideUnavailableFeatures, setHideUnavailableFeatures] = useState<boolean>(readHideUnavailable);
  const [wizardDismissed, setWizardDismissed] = useState(false);
  const [wizardOpen, setWizardOpen] = useState(false);

  const loadBootstrapState = useCallback(async () => {
    const [setupRes, bootRes] = await Promise.allSettled([fetchSetupStatus(), fetchClientBootstrap()]);
    if (setupRes.status === "fulfilled" && setupRes.value) {
      setSetupStatus(setupRes.value);
      if (setupRes.value.preset) setActivePreset(setupRes.value.preset);
    }
    if (bootRes.status === "fulfilled" && bootRes.value) {
      setBootstrap(bootRes.value);
      if (bootRes.value.preset) setActivePreset(bootRes.value.preset);
      const webHide = bootRes.value.client_defaults?.web?.hide_unavailable_features;
      if (typeof webHide === "boolean" && localStorage.getItem("shl.hideUnavailableFeatures") === null) {
        setHideUnavailableFeatures(webHide);
      }
    }
  }, []);

  const handleHideUnavailableChange = useCallback((next: boolean) => {
    setHideUnavailableFeatures(next);
    writeHideUnavailable(next);
  }, []);

  const handlePresetChange = useCallback(
    async (preset: PresetId) => {
      setActivePreset(preset);
      try {
        await saveSetupConfig({ preset, setup_completed: true });
        await loadBootstrapState();
        refreshHealth();
      } catch {
        // Keep local selection active in offline/standalone mode
      }
    },
    [loadBootstrapState, refreshHealth],
  );

  const handleSetupCompleted = useCallback(
    (cfg: SetupConfig) => {
      setSetupStatus(cfg);
      if (cfg.preset) setActivePreset(cfg.preset);
      setWizardOpen(false);
      setWizardDismissed(true);
      void loadBootstrapState();
      refreshHealth();
    },
    [loadBootstrapState, refreshHealth],
  );

  const showWizard = wizardOpen || (setupStatus?.setup_completed === false && !wizardDismissed);

  return {
    setupStatus,
    bootstrap,
    activePreset,
    hideUnavailableFeatures,
    showWizard,
    openWizard: () => setWizardOpen(true),
    closeWizard: () => {
      setWizardOpen(false);
      setWizardDismissed(true);
    },
    loadBootstrapState,
    handleHideUnavailableChange,
    handlePresetChange,
    handleSetupCompleted,
  };
}
