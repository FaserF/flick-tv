// SPDX-License-Identifier: GPL-3.0-only
import { apiJson, apiUrl } from "./api";

export interface SwitchCraftAgentStatus {
  online: boolean;
  agent_name?: string;
  hostname?: string;
  version?: string;
  capabilities?: string[];
  last_seen_at?: string;
}

export interface SwitchCraftAnalyzeResult {
  filename: string;
  sha256: string;
  size_bytes?: number;
  engine: string;
  product_name?: string;
  version?: string;
  silent_install?: string;
  silent_uninstall?: string;
  msi_product_code?: string;
  msix_package_family?: string;
  macos_bundle_id?: string;
  macos_pkg_id?: string;
  osv_status?: string;
  osv_vulns?: number;
  vt_status?: string;
  vt_detections?: number;
  notes?: string[];
}

export type PackagingFormat = "powershell" | "psadt_v4" | "macos_sh" | "mobileconfig" | "wsb";

export interface PackagingScriptRequest {
  app_name: string;
  version: string;
  installer_filename: string;
  silent_install: string;
  silent_uninstall?: string;
  detection_key?: string;
  format: PackagingFormat;
}

export interface PackagingScriptResult {
  format: PackagingFormat;
  filename: string;
  content: string;
}

export interface IntunewinBuildResult {
  filename: string;
  sha256?: string;
  size_bytes?: number;
  download_url?: string;
}

export interface AiSuggestResult {
  silent_install?: string;
  silent_uninstall?: string;
  detection_key?: string;
  confidence?: number;
  rationale?: string;
}

export interface IntuneAppItem {
  id: string;
  display_name: string;
  version?: string;
  platform?: string;
  assignment_count?: number;
}

export interface IntuneScriptItem {
  id: string;
  display_name: string;
  platform?: string;
  last_run_status?: string;
}

export interface EntraGroupItem {
  id: string;
  display_name: string;
  member_count?: number;
}

export interface ExchangeFlowRule {
  id: string;
  name: string;
  enabled: boolean;
  priority?: number;
  action?: string;
}

export interface IntuneExchangeOverview {
  apps: IntuneAppItem[];
  scripts: IntuneScriptItem[];
  groups: EntraGroupItem[];
  mail_flow_rules: ExchangeFlowRule[];
}

export interface WingetPackage {
  id: string;
  name: string;
  version: string;
  publisher?: string;
  description?: string;
}

export interface WingetManifestBundle {
  package_id: string;
  version: string;
  installer_yaml: string;
  locale_yaml: string;
  version_yaml: string;
}

export interface SwitchCraftStack {
  id: string;
  name: string;
  description?: string;
  app_ids: string[];
  updated_at?: string;
}

export interface SwitchCraftHistoryItem {
  id: string;
  filename: string;
  engine: string;
  sha256?: string;
  created_at: string;
}

export type WindowsRelayAction =
  | "registry_detection"
  | "authenticode_sign"
  | "winget_local"
  | "bruteforce_help"
  | "sandbox_launch"
  | "sap_wizard";

export interface WindowsRelayResult {
  ok: boolean;
  action: WindowsRelayAction;
  output?: string;
  error?: string;
  details?: Record<string, unknown>;
}

export async function fetchSwitchCraftAgentStatus(): Promise<SwitchCraftAgentStatus> {
  try {
    const res = await apiJson<SwitchCraftAgentStatus>("/api/v1/switchcraft/agent-status");
    return { ...res, online: Boolean(res.online) };
  } catch {
    return { online: false };
  }
}

export async function analyzeInstaller(file: File): Promise<SwitchCraftAnalyzeResult> {
  const form = new FormData();
  form.append("file", file);
  const resp = await fetch(apiUrl("/api/v1/switchcraft/analyze"), {
    method: "POST",
    body: form,
    credentials: "same-origin",
  });
  if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
  return (await resp.json()) as SwitchCraftAnalyzeResult;
}

