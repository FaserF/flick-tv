// SPDX-License-Identifier: GPL-3.0-only
import { useEffect, useState } from "react";
import {
  ArrowDownToLine,
  Clipboard,
  Computer,
  Globe,
  Pause,
  Play,
  Repeat,
  Shuffle,
  SkipBack,
  SkipForward,
  Smartphone,
  Tv,
  Users,
  Volume2,
} from "lucide-react";
import {
  fetchMeshFleetState,
  pullMeshHandoff,
  pushMeshClipboard,
  sendMeshConnectCommand,
  sendMeshTogetherAction,
} from "../../lib/deviceMeshApi";
import type { MeshDevice, MeshFleetState, MeshPlatform } from "../../lib/deviceMeshTypes";

function platformIcon(platform: MeshPlatform) {
  switch (platform) {
    case "android_tv":
      return <Tv className="h-4 w-4" aria-hidden="true" />;
    case "windows_desktop":
      return <Computer className="h-4 w-4" aria-hidden="true" />;
    case "web_pwa":
      return <Globe className="h-4 w-4" aria-hidden="true" />;
    default:
      return <Smartphone className="h-4 w-4" aria-hidden="true" />;
  }
}

export function DeviceMeshConnectPanel({
  onStatus,
  onPullEnvelope,
}: {
  onStatus?: (message: string) => void;
  onPullEnvelope?: (envelope: Record<string, unknown>) => void;
}) {
  const [fleet, setFleet] = useState<MeshFleetState>({ devices: [], clipboard: [], togetherRooms: [] });
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [clipText, setClipText] = useState("");
  const [roomInput, setRoomInput] = useState("");

  useEffect(() => {
    void fetchMeshFleetState().then((res) => {
      setFleet(res);
      const firstActive = res.devices.find((d) => d.online && d.activeActivity?.playback);
      if (firstActive) setSelectedId((prev) => prev ?? firstActive.deviceId);
    });
  }, []);

  const ordered = [...fleet.devices].sort((a, b) => {
    const local = Number(Boolean(b.isLocal)) - Number(Boolean(a.isLocal));
    if (local !== 0) return local;
    const online = Number(Boolean(b.online)) - Number(Boolean(a.online));
    if (online !== 0) return online;
    return a.name.toLowerCase().localeCompare(b.name.toLowerCase());
  });

  const selected: MeshDevice | undefined = ordered.find((d) => d.deviceId === selectedId);
  const playback = selected?.activeActivity?.playback;

  const handleControl = async (action: Parameters<typeof sendMeshConnectCommand>[1], opts?: Parameters<typeof sendMeshConnectCommand>[2]) => {
    if (!selected) return;
    const ack = await sendMeshConnectCommand(selected.deviceId, action, opts);
    onStatus?.(ack.message ?? (ack.ok ? `Sent ${action}` : `Failed ${action}`));
  };

  const handlePull = async (sourceId: string) => {
    const res = await pullMeshHandoff(sourceId);
    if (res.ok && res.envelope) {
      onPullEnvelope?.(res.envelope);
      onStatus?.(`Continuing from ${sourceId}`);
    } else {
      onStatus?.("Nothing active to pull");
    }
  };

  const handleClipboard = async () => {
    const text = clipText.trim();
    if (!text) return;
    const res = await pushMeshClipboard(text);
    if (res.ok && res.item) {
      setFleet((prev) => ({
        ...prev,
        clipboard: [res.item!, ...prev.clipboard.filter((c) => c.text !== text)].slice(0, 20),
      }));
      setClipText("");
      onStatus?.("Clipboard pushed to fleet");
    }
  };

  const handleTogetherJoin = async () => {
    const rid = roomInput.trim() || undefined;
    const res = await sendMeshTogetherAction(rid ? "join" : "create", {
      roomId: rid,
      kind: playback ? "music_audio" : "virtual_app",
      itemId: playback?.trackId ?? "session",
      title: playback?.title ?? "Together Session",
      positionMs: playback?.positionMs ?? 0,
      isPlaying: playback?.isPlaying ?? true,
    });
    if (res.ok && res.room) {
      setFleet((prev) => ({
        ...prev,
        togetherRooms: [res.room!, ...prev.togetherRooms.filter((r) => r.roomId !== res.room!.roomId)],
      }));
      setRoomInput("");
      onStatus?.(`Together room ${res.room.roomId} active`);
    }
  };

  return (
    <section
      aria-label="Device Mesh Connect"
      className="space-y-3 rounded-2xl border border-border bg-bg/80 p-4 backdrop-blur-md"
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="text-sm font-semibold text-text">Fleet Connect &amp; Handoff</h3>
        <span className="text-xs text-text-muted">{ordered.filter((d) => d.online).length} online</span>
      </div>

      <div className="flex flex-wrap gap-2">
        {ordered.map((dev) => {
          const active = dev.deviceId === selectedId;
          return (
            <button
              key={dev.deviceId}
              type="button"
              disabled={!dev.online}
              onClick={() => setSelectedId(dev.deviceId)}
              className={`flex items-center gap-2 rounded-xl border px-3 py-1.5 text-xs transition ${
                active
                  ? "border-accent bg-accent/15 text-accent-text"
                  : "border-border bg-surface text-text hover:bg-surface-2"
              } ${dev.online ? "" : "opacity-45"}`}
            >
              <span className={`h-2 w-2 rounded-full ${dev.online ? "bg-emerald-400" : "bg-zinc-500"}`} />
              {platformIcon(dev.platform)}
              <span className="font-medium">{dev.isLocal ? `${dev.name} (This)` : dev.name}</span>
            </button>
          );
        })}
      </div>

      {selected && playback && (
        <div className="space-y-2 rounded-xl border border-border bg-surface/80 p-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="min-w-0">
              <div className="text-[11px] text-accent-text">Playing on {selected.name}</div>
              <div className="truncate text-sm font-semibold text-text">{playback.title}</div>
              {playback.artist && <div className="truncate text-xs text-text-muted">{playback.artist}</div>}
            </div>
            <div className="flex items-center gap-1">
              <button type="button" aria-label="Shuffle" onClick={() => void handleControl("shuffle", { boolValue: !playback.shuffle })} className="rounded-lg p-1.5 hover:bg-surface-2">
                <Shuffle className={`h-4 w-4 ${playback.shuffle ? "text-accent-text" : "text-text-muted"}`} />
              </button>
              <button type="button" aria-label="Previous" onClick={() => void handleControl("previous")} className="rounded-lg p-1.5 hover:bg-surface-2">
                <SkipBack className="h-4 w-4" />
              </button>
              <button
                type="button"
                aria-label={playback.isPlaying ? "Pause" : "Play"}
                onClick={() => void handleControl(playback.isPlaying ? "pause" : "play")}
                className="rounded-lg bg-accent px-2.5 py-1.5 text-on-accent hover:opacity-90"
              >
                {playback.isPlaying ? <Pause className="h-4 w-4" /> : <Play className="h-4 w-4" />}
              </button>
              <button type="button" aria-label="Next" onClick={() => void handleControl("next")} className="rounded-lg p-1.5 hover:bg-surface-2">
                <SkipForward className="h-4 w-4" />
              </button>
              <button
                type="button"
                aria-label="Repeat"
                onClick={() =>
                  void handleControl("repeat", {
                    stringValue: playback.repeatMode === "off" ? "all" : playback.repeatMode === "all" ? "one" : "off",
                  })
                }
                className="rounded-lg p-1.5 hover:bg-surface-2"
              >
                <Repeat className={`h-4 w-4 ${playback.repeatMode && playback.repeatMode !== "off" ? "text-accent-text" : "text-text-muted"}`} />
              </button>
              <button
                type="button"
                onClick={() => void handlePull(selected.deviceId)}
                className="ml-1 inline-flex items-center gap-1 rounded-lg border border-border bg-surface-2 px-2.5 py-1.5 text-xs font-medium text-text hover:opacity-90"
              >
                <ArrowDownToLine className="h-3.5 w-3.5" />
                Move here
              </button>
            </div>
          </div>
          <div className="flex items-center gap-2 text-xs text-text-muted">
            <Volume2 className="h-3.5 w-3.5" aria-hidden="true" />
            <input
              type="range"
              aria-label="Volume"
              min={0}
              max={1}
              step={0.05}
              defaultValue={playback.volume ?? 0.8}
              onChange={(e) => void handleControl("volume", { numberValue: Number(e.target.value) })}
              className="w-28"
            />
          </div>
        </div>
      )}

      <div className="grid gap-2 md:grid-cols-2">
        <div className="flex items-center gap-2">
          <Clipboard className="h-4 w-4 shrink-0 text-text-muted" aria-hidden="true" />
          <input
            type="text"
            value={clipText}
            onChange={(e) => setClipText(e.target.value)}
            placeholder="Push text to fleet clipboard..."
            className="min-w-0 flex-1 rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-text"
          />
          <button type="button" onClick={() => void handleClipboard()} className="rounded-lg border border-border bg-surface-2 px-2.5 py-1.5 text-xs font-medium text-text">
            Send
          </button>
        </div>
        <div className="flex items-center gap-2">
          <Users className="h-4 w-4 shrink-0 text-text-muted" aria-hidden="true" />
          <input
            type="text"
            value={roomInput}
            onChange={(e) => setRoomInput(e.target.value)}
            placeholder="Together room code (blank = new)"
            className="min-w-0 flex-1 rounded-lg border border-border bg-surface px-2.5 py-1.5 text-xs text-text"
          />
          <button type="button" onClick={() => void handleTogetherJoin()} className="rounded-lg border border-border bg-surface-2 px-2.5 py-1.5 text-xs font-medium text-text">
            Together
          </button>
        </div>
      </div>

      {fleet.togetherRooms.length > 0 && (
        <div className="flex flex-wrap gap-2 text-xs text-accent-text">
          {fleet.togetherRooms.map((r) => (
            <span key={r.roomId} className="rounded-full border border-border bg-surface px-2.5 py-1">
              Room {r.roomId} · {r.participants.length} joined
            </span>
          ))}
        </div>
      )}
    </section>
  );
}
