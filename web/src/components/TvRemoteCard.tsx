import { useState } from "react";
import {
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  ArrowUp,
  Camera,
  ChevronLeft,
  Home,
  Keyboard,
  Moon,
  Power,
  Send,
  Tv,
  Volume2,
  VolumeX,
} from "lucide-react";
import { useI18n } from "../i18n";

export function TvRemoteCard({
  remoteEntity,
  onChangeEntity,
  onCommand,
  onSendText,
}: {
  remoteEntity: string;
  onChangeEntity: (entityId: string) => void;
  onCommand: (cmd: string) => void;
  onSendText?: (text: string) => void;
}) {
  const { t } = useI18n();
  const [showKeyboard, setShowKeyboard] = useState(false);
  const [draft, setDraft] = useState("");

  return (
    <section className="rounded-2xl border border-border bg-surface/50 p-5 space-y-4">
      <div className="flex items-center justify-between gap-2">
        <h2 className="flex items-center gap-2 text-sm font-semibold text-text">
          <Tv className="h-4 w-4 text-sky-400" aria-hidden="true" />
          {t("smarthome.remote")}
        </h2>
        <input
          value={remoteEntity}
          onChange={(e) => onChangeEntity(e.target.value)}
          placeholder="remote.living_room_tv"
          aria-label={t("smarthome.remote_target")}
          className="w-44 rounded-lg border border-border bg-bg/70 px-2 py-1 font-mono text-[11px] text-text-muted"
        />
      </div>

      <div className="mx-auto grid w-fit grid-cols-3 gap-2">
        <div />
        <button
          type="button"
          onClick={() => onCommand("DPAD_UP")}
          aria-label={t("smarthome.remote_up")}
          className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2"
        >
          <ArrowUp className="h-4 w-4" aria-hidden="true" />
        </button>
        <div />
        <button
          type="button"
          onClick={() => onCommand("DPAD_LEFT")}
          aria-label={t("smarthome.remote_left")}
          className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2"
        >
          <ArrowLeft className="h-4 w-4" aria-hidden="true" />
        </button>
        <button
          type="button"
          onClick={() => onCommand("DPAD_CENTER")}
          aria-label={t("smarthome.remote_ok")}
          className="rounded-xl bg-sky-500 p-3 text-xs font-bold text-on-accent hover:bg-sky-400"
        >
          {t("smarthome.remote_ok")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("DPAD_RIGHT")}
          aria-label={t("smarthome.remote_right")}
          className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2"
        >
          <ArrowRight className="h-4 w-4" aria-hidden="true" />
        </button>
        <div />
        <button
          type="button"
          onClick={() => onCommand("DPAD_DOWN")}
          aria-label={t("smarthome.remote_down")}
          className="flex items-center justify-center rounded-xl border border-border bg-bg/80 p-3 text-text hover:bg-surface-2"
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
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
        >
          <ChevronLeft className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_back")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("HOME")}
          aria-label={t("smarthome.remote_home")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
        >
          <Home className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_home")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("POWER")}
          aria-label={t("smarthome.remote_power")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-rose-500/30 bg-rose-950/40 px-3 py-2 text-xs text-err hover:bg-rose-900/50"
        >
          <Power className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_power")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("VOLUME_DOWN")}
          aria-label={t("smarthome.remote_vol_down")}
          className="rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
        >
          {t("smarthome.remote_vol_down")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("MUTE")}
          aria-label={t("smarthome.remote_mute")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
        >
          <VolumeX className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_mute")}
        </button>
        <button
          type="button"
          onClick={() => onCommand("VOLUME_UP")}
          aria-label={t("smarthome.remote_vol_up")}
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
        >
          <Volume2 className="h-3.5 w-3.5" aria-hidden="true" />
          {t("smarthome.remote_vol_up")}
        </button>
      </div>

      <div className="grid grid-cols-3 gap-2">
        <button
          type="button"
          onClick={() => setShowKeyboard((v) => !v)}
          aria-label="Keyboard input"
          className={`inline-flex items-center justify-center gap-1 rounded-xl border px-3 py-2 text-xs transition ${
            showKeyboard
              ? "border-sky-500/60 bg-sky-500/20 text-sky-200"
              : "border-border bg-bg/70 text-text hover:bg-surface-2"
          }`}
        >
          <Keyboard className="h-3.5 w-3.5" aria-hidden="true" />
          Text
        </button>
        <button
          type="button"
          onClick={() => onCommand("SCREEN_OFF_AUDIO")}
          aria-label="Screen off keep audio"
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
        >
          <Moon className="h-3.5 w-3.5" aria-hidden="true" />
          Dim
        </button>
        <button
          type="button"
          onClick={() => onCommand("SCREENSHOT")}
          aria-label="Capture TV screenshot"
          className="inline-flex items-center justify-center gap-1 rounded-xl border border-border bg-bg/70 px-3 py-2 text-xs text-text hover:bg-surface-2"
        >
          <Camera className="h-3.5 w-3.5" aria-hidden="true" />
          Shot
        </button>
      </div>

      {showKeyboard && (
        <form
          className="flex gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            const txt = draft.trim();
            if (!txt) return;
            if (onSendText) onSendText(txt);
            else onCommand(`INPUT_TEXT:${txt}`);
            setDraft("");
          }}
        >
          <input
            value={draft}
            onChange={(e) => setDraft(e.target.value)}
            placeholder="Send text to TV..."
            className="flex-1 rounded-xl border border-border bg-bg/80 px-3 py-2 text-xs text-text outline-none focus:border-sky-400"
          />
          <button
            type="submit"
            aria-label="Send text"
            className="inline-flex items-center gap-1 rounded-xl bg-sky-500 px-3 py-2 text-xs font-semibold text-on-accent hover:bg-sky-400"
          >
            <Send className="h-3.5 w-3.5" aria-hidden="true" />
          </button>
        </form>
      )}
    </section>
  );
}
