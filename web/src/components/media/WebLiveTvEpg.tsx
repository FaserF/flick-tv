// SPDX-License-Identifier: GPL-3.0-only
import { useCallback, useEffect, useMemo, useState } from "react";
import { Circle, RefreshCw, Star, Tv } from "lucide-react";
import {
  createDvrTimer,
  fetchLiveTvChannels,
  fetchLiveTvEpg,
  type LiveTvChannel,
  type LiveTvProgram,
} from "../../media/cinemaApi";
import { HandoffActionButton } from "../handoff/HandoffActionButton";
import type { UniversalHandoffPayload } from "../../lib/handoffTypes";

const SLOT_COUNT = 6; // 6 x 30m = 3-hour 2D EPG window
const SLOT_MINUTES = 30;
const WINDOW_MS = SLOT_COUNT * SLOT_MINUTES * 60 * 1000;

function floorHalfHour(ts: number): number {
  const step = SLOT_MINUTES * 60 * 1000;
  return Math.floor(ts / step) * step;
}

function formatSlotTime(ts: number): string {
  const d = new Date(ts);
  return `${String(d.getHours()).padStart(2, "0")}:${String(d.getMinutes()).padStart(2, "0")}`;
}

export function WebLiveTvEpg({ onHandoff }: { onHandoff?: (payload: UniversalHandoffPayload) => void } = {}) {
  const [channels, setChannels] = useState<LiveTvChannel[]>([]);
  const [programs, setPrograms] = useState<LiveTvProgram[]>([]);
  const [configured, setConfigured] = useState<boolean | null>(null);
  const [favOnly, setFavOnly] = useState(false);
  const [active, setActive] = useState<LiveTvChannel | null>(null);
  const [recordedIds, setRecordedIds] = useState<Set<string>>(() => new Set());
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState(false);
  const [nowMs, setNowMs] = useState(() => Date.now());

  useEffect(() => {
    const id = window.setInterval(() => setNowMs(Date.now()), 30_000);
    return () => window.clearInterval(id);
  }, []);

  const windowStart = useMemo(() => floorHalfHour(nowMs), [nowMs]);
  const slots = useMemo(
    () => Array.from({ length: SLOT_COUNT }, (_, i) => windowStart + i * SLOT_MINUTES * 60 * 1000),
    [windowStart],
  );
  const nowPct = Math.min(100, Math.max(0, ((nowMs - windowStart) / WINDOW_MS) * 100));

  const load = useCallback(async () => {
    const [chRes, epgRes] = await Promise.allSettled([fetchLiveTvChannels(100), fetchLiveTvEpg("", 150)]);
    if (chRes.status === "fulfilled") {
      setConfigured(chRes.value.configured !== false);
      setChannels(chRes.value.channels ?? chRes.value.items ?? []);
      setError(false);
    } else {
      setError(true);
    }
    if (epgRes.status === "fulfilled") {
      setPrograms(epgRes.value.programs ?? []);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  const visible = favOnly ? channels.filter((c) => c.is_favorite) : channels;

  const programsByChannel = useMemo(() => {
    const map = new Map<string, LiveTvProgram[]>();
    for (const p of programs) {
      const list = map.get(p.channel_id) ?? [];
      list.push(p);
      map.set(p.channel_id, list);
    }
    return map;
  }, [programs]);

  const handleRecord = async (ch: LiveTvChannel, prog?: LiveTvProgram) => {
    const key = prog?.id || ch.id;
    try {
      await createDvrTimer({
        Name: prog?.title || ch.program_title || ch.name,
        ChannelId: ch.id,
        ProgramId: prog?.id,
        StartDate: prog?.start || ch.program_start || new Date().toISOString(),
        EndDate: prog?.end || ch.program_end || new Date(Date.now() + 60 * 60 * 1000).toISOString(),
      });
      setRecordedIds((prev) => new Set(prev).add(key));
      setNotice(`DVR recording scheduled: ${prog?.title || ch.name}`);
      window.setTimeout(() => setNotice(null), 3500);
    } catch (err) {
      setNotice(err instanceof Error ? `Could not schedule DVR timer: ${err.message}` : "Could not schedule DVR timer.");
      window.setTimeout(() => setNotice(null), 3500);
    }
  };

  return (
    <section className="space-y-4 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-5 backdrop-blur-xl">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-center gap-2 text-[var(--faserf-text)]">
          <Tv className="h-5 w-5 text-[var(--faserf-accent)]" aria-hidden="true" />
          <h2 className="text-base font-semibold">Live TV &amp; 2D EPG (Jellyfin / Emby)</h2>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <HandoffActionButton
            onOpen={onHandoff}
            payload={{
              kind: "live_tv",
              title: active?.name || "Live TV",
              subtitle: active?.program_title,
              item_id: active?.id,
              stream_url: active?.stream_url,
              virtual_app_id: "live_tv",
              virtual_app_route: "media",
            }}
          />
          <button
            type="button"
            onClick={() => setFavOnly((v) => !v)}
            className={`inline-flex min-h-[36px] items-center gap-1.5 rounded-full px-3 text-xs font-medium transition ${
              favOnly
                ? "bg-[var(--faserf-accent)] text-on-accent"
                : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"
            }`}
          >
            <Star className="h-3.5 w-3.5" aria-hidden="true" />
            {favOnly ? "Favorites" : "All Channels"}
          </button>
          <button
            type="button"
            aria-label="Refresh Live TV EPG"
            onClick={() => void load()}
            className="inline-flex min-h-[36px] items-center gap-1 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 text-xs text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" /> Refresh
          </button>
        </div>
      </div>

      {notice && (
        <div role="status" className="rounded-xl border border-[var(--faserf-accent)]/35 bg-[color-mix(in_oklch,var(--faserf-accent)_12%,transparent)] px-3 py-1.5 text-xs text-[var(--faserf-text)]">
          {notice}
        </div>
      )}

      {active?.stream_url && (
        <div className="space-y-2 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)] p-2.5">
          <div className="flex items-center justify-between text-xs">
            <span className="font-semibold text-[var(--faserf-accent)]">
              Now Watching: {active.name} {active.program_title ? `· ${active.program_title}` : ""}
            </span>
            <button
              type="button"
              onClick={() => void handleRecord(active)}
              className="inline-flex items-center gap-1 rounded-full bg-[var(--faserf-err)]/20 px-2.5 py-1 text-[11px] font-semibold text-[var(--faserf-err)]"
            >
              <Circle className="h-2.5 w-2.5 fill-current" aria-hidden="true" /> Record DVR
            </button>
          </div>
          <video controls autoPlay src={active.stream_url} className="max-h-[340px] w-full rounded-xl" />
        </div>
      )}

      {(error || (configured === false && channels.length === 0)) && (
        <div className="rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
          Connect Jellyfin or Emby in Media Hub settings to browse Live TV channels and the 2D EPG timeline.
        </div>
      )}

      {!error && configured === true && visible.length === 0 && (
        <div className="rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
          {favOnly ? "No favorite Live TV channels yet. Switch to All Channels." : "No Live TV channels reported by server."}
        </div>
      )}

      {visible.length > 0 && (
        <div className="overflow-x-auto rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-bg)]/50">
          <div className="min-w-[680px]">
            {/* 2D Time Axis Header */}
            <div className="grid grid-cols-[180px_1fr] border-b border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[11px] font-semibold text-[var(--faserf-text-muted)]">
              <div className="sticky left-0 z-10 border-r border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] px-3 py-2">
                Channel
              </div>
              <div className="relative grid grid-cols-6">
                <span
                  aria-label={`Current time ${formatSlotTime(nowMs)}`}
                  className="pointer-events-none absolute top-0.5 z-20 -translate-x-1/2 rounded-full bg-[var(--faserf-accent)] px-1.5 py-0.5 font-mono text-[9px] font-bold text-on-accent"
                  style={{ left: `${nowPct}%` }}
                >
                  {formatSlotTime(nowMs)}
                </span>
                {slots.map((ts) => (
                  <div key={ts} className="border-r border-[var(--faserf-glass-border)]/50 px-2 py-2 font-mono">
                    {formatSlotTime(ts)}
                  </div>
                ))}
              </div>
            </div>

            {/* Channel Rows */}
            <div className="divide-y divide-[var(--faserf-glass-border)]/60">
              {visible.map((ch) => {
                const chProgs = programsByChannel.get(ch.id) ?? [];
                const fallbackProg: LiveTvProgram = {
                  id: `now-${ch.id}`,
                  channel_id: ch.id,
                  title: ch.program_title || ch.current_program || "Live Broadcast",
                  start: ch.program_start || new Date(windowStart).toISOString(),
                  end: ch.program_end || new Date(windowStart + 60 * 60 * 1000).toISOString(),
                };
                const rowProgs = chProgs.length > 0 ? chProgs : [fallbackProg];

                return (
                  <div key={ch.id} className="grid grid-cols-[180px_1fr] text-xs">
                    <button
                      type="button"
                      onClick={() => setActive(ch)}
                      className="sticky left-0 z-10 flex items-center justify-between gap-2 border-r border-[var(--faserf-glass-border)] bg-[var(--faserf-surface)] px-3 py-2.5 text-left transition hover:bg-[var(--faserf-glass-surface-2)]"
                    >
                      <span className="truncate font-semibold text-[var(--faserf-text)]">
                        {ch.number ? `${ch.number} · ` : ""}
                        {ch.name}
                      </span>
                      {ch.is_favorite && <Star className="h-3 w-3 shrink-0 text-[var(--faserf-warn)]" fill="currentColor" />}
                    </button>

                    <div className="relative min-h-[48px] bg-[var(--faserf-bg)]/30">
                      <span
                        aria-hidden="true"
                        className="pointer-events-none absolute inset-y-0 z-10 w-0.5 bg-[var(--faserf-accent)]"
                        style={{ left: `${nowPct}%` }}
                      />
                      {rowProgs.map((prog) => {
                        const startMs = Date.parse(prog.start) || windowStart;
                        const endMs = Date.parse(prog.end) || startMs + 60 * 60 * 1000;
                        const clampedStart = Math.max(windowStart, startMs);
                        const clampedEnd = Math.min(windowStart + WINDOW_MS, Math.max(clampedStart + 15 * 60 * 1000, endMs));
                        if (clampedEnd <= windowStart || clampedStart >= windowStart + WINDOW_MS) return null;
                        const leftPct = ((clampedStart - windowStart) / WINDOW_MS) * 100;
                        const widthPct = Math.max(10, ((clampedEnd - clampedStart) / WINDOW_MS) * 100);
                        const isRec = recordedIds.has(prog.id);

                        return (
                          <div
                            key={prog.id}
                            style={{ left: `${leftPct}%`, width: `${Math.min(100 - leftPct, widthPct)}%` }}
                            className="absolute inset-y-1 flex items-center justify-between gap-1 overflow-hidden rounded-xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 transition hover:border-[var(--faserf-accent)]/50"
                          >
                            <button
                              type="button"
                              onClick={() => setActive(ch)}
                              className="min-w-0 flex-1 truncate text-left font-medium text-[var(--faserf-text)]"
                              title={prog.title}
                            >
                              {prog.title}
                            </button>
                            <button
                              type="button"
                              aria-label={`Record ${prog.title}`}
                              onClick={() => void handleRecord(ch, prog)}
                              className={`shrink-0 rounded-full p-1 transition ${
                                isRec
                                  ? "bg-[var(--faserf-err)] text-on-err"
                                  : "text-[var(--faserf-text-muted)] hover:bg-[var(--faserf-glass-surface-3)] hover:text-[var(--faserf-err)]"
                              }`}
                            >
                              <Circle className="h-2.5 w-2.5 fill-current" aria-hidden="true" />
                            </button>
                          </div>
                        );
                      })}
                    </div>
                  </div>
                );
              })}
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
