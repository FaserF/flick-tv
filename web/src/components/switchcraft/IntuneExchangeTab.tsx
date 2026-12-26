// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Plus, RefreshCw } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  createExchangeFlowRule,
  fetchIntuneExchangeOverview,
  type IntuneExchangeOverview,
} from "../../lib/switchcraftApi";

export function IntuneExchangeTab({ disabled = false }: { disabled?: boolean }) {
  const { t } = useI18n();
  const [data, setData] = useState<IntuneExchangeOverview>({
    apps: [],
    scripts: [],
    groups: [],
    mail_flow_rules: [],
  });
  const [ruleName, setRuleName] = useState("");
  const [ruleAction, setRuleAction] = useState("quarantine");
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    setBusy(true);
    try {
      setData(await fetchIntuneExchangeOverview());
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  }, [t]);

  useEffect(() => {
    if (disabled) return;
    void load();
  }, [disabled, load]);

  const handleAddRule = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!ruleName.trim() || disabled) return;
    setBusy(true);
    try {
      const created = await createExchangeFlowRule({ name: ruleName.trim(), action: ruleAction });
      setData((prev) => ({ ...prev, mail_flow_rules: [created, ...prev.mail_flow_rules] }));
      setRuleName("");
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between gap-2">
        <p className="text-xs text-text-muted">{t("switchcraft.intune_subtitle")}</p>
        <button
          type="button"
          disabled={disabled || busy}
          onClick={() => void load()}
          className="inline-flex items-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2 disabled:opacity-50"
        >
          <RefreshCw className={`h-3.5 w-3.5 ${busy ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          {t("smarthome.refresh")}
        </button>
      </div>
      {notice && <p className="text-xs font-medium text-accent-text">{notice}</p>}

      <div className="grid grid-cols-1 gap-3 md:grid-cols-2">
        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.intune_apps")} ({data.apps.length})</h3>
          {data.apps.length === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
          ) : (
            <ul className="space-y-1.5 text-xs">
              {data.apps.map((a) => (
                <li key={a.id} className="flex items-center justify-between rounded-lg border border-border bg-bg/60 px-2.5 py-1.5">
                  <span className="truncate font-medium text-text">{a.display_name}</span>
                  <span className="font-mono text-[10px] text-text-muted">{a.version ?? a.platform ?? ""}</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.intune_scripts")} ({data.scripts.length})</h3>
          {data.scripts.length === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
          ) : (
            <ul className="space-y-1.5 text-xs">
              {data.scripts.map((s) => (
                <li key={s.id} className="flex items-center justify-between rounded-lg border border-border bg-bg/60 px-2.5 py-1.5">
                  <span className="truncate font-medium text-text">{s.display_name}</span>
                  <span className="text-[10px] text-text-muted">{s.last_run_status ?? s.platform ?? ""}</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.entra_groups")} ({data.groups.length})</h3>
          {data.groups.length === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
          ) : (
            <ul className="space-y-1.5 text-xs">
              {data.groups.map((g) => (
                <li key={g.id} className="flex items-center justify-between rounded-lg border border-border bg-bg/60 px-2.5 py-1.5">
                  <span className="truncate font-medium text-text">{g.display_name}</span>
                  <span className="text-[10px] text-text-muted">{g.member_count ?? 0}</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.exchange_rules")} ({data.mail_flow_rules.length})</h3>
          <form onSubmit={(e) => void handleAddRule(e)} className="flex flex-wrap gap-1.5">
            <input
              value={ruleName}
              onChange={(e) => setRuleName(e.target.value)}
              disabled={disabled}
              placeholder={t("switchcraft.exchange_rule_name")}
              className="min-w-[120px] flex-1 rounded-lg border border-border bg-bg/70 px-2.5 py-1 text-xs text-text"
            />
            <select
              value={ruleAction}
              onChange={(e) => setRuleAction(e.target.value)}
              disabled={disabled}
              className="rounded-lg border border-border bg-bg/70 px-2 py-1 text-xs text-text"
            >
              <option value="quarantine">Quarantine</option>
              <option value="redirect">Redirect</option>
              <option value="tag_header">Tag Header</option>
            </select>
            <button type="submit" disabled={disabled || busy || !ruleName.trim()} className="inline-flex items-center gap-1 rounded-lg bg-sky-500 px-2.5 py-1 text-xs font-semibold text-on-accent disabled:opacity-50">
              <Plus className="h-3 w-3" aria-hidden="true" />
              {t("switchcraft.add")}
            </button>
          </form>
          {data.mail_flow_rules.length === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
          ) : (
            <ul className="space-y-1.5 text-xs">
              {data.mail_flow_rules.map((r) => (
                <li key={r.id} className="flex items-center justify-between rounded-lg border border-border bg-bg/60 px-2.5 py-1.5">
                  <span className="truncate font-medium text-text">{r.name}</span>
                  <span className="text-[10px] text-text-muted">{r.action ?? (r.enabled ? "on" : "off")}</span>
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
    </div>
  );
}
