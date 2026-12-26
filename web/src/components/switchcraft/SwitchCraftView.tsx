// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Monitor, MonitorOff, RefreshCw, Wrench } from "lucide-react";
import { useI18n } from "../../i18n";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";
import {
  fetchSwitchCraftAgentStatus,
  type SwitchCraftAgentStatus,
  type SwitchCraftAnalyzeResult,
} from "../../lib/switchcraftApi";
import { toggleExtensionState } from "../../lib/pluginsApi";
import { AnalyzerTab } from "./AnalyzerTab";
import { IntuneExchangeTab } from "./IntuneExchangeTab";
import { PackagingWizardTab } from "./PackagingWizardTab";
import { StacksHistoryTab } from "./StacksHistoryTab";
import { WindowsLocalToolsTab } from "./WindowsLocalToolsTab";
import { WingetTab } from "./WingetTab";

export type SwitchCraftTabId = "analyzer" | "wizard" | "intune" | "winget" | "stacks" | "windows";

export interface SwitchCraftViewProps {
  optInDisabled?: boolean;
  onEnablePlugin?: () => void;
  onHandoff?: (payload: UniversalHandoffPayload) => void;
}

const TABS: Array<{ id: SwitchCraftTabId; labelKey: string }> = [
  { id: "analyzer", labelKey: "switchcraft.tab_analyzer" },
  { id: "wizard", labelKey: "switchcraft.tab_wizard" },
  { id: "intune", labelKey: "switchcraft.tab_intune" },
  { id: "winget", labelKey: "switchcraft.tab_winget" },
  { id: "stacks", labelKey: "switchcraft.tab_stacks" },
  { id: "windows", labelKey: "switchcraft.tab_windows" },
];

export function SwitchCraftView({
  optInDisabled = false,
  onEnablePlugin,
  onHandoff,
}: SwitchCraftViewProps) {
  const { t } = useI18n();
  const [tab, setTab] = useState<SwitchCraftTabId>("analyzer");
  const [agent, setAgent] = useState<SwitchCraftAgentStatus>({
    online: false,
    windows_agent_online: false,
    agents: [],
  });
  const [analysis, setAnalysis] = useState<SwitchCraftAnalyzeResult | null>(null);
  const [enabling, setEnabling] = useState(false);

  const refreshAgent = useCallback(async () => {
    setAgent(await fetchSwitchCraftAgentStatus());
  }, []);

  useEffect(() => {
    if (optInDisabled) return;
    void refreshAgent();
  }, [optInDisabled, refreshAgent]);

  const handleEnable = async () => {
    setEnabling(true);
    try {
      await toggleExtensionState("switchcraft", true);
    } catch {
      // Allow local feature flag activation even when offline
    } finally {
      setEnabling(false);
      onEnablePlugin?.();
    }
  };

  return (
    <div className="space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h1 className="flex items-center gap-2 text-xl font-semibold text-text">
            <Wrench className="h-5 w-5 text-accent-text" aria-hidden="true" />
            {t("switchcraft.title")}
          </h1>
          <p className="text-sm text-text-muted">{t("switchcraft.subtitle")}</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <span
            data-agent-online={agent.online ? "true" : "false"}
            className={`inline-flex items-center gap-1.5 rounded-full px-3 py-1.5 text-xs font-medium ${
              agent.online
                ? "bg-emerald-500/15 text-ok ring-1 ring-emerald-400/30"
                : "bg-surface-2 text-text-muted ring-1 ring-border"
            }`}
          >
            {agent.online ? (
              <Monitor className="h-3.5 w-3.5" aria-hidden="true" />
            ) : (
              <MonitorOff className="h-3.5 w-3.5" aria-hidden="true" />
            )}
            {agent.online
              ? t("switchcraft.agent_online", { name: agent.agent_name ?? agent.hostname ?? "Windows" })
              : t("switchcraft.agent_offline")}
          </span>
          <button
            type="button"
            disabled={optInDisabled}
            onClick={() => void refreshAgent()}
            aria-label={t("smarthome.refresh")}
            className="rounded-xl border border-border bg-bg/70 p-2 text-text-muted hover:text-text disabled:opacity-50"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "virtual_app",
              title: t("switchcraft.title"),
              virtual_app_id: "switchcraft",
              virtual_app_route: "switchcraft",
              virtual_app_state_json: JSON.stringify({ tab }),
            }}
          />
        </div>
      </div>

      {optInDisabled && (
        <div
          data-opt-in-banner="true"
          className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-dashed border-violet-400/40 bg-violet-500/10 p-4"
        >
          <div className="space-y-0.5">
            <div className="flex items-center gap-2">
              <span className="rounded bg-violet-500/20 px-1.5 py-0.5 text-[10px] font-semibold uppercase text-violet-300">
                {t("plugins.opt_in_badge")}
              </span>
              <span className="text-sm font-semibold text-text">{t("switchcraft.opt_in_title")}</span>
            </div>
            <p className="text-xs text-text-muted">{t("switchcraft.opt_in_hint")}</p>
          </div>
          <button
            type="button"
            disabled={enabling}
            onClick={() => void handleEnable()}
            className="rounded-xl bg-sky-500 px-3.5 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:opacity-50"
          >
            {enabling ? t("common.loading") : t("switchcraft.enable_button")}
          </button>
        </div>
      )}

      <div role="tablist" aria-label={t("switchcraft.title")} className="flex flex-wrap gap-2">
        {TABS.map((item) => (
          <button
            key={item.id}
            role="tab"
            type="button"
            aria-selected={tab === item.id}
            onClick={() => setTab(item.id)}
            className={`rounded-xl px-3 py-1.5 text-xs font-medium transition ${
              tab === item.id
                ? "bg-sky-500/20 text-accent-text ring-1 ring-sky-400/40"
                : "border border-border bg-surface/60 text-text-muted hover:text-text"
            }`}
          >
            {t(item.labelKey)}
          </button>
        ))}
      </div>

      {tab === "analyzer" && (
        <AnalyzerTab
          disabled={optInDisabled}
          result={analysis}
          onAnalyzed={(res) => setAnalysis(res)}
        />
      )}
      {tab === "wizard" && <PackagingWizardTab disabled={optInDisabled} analysis={analysis} />}
      {tab === "intune" && <IntuneExchangeTab disabled={optInDisabled} />}
      {tab === "winget" && <WingetTab disabled={optInDisabled} />}
      {tab === "stacks" && <StacksHistoryTab disabled={optInDisabled} />}
      {tab === "windows" && <WindowsLocalToolsTab agent={agent} disabled={optInDisabled} />}
    </div>
  );
}
