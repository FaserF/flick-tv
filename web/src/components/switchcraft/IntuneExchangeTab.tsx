// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useState } from "react";
import { Mail, Plus, RefreshCw, Search, Trash2, Upload, UserMinus, UserPlus } from "lucide-react";
import { useI18n } from "../../i18n";
import {
  addGroupMember,
  createEntraGroup,
  deleteEntraGroup,
  fetchEntraGroups,
  fetchGroupMembers,
  fetchIntuneApps,
  fetchIntuneScripts,
  removeGroupMember,
  runExchangeMailflow,
  searchEntraUsers,
  uploadIntuneApp,
  type EntraGroupItem,
  type EntraMemberItem,
  type ExchangeMailflowAction,
  type IntuneAppItem,
  type IntuneScriptItem,
} from "../../lib/switchcraftApi";

const MAILFLOW_ACTIONS: Array<{ id: ExchangeMailflowAction; label: string }> = [
  { id: "test_mail", label: "Test Mail" },
  { id: "search_messages", label: "Search Messages" },
  { id: "get_oof", label: "Get OOF" },
  { id: "set_oof", label: "Set OOF" },
  { id: "get_delegates", label: "Get Delegates" },
  { id: "traffic_stats", label: "Traffic Stats" },
];

export function IntuneExchangeTab({ disabled = false }: { disabled?: boolean }) {
  const { t } = useI18n();
  const [apps, setApps] = useState<IntuneAppItem[]>([]);
  const [scripts, setScripts] = useState<IntuneScriptItem[]>([]);
  const [groups, setGroups] = useState<EntraGroupItem[]>([]);
  const [selectedGroupId, setSelectedGroupId] = useState<string>("");
  const [members, setMembers] = useState<EntraMemberItem[]>([]);
  const [newGroupName, setNewGroupName] = useState("");
  const [userQuery, setUserQuery] = useState("");
  const [userResults, setUserResults] = useState<EntraMemberItem[]>([]);
  const [uploadName, setUploadName] = useState("");
  const [uploadFile, setUploadFile] = useState<File | null>(null);
  const [mailAction, setMailAction] = useState<ExchangeMailflowAction>("test_mail");
  const [mailbox, setMailbox] = useState("");
  const [recipient, setRecipient] = useState("");
  const [mailQuery, setMailQuery] = useState("");
  const [oofMessage, setOofMessage] = useState("");
  const [mailResult, setMailResult] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);

  const load = useCallback(async () => {
    setBusy(true);
    try {
      const [a, s, g] = await Promise.all([fetchIntuneApps(), fetchIntuneScripts(), fetchEntraGroups()]);
      setApps(a);
      setScripts(s);
      setGroups(g);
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

  const handleSelectGroup = async (groupId: string) => {
    setSelectedGroupId(groupId);
    try {
      setMembers(await fetchGroupMembers(groupId));
    } catch {
      setMembers([]);
      setNotice(t("common.error"));
    }
  };

  const handleCreateGroup = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newGroupName.trim() || disabled) return;
    setBusy(true);
    try {
      const created = await createEntraGroup(newGroupName.trim());
      setGroups((prev) => [created, ...prev]);
      setNewGroupName("");
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleDeleteGroup = async (groupId: string) => {
    setBusy(true);
    try {
      await deleteEntraGroup(groupId);
      setGroups((prev) => prev.filter((g) => g.id !== groupId));
      if (selectedGroupId === groupId) {
        setSelectedGroupId("");
        setMembers([]);
      }
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleSearchUsers = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!userQuery.trim() || disabled) return;
    try {
      setUserResults(await searchEntraUsers(userQuery));
    } catch {
      setNotice(t("common.error"));
    }
  };

  const handleAddMember = async (memberId: string) => {
    if (!selectedGroupId) return;
    try {
      await addGroupMember(selectedGroupId, memberId);
      setMembers(await fetchGroupMembers(selectedGroupId));
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    }
  };

  const handleRemoveMember = async (memberId: string) => {
    if (!selectedGroupId) return;
    try {
      await removeGroupMember(selectedGroupId, memberId);
      setMembers((prev) => prev.filter((m) => m.id !== memberId));
    } catch {
      setNotice(t("common.error"));
    }
  };

  const handleUploadApp = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!uploadFile || disabled) return;
    setBusy(true);
    try {
      const form = new FormData();
      form.append("file", uploadFile);
      if (uploadName.trim()) {
        form.append("app_info", JSON.stringify({ display_name: uploadName.trim() }));
      }
      await uploadIntuneApp(form);
      setUploadFile(null);
      setUploadName("");
      setApps(await fetchIntuneApps());
      setNotice(t("common.saved"));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const handleExchangeRun = async (e: React.FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setMailResult(null);
    try {
      const payload: Record<string, unknown> =
        mailAction === "test_mail"
          ? { sender: mailbox, recipient, subject: "SwitchCraft Mail Flow Test" }
          : mailAction === "search_messages"
            ? { mailbox, query: mailQuery }
            : mailAction === "set_oof"
              ? { mailbox, oof_data: { internalReplyMessage: oofMessage, status: "enabled" } }
              : { mailbox };
      const res = await runExchangeMailflow(mailAction, payload);
      setMailResult(JSON.stringify(res, null, 2));
    } catch {
      setNotice(t("common.error"));
    } finally {
      setBusy(false);
    }
  };

  const inputCls = "rounded-lg border border-border bg-bg/70 px-2.5 py-1.5 text-xs text-text";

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
        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2.5">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.intune_apps")} ({apps.length})</h3>
          <form onSubmit={(e) => void handleUploadApp(e)} className="flex flex-wrap gap-1.5">
            <input value={uploadName} onChange={(e) => setUploadName(e.target.value)} disabled={disabled} placeholder="App display name" className={`min-w-[120px] flex-1 ${inputCls}`} />
            <input type="file" aria-label="Upload Intune package" disabled={disabled} onChange={(e) => setUploadFile(e.target.files?.[0] ?? null)} className="text-[11px] text-text-muted max-w-[180px]" />
            <button type="submit" disabled={disabled || busy || !uploadFile} className="inline-flex items-center gap-1 rounded-lg bg-sky-500 px-2.5 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
              <Upload className="h-3 w-3" aria-hidden="true" />
              Upload
            </button>
          </form>
          {apps.length === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
          ) : (
            <ul className="space-y-1.5 text-xs">
              {apps.map((a) => (
                <li key={a.id} className="flex items-center justify-between rounded-lg border border-border bg-bg/60 px-2.5 py-1.5">
                  <span className="truncate font-medium text-text">{a.display_name}</span>
                  <span className="font-mono text-[10px] text-text-muted">{a.version ?? a.platform ?? ""}</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.intune_scripts")} ({scripts.length})</h3>
          {scripts.length === 0 ? (
            <p className="text-xs text-text-muted">{t("switchcraft.none_loaded")}</p>
          ) : (
            <ul className="space-y-1.5 text-xs">
              {scripts.map((s) => (
                <li key={s.id} className="flex items-center justify-between rounded-lg border border-border bg-bg/60 px-2.5 py-1.5">
                  <span className="truncate font-medium text-text">{s.display_name}</span>
                  <span className="text-[10px] text-text-muted">{s.last_run_status ?? s.platform ?? ""}</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2.5">
          <h3 className="text-xs font-semibold text-text">{t("switchcraft.entra_groups")} ({groups.length})</h3>
          <form onSubmit={(e) => void handleCreateGroup(e)} className="flex gap-1.5">
            <input value={newGroupName} onChange={(e) => setNewGroupName(e.target.value)} disabled={disabled} placeholder="New group name" className={`flex-1 ${inputCls}`} />
            <button type="submit" disabled={disabled || busy || !newGroupName.trim()} className="inline-flex items-center gap-1 rounded-lg bg-sky-500 px-2.5 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
              <Plus className="h-3 w-3" aria-hidden="true" />
              {t("switchcraft.add")}
            </button>
          </form>
          <ul className="space-y-1 text-xs">
            {groups.map((g) => (
              <li key={g.id} className={`flex items-center justify-between gap-2 rounded-lg border px-2.5 py-1.5 ${selectedGroupId === g.id ? "border-sky-400/50 bg-sky-500/10" : "border-border bg-bg/60"}`}>
                <button type="button" onClick={() => void handleSelectGroup(g.id)} className="min-w-0 flex-1 truncate text-left font-medium text-text">
                  {g.display_name} <span className="text-[10px] text-text-muted">({g.member_count ?? 0})</span>
                </button>
                <button type="button" onClick={() => void handleDeleteGroup(g.id)} aria-label="Delete group" className="text-err hover:opacity-80">
                  <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                </button>
              </li>
            ))}
          </ul>
          {selectedGroupId && (
            <div className="space-y-2 border-t border-border pt-2">
              <div className="text-[11px] font-semibold text-text">Members ({members.length})</div>
              {members.map((m) => (
                <div key={m.id} className="flex items-center justify-between rounded-lg bg-bg/50 px-2 py-1 text-[11px]">
                  <span className="truncate text-text">{m.display_name ?? m.user_principal_name ?? m.id}</span>
                  <button type="button" onClick={() => void handleRemoveMember(m.id)} aria-label="Remove member" className="text-err">
                    <UserMinus className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                </div>
              ))}
              <form onSubmit={(e) => void handleSearchUsers(e)} className="flex gap-1.5">
                <input value={userQuery} onChange={(e) => setUserQuery(e.target.value)} disabled={disabled} placeholder="Search Entra users…" className={`flex-1 ${inputCls}`} />
                <button type="submit" aria-label="Search Entra users" disabled={disabled || !userQuery.trim()} className="inline-flex items-center gap-1 rounded-lg border border-border px-2 py-1 text-xs text-text">
                  <Search className="h-3 w-3" aria-hidden="true" />
                </button>
              </form>
              {userResults.map((u) => (
                <div key={u.id} className="flex items-center justify-between rounded-lg bg-bg/40 px-2 py-1 text-[11px]">
                  <span className="truncate text-text-muted">{u.display_name ?? u.user_principal_name ?? u.id}</span>
                  <button type="button" onClick={() => void handleAddMember(u.id)} aria-label="Add member" className="inline-flex items-center gap-1 text-ok">
                    <UserPlus className="h-3.5 w-3.5" aria-hidden="true" />
                    Add
                  </button>
                </div>
              ))}
            </div>
          )}
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-4 space-y-2.5">
          <h3 className="flex items-center gap-1.5 text-xs font-semibold text-text">
            <Mail className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" />
            Exchange Mail Flow
          </h3>
          <form onSubmit={(e) => void handleExchangeRun(e)} className="space-y-2">
            <select value={mailAction} onChange={(e) => setMailAction(e.target.value as ExchangeMailflowAction)} disabled={disabled} className={`w-full ${inputCls}`}>
              {MAILFLOW_ACTIONS.map((a) => (
                <option key={a.id} value={a.id}>{a.label}</option>
              ))}
            </select>
            <input value={mailbox} onChange={(e) => setMailbox(e.target.value)} disabled={disabled} placeholder={mailAction === "test_mail" ? "Sender mailbox" : "Mailbox UPN"} className={`w-full ${inputCls}`} />
            {mailAction === "test_mail" && (
              <input value={recipient} onChange={(e) => setRecipient(e.target.value)} disabled={disabled} placeholder="Recipient address" className={`w-full ${inputCls}`} />
            )}
            {mailAction === "search_messages" && (
              <input value={mailQuery} onChange={(e) => setMailQuery(e.target.value)} disabled={disabled} placeholder="Search query" className={`w-full ${inputCls}`} />
            )}
            {mailAction === "set_oof" && (
              <input value={oofMessage} onChange={(e) => setOofMessage(e.target.value)} disabled={disabled} placeholder="Out-of-office reply message" className={`w-full ${inputCls}`} />
            )}
            <button type="submit" disabled={disabled || busy} className="rounded-lg bg-sky-500 px-3 py-1.5 text-xs font-semibold text-on-accent disabled:opacity-50">
              Run Exchange Action
            </button>
          </form>
          {mailResult && <pre className="max-h-40 overflow-auto rounded-lg bg-bg/70 p-2 font-mono text-[10px] text-text">{mailResult}</pre>}
        </section>
      </div>
    </div>
  );
}
