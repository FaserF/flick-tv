// SPDX-License-Identifier: GPL-3.0-only
import { ChevronDown, ChevronUp, ListMusic, Plus, Search, Trash2, Users } from "lucide-react";
import type { GuestCatalogSearchItem, SharedSessionState } from "../../lib/sharedSessionTypes";

export function GuestSessionQueueAndSearch({
  state,
  searchQuery,
  searchResults,
  searching,
  manualInput,
  onSearchQueryChange,
  onSearchSubmit,
  onManualInputChange,
  onManualAddSubmit,
  onAddItem,
  onReorder,
  onRemove,
}: {
  state: SharedSessionState;
  searchQuery: string;
  searchResults: GuestCatalogSearchItem[];
  searching: boolean;
  manualInput: string;
  onSearchQueryChange: (value: string) => void;
  onSearchSubmit: (e: React.FormEvent) => void;
  onManualInputChange: (value: string) => void;
  onManualAddSubmit: (e: React.FormEvent) => void;
  onAddItem: (item: GuestCatalogSearchItem) => void;
  onReorder: (itemId: string, direction: "up" | "down") => void;
  onRemove: (itemId: string) => void;
}) {
  const perms = state.permissions;
  const meId = state.me?.id;

  return (
    <>
      {perms.queueAdd && (
        <section className="space-y-3 rounded-3xl border border-border bg-surface/80 p-4">
          <form onSubmit={onSearchSubmit} className="flex gap-2">
            <div className="relative flex-1">
              <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-text-subtle" aria-hidden="true" />
              <input
                value={searchQuery}
                onChange={(e) => onSearchQueryChange(e.target.value)}
                placeholder="Search tracks to add to queue..."
                className="w-full rounded-xl border border-border bg-bg py-2 pl-9 pr-3 text-sm text-text"
              />
            </div>
            <button
              type="submit"
              disabled={searching}
              className="rounded-xl bg-[var(--faserf-accent)] px-4 py-2 text-xs font-semibold text-on-accent disabled:opacity-50"
            >
              {searching ? "..." : "Search"}
            </button>
          </form>

          {searchResults.length > 0 && (
            <ul className="divide-y divide-border rounded-2xl border border-border bg-bg/70">
              {searchResults.map((track) => (
                <li key={track.id} className="flex items-center justify-between gap-2 px-3 py-2 text-xs">
                  <div className="min-w-0">
                    <div className="truncate font-medium text-text">{track.title}</div>
                    {track.artist && <div className="truncate text-text-muted">{track.artist}</div>}
                  </div>
                  <button
                    type="button"
                    aria-label={`Add ${track.title}`}
                    onClick={() => onAddItem(track)}
                    className="inline-flex shrink-0 items-center gap-1 rounded-full bg-[var(--faserf-accent-soft)] px-3 py-1.5 text-[11px] font-semibold text-text hover:opacity-90"
                  >
                    <Plus className="h-3.5 w-3.5" aria-hidden="true" /> Add
                  </button>
                </li>
              ))}
            </ul>
          )}

          <form onSubmit={onManualAddSubmit} className="flex gap-2">
            <input
              value={manualInput}
              onChange={(e) => onManualInputChange(e.target.value)}
              placeholder="Or paste a track title / URL..."
              className="flex-1 rounded-xl border border-border bg-bg px-3 py-1.5 text-xs text-text"
            />
            <button
              type="submit"
              className="rounded-xl border border-border bg-surface-2 px-3 py-1.5 text-xs font-medium text-text hover:bg-surface"
            >
              Add URL/Title
            </button>
          </form>
        </section>
      )}

      {perms.queueView && (
        <section className="space-y-3 rounded-3xl border border-border bg-surface/80 p-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2 text-sm font-semibold text-text">
              <ListMusic className="h-4 w-4 text-accent-text" aria-hidden="true" />
              <span>Up Next ({state.queue.length})</span>
            </div>
            <span className="rounded-full border border-border bg-bg px-2.5 py-0.5 text-[11px] font-medium text-text-muted">
              {state.queueMode === "round_robin" ? "Fair Round-Robin" : "FIFO"}
            </span>
          </div>
          {state.queue.length === 0 ? (
            <p className="text-xs text-text-subtle">Queue is empty. Add a track to keep the music going!</p>
          ) : (
            <ul className="space-y-2">
              {state.queue.map((item, idx) => {
                const canDelete = Boolean(
                  perms.queueRemoveAny || (perms.queueRemoveOwn && meId && item.addedByParticipantId === meId),
                );
                return (
                  <li key={item.id} className="flex items-center justify-between gap-2 rounded-2xl border border-border bg-bg/70 px-3 py-2.5 text-xs">
                    <div className="min-w-0 flex-1">
                      <div className="truncate font-medium text-text">{item.title}</div>
                      <div className="flex flex-wrap items-center gap-1.5 text-[11px] text-text-muted">
                        {item.artist && <span>{item.artist}</span>}
                        <span className="rounded-full bg-surface-2 px-2 py-0.5 text-[10px] text-text-subtle">
                          Added by {item.addedByName}
                        </span>
                      </div>
                    </div>
                    <div className="flex shrink-0 items-center gap-1">
                      {perms.queueReorder && (
                        <>
                          <button
                            type="button"
                            aria-label={`Move up ${item.title}`}
                            disabled={idx === 0}
                            onClick={() => onReorder(item.id, "up")}
                            className="rounded-lg p-1.5 text-text-muted hover:bg-surface-2 hover:text-text disabled:opacity-30"
                          >
                            <ChevronUp className="h-3.5 w-3.5" aria-hidden="true" />
                          </button>
                          <button
                            type="button"
                            aria-label={`Move down ${item.title}`}
                            disabled={idx === state.queue.length - 1}
                            onClick={() => onReorder(item.id, "down")}
                            className="rounded-lg p-1.5 text-text-muted hover:bg-surface-2 hover:text-text disabled:opacity-30"
                          >
                            <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />
                          </button>
                        </>
                      )}
                      {canDelete && (
                        <button
                          type="button"
                          aria-label={`Remove ${item.title}`}
                          onClick={() => onRemove(item.id)}
                          className="rounded-lg p-1.5 text-text-subtle hover:bg-red-500/10 hover:text-err"
                        >
                          <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                        </button>
                      )}
                    </div>
                  </li>
                );
              })}
            </ul>
          )}
        </section>
      )}

      <section className="flex flex-wrap items-center gap-2 rounded-2xl border border-border bg-surface/60 px-4 py-3 text-xs">
        <span className="inline-flex items-center gap-1 font-medium text-text-muted">
          <Users className="h-3.5 w-3.5 text-accent-text" aria-hidden="true" /> In session:
        </span>
        {state.participants
          .filter((p) => p.status === "active")
          .map((p) => (
            <span
              key={p.id}
              className={`rounded-full border px-2.5 py-0.5 text-[11px] font-medium ${
                p.role === "host"
                  ? "border-[var(--faserf-accent)]/50 bg-[var(--faserf-accent-soft)] text-text"
                  : "border-border bg-bg text-text-muted"
              }`}
            >
              {p.displayName}{p.role === "host" ? " (Host)" : p.isSelf ? " (You)" : ""}
            </span>
          ))}
      </section>
    </>
  );
}