export async function generatePackagingScript(req: PackagingScriptRequest): Promise<PackagingScriptResult> {
  return apiJson<PackagingScriptResult>("/api/v1/switchcraft/package/script", {
    method: "POST",
    body: JSON.stringify(req),
  });
}

export async function buildIntunewinPackage(
  req: Omit<PackagingScriptRequest, "format">,
): Promise<IntunewinBuildResult> {
  return apiJson<IntunewinBuildResult>("/api/v1/switchcraft/package/intunewin", {
    method: "POST",
    body: JSON.stringify(req),
  });
}

export async function suggestWithOmniRoute(req: {
  app_name: string;
  installer_filename: string;
  engine?: string;
}): Promise<AiSuggestResult> {
  return apiJson<AiSuggestResult>("/api/v1/switchcraft/ai-suggest", {
    method: "POST",
    body: JSON.stringify(req),
  });
}

export async function fetchIntuneExchangeOverview(): Promise<IntuneExchangeOverview> {
  const res = await apiJson<Partial<IntuneExchangeOverview>>("/api/v1/switchcraft/intune");
  return {
    apps: Array.isArray(res.apps) ? res.apps : [],
    scripts: Array.isArray(res.scripts) ? res.scripts : [],
    groups: Array.isArray(res.groups) ? res.groups : [],
    mail_flow_rules: Array.isArray(res.mail_flow_rules) ? res.mail_flow_rules : [],
  };
}

export async function createExchangeFlowRule(rule: {
  name: string;
  action: string;
  enabled?: boolean;
}): Promise<ExchangeFlowRule> {
  return apiJson<ExchangeFlowRule>("/api/v1/switchcraft/exchange/rules", {
    method: "POST",
    body: JSON.stringify({ enabled: true, ...rule }),
  });
}

export async function searchWingetPackages(query: string): Promise<WingetPackage[]> {
  const res = await apiJson<{ packages?: WingetPackage[] }>(
    `/api/v1/switchcraft/winget/search?q=${encodeURIComponent(query.trim())}`,
  );
  return Array.isArray(res.packages) ? res.packages : [];
}

export async function generateWingetManifest(req: {
  package_id: string;
  name: string;
  version: string;
  publisher?: string;
  installer_url?: string;
  sha256?: string;
  silent_switches?: string;
}): Promise<WingetManifestBundle> {
  return apiJson<WingetManifestBundle>("/api/v1/switchcraft/winget/manifest", {
    method: "POST",
    body: JSON.stringify(req),
  });
}

export async function fetchStacksAndHistory(): Promise<{
  stacks: SwitchCraftStack[];
  history: SwitchCraftHistoryItem[];
}> {
  const res = await apiJson<{ stacks?: SwitchCraftStack[]; history?: SwitchCraftHistoryItem[] }>(
    "/api/v1/switchcraft/stacks",
  );
  return {
    stacks: Array.isArray(res.stacks) ? res.stacks : [],
    history: Array.isArray(res.history) ? res.history : [],
  };
}

export async function saveSwitchCraftStack(stack: {
  name: string;
  description?: string;
  app_ids: string[];
}): Promise<SwitchCraftStack> {
  return apiJson<SwitchCraftStack>("/api/v1/switchcraft/stacks", {
    method: "POST",
    body: JSON.stringify(stack),
  });
}

export async function deleteSwitchCraftStack(id: string): Promise<void> {
  await apiJson(`/api/v1/switchcraft/stacks/${encodeURIComponent(id)}`, { method: "DELETE" });
}

export async function runWindowsRelayAction(
  action: WindowsRelayAction,
  payload: Record<string, unknown>,
): Promise<WindowsRelayResult> {
  return apiJson<WindowsRelayResult>(`/api/v1/switchcraft/windows-relay/${encodeURIComponent(action)}`, {
    method: "POST",
    body: JSON.stringify(payload),
  });
}

export function downloadTextFile(filename: string, content: string, mime = "text/plain;charset=utf-8"): void {
  const blob = new Blob([content], { type: mime });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.click();
  URL.revokeObjectURL(url);
}
