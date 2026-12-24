import { useCallback, useEffect, useState } from "react";
import { Archive, Download, Lightbulb, RefreshCw, Thermometer, Trash2, UploadCloud } from "lucide-react";
import { useI18n } from "../i18n";
import { TvRemoteCard } from "./TvRemoteCard";
import { HandoffActionButton } from "./handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../lib/handoffTypes";
import {
  callSmartHomeService,
  createLauncherBackupSnapshot,
  deleteLauncherBackup,
  fetchEcosystemSnapshot,
  fetchFleetUpdateStatus,
  getLauncherBackupDownloadUrl,
  listLauncherBackups,
  resolveFleetUpdate,
  sendTvRemoteCommand,
  toggleSmartHomeEntity,
  type BackupEntry,
  type UpdateStatus,
} from "../lib/ecosystemApi";

interface EntityCardSpec {
  key: string;
  entityId: string;
  labelKey: string;
  kind: "toggle" | "sensor";
}

const DEFAULT_ENTITIES: EntityCardSpec[] = [
  { key: "gaming_pc_power", entityId: "input_boolean.fabian_pc_strom", labelKey: "smarthome.entity_pc_power", kind: "toggle" },
  { key: "power_watts", entityId: "sensor.shellypro3em_007007427c18_leistung", labelKey: "smarthome.entity_power_watts", kind: "sensor" },
  { key: "weather_ebersberg", entityId: "weather.ebersberg_ebersberg", labelKey: "smarthome.entity_weather", kind: "sensor" },
  { key: "washing_machine", entityId: "sensor.washing_machine_mode", labelKey: "smarthome.entity_washing", kind: "sensor" },
  { key: "commute_s6", entityId: "sensor.zorneding_departures_via_starnberg_nord", labelKey: "smarthome.entity_commute", kind: "sensor" },
];

