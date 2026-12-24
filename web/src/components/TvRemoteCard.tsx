import { ArrowDown, ArrowLeft, ArrowRight, ArrowUp, ChevronLeft, Home, Power, Tv, Volume2, VolumeX } from "lucide-react";
import { useI18n } from "../i18n";

export function TvRemoteCard({
  remoteEntity,
  onChangeEntity,
  onCommand,
}: {
  remoteEntity: string;
  onChangeEntity: (entityId: string) => void;
  onCommand: (cmd: string) => void;
}) {
  const { t } = useI18n();

  return (
    <section className="rounded-2xl border border-white/10 bg-zinc-900/50 p-5 space-y-4">
      <div className="flex items-center justify-between gap-2">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-white">
          <Tv className="h-4 w-4 text-sky-400" aria-hidden="true" />
          {t("smarthome.remote")}
        </h2>
        <input
          value={remoteEntity}
          onChange={(e) => onChangeEntity(e.target.value)}
          aria-label={t("smarthome.remote_target")}
          className="w-44 rounded-lg border border-white/10 bg-zinc-950/70 px-2 py-1 font-mono text-[11px] text-zinc-300"
        />
      </div>

      <div className="mx-auto grid w-fit grid-cols-3 gap-2">
        <div />
        <button
          type="button"
          onClick={() => onCommand("DPAD_UP")}
          aria-label={t("smarthome.remote_up")}
          className="flex items-center justify-center rounded-xl border border-white/10 bg-zinc-950/80 p-3 text-zinc-100 hover:bg-zinc-800"
        >
          <ArrowUp className="h-4 w-4" aria-hidden="true" />
        </button>
        <div />
        <button
          type="button"
          onClick={() => onCommand("DPAD_LEFT")}
          aria-label={t("smarthome.remote_left")}
          className="flex items-center justify-center rounded-xl border border-white/10 bg-zinc-950/80 p-3 text-zinc-100 hover:bg-zinc-800"
        >
          <ArrowLeft className="h-4 w-4" aria-hidden="true" />
        </button>
        <button
          type="button"
          onClick={() => onCommand("DPAD_CENTER")}
          aria-label={t("smarthome.remote_ok")}
          className="rounded-xl bg-sky-500 p-3 text-xs font-bold text-zinc-950 hover:bg-sky-400"
        >
          {t("smarthome.remote_ok")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("DPAD_RIGHT")}
          aria-label={t("smarthome.remote_right")}
          className="flex items-center justify-center rounded-xl border border-white/10 bg-zinc-950/80 p-3 text-zinc-100 hover:bg-zinc-800"
        >
          <ArrowRight className="h-4 w-4" aria-hidden="true" />
        </button>
        <div />
        <button
          type="button"
          onClick={() => onCommand("DPAD_DOWN")}
          aria-label={t("smarthome.remote_down")}
          className="flex items-center justify-center rounded-xl border border-white/10 bg-zinc-950/80 p-3 text-zinc-100 hover:bg-zinc-800"
        >
          <ArrowDown className="h-4 w-4" aria-hidden="true" />
        </button>
        <div />
      </div>

      <div className="grid grid-cols-3 gap-2">
        <button
          type="button"
          onClick={() => onCommand("BACK")}
          aria-label={t("smarthome.remote_back")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-white/10 bg-zinc-950/70 px-3 py-2 text-xs text-zinc-200 hover:bg-zinc-800"
        >
          <ChevronLeft className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_back")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("HOME")}
          aria-label={t("smarthome.remote_home")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-white/10 bg-zinc-950/70 px-3 py-2 text-xs text-zinc-200 hover:bg-zinc-800"
        >
          <Home className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_home")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("POWER")}
          aria-label={t("smarthome.remote_power")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-rose-500/30 bg-rose-950/40 px-3 py-2 text-xs text-rose-200 hover:bg-rose-900/50"
        >
          <Power className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_power")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("VOLUME_DOWN")}
          aria-label={t("smarthome.remote_vol_down")}
          className="rounded-xl border border-white/10 bg-zinc-950/70 px-3 py-2 text-xs text-zinc-200 hover:bg-zinc-800"
        >
          {t("smarthome.remote_vol_down")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("MUTE")}
          aria-label={t("smarthome.remote_mute")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-white/10 bg-zinc-950/70 px-3 py-2 text-xs text-zinc-200 hover:bg-zinc-800"
        >
          <VolumeX className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_mute")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("VOLUME_UP")}
          aria-label={t("smarthome.remote_vol_up")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-white/10 bg-zinc-950/70 px-3 py-2 text-xs text-zinc-200 hover:bg-zinc-800"
        >
          <Volume2 className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_vol_up")}
        </button>
      </div>
    </section>
  );
}
