// SPDX-License-Identifier: GPL-3.0-only
import { useState } from "react";
import { MonitorOff, Play, Terminal } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  runWindowsRelayAction,
  type SwitchCraftAgentStatus,
  type WindowsRelayAction,
  type WindowsRelayResult,
} from "../../lib/switchcraftApi";

interface LocalToolDef {
  id: WindowsRelayAction;
  title: string;
  description: string;
  placeholder: string;
  paramKey: string;
}

const LOCAL_TOOLS: LocalToolDef[] = [
  {
    id: "detect",
    title: "Detection Tester",
    description: "Run installer/registry detection rules on paired Windows host.",
    placeholder: "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\...",
    paramKey: "target",
  },
  {
    id: "sign",
    title: "Authenticode Signing",
    description: "Sign installers or scripts with your code-signing certificate.",
    placeholder: "C:\\Packages\\setup.msi",
    paramKey: "file_path",
  },
  {
    id: "winget_install",
    title: "winget Install",
    description: "Install a Winget package locally on the paired Windows agent.",
    placeholder: "Mozilla.Firefox",
    paramKey: "package_id",
  },
  {
    id: "winget_list",
    title: "winget List",
    description: "List installed packages via winget on the paired Windows agent.",
    placeholder: "Optional filter (e.g. Firefox)",
    paramKey: "query",
  },
  {
    id: "winget_validate",
    title: "winget Validate",
    description: "Validate a Winget manifest directory with winget.exe.",
    placeholder: "C:\\Manifests\\Publisher.App",
    paramKey: "manifest_path",
  },
  {
    id: "brute_force_help",
    title: "Brute-force Help Parser",
    description: "Probe silent switches using /?, /help, --help.",
    placeholder: "C:\\Temp\\installer.exe",
    paramKey: "file_path",
  },
  {
    id: "launch_sandbox",
    title: "Sandbox .wsb Launch",
    description: "Test installer inside Windows Sandbox.",
    placeholder: "C:\\Packages\\test.wsb",
    paramKey: "wsb_path",
  },
  {
    id: "sap_admin",
    title: "SAP Admin Tool",
    description: "Generate or inspect SAP GUI deployment packages.",
    placeholder: "SAPGUI_800",
    paramKey: "package_name",
  },
];

export interface WindowsLocalToolsTabProps {
  agent: SwitchCraftAgentStatus;
  disabled?: boolean;
}

export function WindowsLocalToolsTab({ agent, disabled = false }: WindowsLocalToolsTabProps) {
  const { t } = useI18n();
  const [params, setParams] = useState<Record<string, string>>({});
  const [running, setRunning] = useState<WindowsRelayAction | null>(null);
  const [results, setResults] = useState<Partial<Record<WindowsRelayAction, WindowsRelayResult>>>({});

  const offline = !agent.online;
  const blocked = disabled || offline;

  const handleRun = async (tool: LocalToolDef) => {
    if (blocked) return;
    setRunning(tool.id);
    try {
      const value = params[tool.id] ?? "";
      const payload: Record<string, unknown> = value ? { [tool.paramKey]: value } : {};
      const res = await runWindowsRelayAction(tool.id, payload);
      setResults((prev) => ({ ...prev, [tool.id]: res }));
    } catch {
      setResults((prev) => ({
        ...prev,
        [tool.id]: { ok: false, action: tool.id, error: t("common.error") },
      }));
    } finally {
      setRunning(null);
    }
  };

  return (
    <div className="space-y-4">
      {offline && (
        <div
          role="status"
          className="flex flex-wrap items-center gap-2 rounded-2xl border border-amber-500/30 bg-amber-500/10 px-4 py-3 text-xs text-warn"
        >
          <MonitorOff className="h-4 w-4 shrink-0" aria-hidden="true" />
          <span className="font-semibold">{t("switchcraft.requires_windows_app")}</span>
          <span className="text-text-muted">{t("switchcraft.windows_offline_hint")}</span>
        </div>
      )}

      <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
        {LOCAL_TOOLS.map((tool) => {
          const res = results[tool.id];
          const formattedOutput =
            res?.output ??
            (res?.result !== undefined ? JSON.stringify(res.result, null, 2) : undefined) ??
            res?.message ??
            res?.error ??
            (res?.ok ? t("common.action_done") : t("common.error"));
          return (
            <div
              key={tool.id}
              data-relay-tool={tool.id}
              data-relay-disabled={blocked ? "true" : "false"}
              className={`rounded-2xl border border-border bg-surface/50 p-4 space-y-2.5 ${
                blocked ? "opacity-60" : ""
              }`}
            >
              <div>
                <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
                  <Terminal className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
                  {tool.title}
                </h3>
                <p className="mt-0.5 text-[11px] text-text-muted">{tool.description}</p>
              </div>
              <div className="flex gap-2">
                <input
                  value={params[tool.id] ?? ""}
                  disabled={blocked}
                  onChange={(e) => setParams((prev) => ({ ...prev, [tool.id]: e.target.value }))}
                  placeholder={tool.placeholder}
                  className="min-w-0 flex-1 rounded-xl border border-border bg-bg/70 px-2.5 py-1.5 font-mono text-[11px] text-text disabled:cursor-not-allowed"
                />
                <button
                  type="button"
                  disabled={blocked || running === tool.id}
                  onClick={() => void handleRun(tool)}
                  className="inline-flex shrink-0 items-center gap-1 rounded-xl bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-sky-400 disabled:cursor-not-allowed disabled:opacity-50"
                >
                  <Play className="h-3 w-3" aria-hidden="true" />
                  {running === tool.id ? t("common.loading") : t("switchcraft.run")}
                </button>
              </div>
              {res && (
                <pre
                  className={`max-h-32 overflow-auto rounded-lg p-2 font-mono text-[10px] ${
                    res.ok ? "bg-emerald-500/10 text-ok" : "bg-rose-500/10 text-err"
                  }`}
                >
                  {formattedOutput}
                </pre>
              )}
            </div>
          );
        })}
      </div>
    </div>
  );
}