export function SmartHomeView({ onHandoff }: { onHandoff?: (payload: UniversalHandoffPayload) => void } = {}) {
  const { t } = useI18n();
  const [entityStates, setEntityStates] = useState<Record<string, string>>({});
  const [entityIds, setEntityIds] = useState<Record<string, string>>({});
  const [brightness, setBrightness] = useState(75);
  const [targetTemp, setTargetTemp] = useState(21);
  const [backups, setBackups] = useState<BackupEntry[]>([]);
  const [updates, setUpdates] = useState<UpdateStatus | null>(null);
  const [remoteEntity, setRemoteEntity] = useState("remote.smart_tv_pro");
  const [feedback, setFeedback] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);

  const loadAll = useCallback(async () => {
    setLoading(true);
    const [ecoRes, backupsRes, updatesRes] = await Promise.allSettled([
      fetchEcosystemSnapshot(),
      listLauncherBackups("default"),
      fetchFleetUpdateStatus(),
    ]);
    if (ecoRes.status === "fulfilled") {
      setEntityStates(ecoRes.value.states ?? {});
      setEntityIds(ecoRes.value.entities ?? {});
    }
    if (backupsRes.status === "fulfilled") setBackups(backupsRes.value);
    if (updatesRes.status === "fulfilled") setUpdates(updatesRes.value);
    setLoading(false);
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  const handleToggle = async (key: string, fallbackId: string) => {
    const eid = entityIds[key] ?? fallbackId;
    const prev = entityStates[key] ?? "off";
    setEntityStates((s) => ({ ...s, [key]: prev === "on" ? "off" : "on" }));
    try {
      await toggleSmartHomeEntity(eid);
    } catch {
      setFeedback(t("common.error"));
    }
  };

  const handleBrightness = async (value: number) => {
    setBrightness(value);
    try {
      await callSmartHomeService("light.living_room", "turn_on", { brightness_pct: value });
    } catch {
      // Offline graceful degradation
    }
  };

  const handleTemp = async (value: number) => {
    setTargetTemp(value);
    try {
      await callSmartHomeService("climate.living_room", "set_temperature", { temperature: value });
    } catch {
      // Offline graceful degradation
    }
  };

  const handleRemote = async (cmd: string) => {
    setFeedback(t("smarthome.remote_sent", { cmd }));
    try {
      await sendTvRemoteCommand(cmd, remoteEntity);
    } catch {
      // Keep confirmation unobtrusive when TV offline
    }
  };

  const handleCreateBackup = async () => {
    try {
      const created = await createLauncherBackupSnapshot("default");
      if (created) setBackups((prev) => [created, ...prev]);
      setFeedback(t("smarthome.backup_created"));
    } catch {
      setFeedback(t("common.error"));
    }
  };

  const handleDeleteBackup = async (id: string) => {
    setBackups((prev) => prev.filter((b) => b.backup_id !== id));
    try {
      await deleteLauncherBackup(id, "default");
    } catch {
      // ignore if already removed
    }
  };

  const handleCheckUpdates = async () => {
    try {
      const fresh = await fetchFleetUpdateStatus();
      setUpdates(fresh);
    } catch {
      setFeedback(t("common.error"));
    }
  };

  const handleResolveUpdate = async () => {
    try {
      const fresh = await resolveFleetUpdate(updates?.platform ?? "web", updates?.channel ?? "beta");
      setUpdates(fresh);
      setFeedback(t("common.action_done"));
    } catch {
      setFeedback(t("common.error"));
    }
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h1 className="text-xl font-semibold text-text">{t("smarthome.title")}</h1>
          <p className="text-sm text-text-muted">{t("smarthome.subtitle")}</p>
        </div>
        <div className="flex items-center gap-2">
          {feedback && <span className="text-xs text-accent-text">{feedback}</span>}
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "virtual_app",
              title: t("smarthome.title"),
              virtual_app_id: "google_home",
              virtual_app_route: "smarthome",
              virtual_app_state_json: JSON.stringify({ states: entityStates, remote: remoteEntity }),
            }}
          />
          <button
            type="button"
            onClick={() => void loadAll()}
            aria-label={t("smarthome.refresh")}
            className="inline-flex items-center gap-1.5 rounded-xl border border-border bg-surface px-3 py-2 text-xs text-text hover:bg-surface-2"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>{t("smarthome.refresh")}</span>
          </button>
        </div>
      </div>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-4">
          <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
            <Lightbulb className="h-4 w-4 text-amber-400" aria-hidden="true" />
            {t("smarthome.entities")}
          </h2>

          <div className="space-y-2">
            {DEFAULT_ENTITIES.map((item) => {
              const rawState = entityStates[item.key];
              const isOn = rawState === "on";
              return (
                <div
                  key={item.key}
                  className="flex items-center justify-between rounded-xl border border-border bg-bg/60 px-3.5 py-2.5 text-xs"
                >
                  <span className="font-medium text-text">{t(item.labelKey)}</span>
                  {item.kind === "toggle" ? (
                    <button
                      type="button"
                      onClick={() => void handleToggle(item.key, item.entityId)}
                      aria-label={`${t("smarthome.toggle")} ${t(item.labelKey)}`}
                      className={`rounded-lg px-3 py-1 font-semibold transition ${
                        isOn ? "bg-emerald-500 text-on-accent" : "border border-border bg-surface text-text-muted"
                      }`}
                    >
                      {isOn ? t("smarthome.state_on") : t("smarthome.state_off")}
                    </button>
                  ) : (
                    <span className="font-mono text-text-muted">
                      {loading ? t("common.loading") : rawState || t("smarthome.state_unavailable")}
                    </span>
                  )}
                </div>
              );
            })}
          </div>

          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 pt-1">
            <label className="rounded-xl border border-border bg-bg/50 p-3 text-xs text-text-muted">
              <div className="mb-1.5 flex items-center justify-between">
                <span>{t("smarthome.brightness")}</span>
                <span className="font-mono text-warn">{brightness}%</span>
              </div>
              <input
                type="range"
                min={0}
                max={100}
                value={brightness}
                aria-label={t("smarthome.brightness")}
                onChange={(e) => void handleBrightness(Number(e.target.value))}
                className="w-full accent-amber-400"
              />
            </label>
            <label className="rounded-xl border border-border bg-bg/50 p-3 text-xs text-text-muted">
              <div className="mb-1.5 flex items-center justify-between">
                <span className="inline-flex items-center gap-1">
                  <Thermometer className="h-3.5 w-3.5 text-sky-400" aria-hidden="true" />
                  {t("smarthome.temperature")}
                </span>
                <span className="font-mono text-accent-text">{targetTemp}°C</span>
              </div>
              <input
                type="range"
                min={16}
                max={26}
                step={0.5}
                value={targetTemp}
                aria-label={t("smarthome.temperature")}
                onChange={(e) => void handleTemp(Number(e.target.value))}
                className="w-full accent-sky-400"
              />
            </label>
          </div>
        </section>

        <TvRemoteCard
          remoteEntity={remoteEntity}
          onChangeEntity={setRemoteEntity}
          onCommand={(cmd) => void handleRemote(cmd)}
        />

        <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-3">
          <div className="flex items-center justify-between gap-2">
            <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
              <Archive className="h-4 w-4 text-emerald-400" aria-hidden="true" />
              {t("smarthome.backups")}
            </h2>
            <button
              type="button"
              onClick={() => void handleCreateBackup()}
              aria-label={t("smarthome.backup_create")}
              className="inline-flex items-center gap-1 rounded-xl bg-emerald-500 px-3 py-1.5 text-xs font-semibold text-on-accent hover:bg-emerald-400"
            >
              <UploadCloud className="h-3.5 w-3.5" aria-hidden="true" />
              {t("smarthome.backup_create")}
            </button>
          </div>
          {backups.length === 0 ? (
            <p className="rounded-xl border border-dashed border-border p-4 text-xs text-text-muted">{t("smarthome.backup_empty")}</p>
          ) : (
            <ul className="space-y-2 max-h-52 overflow-y-auto pr-1">
              {backups.map((b) => (
                <li key={b.backup_id} className="flex items-center justify-between gap-2 rounded-xl border border-border bg-bg/60 px-3 py-2 text-xs">
                  <div className="min-w-0">
                    <div className="truncate font-mono text-text">{b.backup_id}</div>
                    <div className="text-[11px] text-text-subtle">{b.note || t("smarthome.backup_device", { id: b.device_id ?? "default" })}</div>
                  </div>
                  <div className="flex shrink-0 gap-1">
                    <a
                      href={getLauncherBackupDownloadUrl(b.backup_id, b.device_id ?? "default")}
                      download
                      aria-label={t("smarthome.backup_restore")}
                      onClick={() => setFeedback(t("smarthome.backup_restored"))}
                      className="inline-flex items-center justify-center rounded-lg border border-border bg-surface px-2 py-1 text-accent-text hover:bg-surface-2"
                    >
                      <Download className="h-3.5 w-3.5" aria-hidden="true" />
                    </a>
                    <button
                      type="button"
                      onClick={() => void handleDeleteBackup(b.backup_id)}
                      aria-label={t("smarthome.backup_delete")}
                      className="rounded-lg border border-border bg-surface px-2 py-1 text-err hover:bg-surface-2"
                    >
                      <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-3">
          <div className="flex items-center justify-between gap-2">
            <h2 className="text-sm font-semibold text-text">{t("smarthome.updates")}</h2>
            <button
              type="button"
              onClick={() => void handleCheckUpdates()}
              aria-label={t("smarthome.updates_check")}
              className="rounded-xl border border-border bg-bg/70 px-3 py-1.5 text-xs text-text hover:bg-surface-2"
            >
              {t("smarthome.updates_check")}
            </button>
          </div>
          <div className="rounded-xl border border-border bg-bg/60 p-4 space-y-2 text-xs">
            <div className="flex justify-between">
              <span className="text-text-muted">{t("smarthome.updates_current")}</span>
              <span className="font-mono text-text">{updates?.current_version ? `v${updates.current_version}` : "—"}</span>
            </div>
            <div className="flex justify-between">
              <span className="text-text-muted">{t("smarthome.updates_latest")}</span>
              <span className="font-mono text-accent-text">{updates?.latest_version ? `v${updates.latest_version}` : "—"}</span>
            </div>
            <p className={`pt-1 font-medium ${updates?.has_update ? "text-warn" : "text-emerald-400"}`}>
              {updates?.has_update
                ? t("smarthome.updates_available", { version: updates.latest_version ?? "" })
                : t("smarthome.updates_up_to_date")}
            </p>
            {updates?.has_update && (
              <button
                type="button"
                onClick={() => void handleResolveUpdate()}
                className="mt-2 rounded-xl bg-amber-500 px-3 py-1.5 font-semibold text-on-accent hover:bg-amber-400"
              >
                {t("smarthome.updates_apply")}
              </button>
            )}
          </div>
        </section>
      </div>
    </div>
  );
}
