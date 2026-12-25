// SPDX-License-Identifier: GPL-3.0-only
import { Film, Mail, Newspaper, RefreshCw, Sparkles } from "lucide-react";
import { ArtworkCard, HorizontalShelf } from "@faserf/addon-ui";
import {
  EVENING_QUICK_PICKER_PRESETS,
  type CatchUpEpisodeItem,
  type CinemaNewsletterPrefs,
  type EveningFeedResponse,
  type EveningRecommendationItem,
  type WeeklyDigestResponse,
} from "../../lib/faserfCoreBridge";
import type { CinemaItem, SeerrDiscoverItem, SeerrRequestItem } from "../../media/cinemaApi";
import { CinemaSeerrShelf } from "./CinemaSeerrShelf";

export interface CinemaEveningSectionProps {
  presetId: string;
  loading: boolean;
  eveningFeed: EveningFeedResponse | null;
  continueWatching: CinemaItem[];
  weeklyDigest: WeeklyDigestResponse | null;
  newsletterPrefs: CinemaNewsletterPrefs;
  savingPrefs: boolean;
  seerrKind: "trending" | "movies" | "tv";
  seerrItems: SeerrDiscoverItem[];
  seerrRequests: SeerrRequestItem[];
  hasServers: boolean;
  onPresetChange: (presetId: string) => void;
  onRefreshFeed: () => void;
  onOpenItem: (item: CinemaItem) => void;
  onOpenRecommendation: (item: EveningRecommendationItem) => void;
  onToggleIncludeWatched: (nextVal: boolean) => void;
  onSeerrKindChange: (kind: "trending" | "movies" | "tv") => void;
  onSeerrRequest: (item: SeerrDiscoverItem) => void;
}

function formatCatchUpBadge(ep: CatchUpEpisodeItem): string {
  return ep.newEpisodeCount > 1 ? `+${ep.newEpisodeCount} neu` : `S${ep.seasonNumber}E${ep.episodeNumber}`;
}

export function CinemaEveningSection({
  presetId,
  loading,
  eveningFeed,
  continueWatching,
  weeklyDigest,
  newsletterPrefs,
  savingPrefs,
  seerrKind,
  seerrItems,
  seerrRequests,
  hasServers,
  onPresetChange,
  onRefreshFeed,
  onOpenItem,
  onOpenRecommendation,
  onToggleIncludeWatched,
  onSeerrKindChange,
  onSeerrRequest,
}: CinemaEveningSectionProps) {
  const presets =
    eveningFeed?.availablePresets && eveningFeed.availablePresets.length > 0
      ? eveningFeed.availablePresets
      : EVENING_QUICK_PICKER_PRESETS;
  const catchUpEpisodes = eveningFeed?.catchUpEpisodes ?? [];
  const localPicks = (eveningFeed?.items ?? []).filter((item) => item.isLocalLibrary !== false);
  const pluginOffline = eveningFeed?.plugin_available === false;

  return (
    <div className="space-y-6">
      {/* Evening Quick-Picker Chips */}
      <div className="flex flex-wrap items-center justify-between gap-2 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-3.5 backdrop-blur-xl">
        <div className="flex flex-wrap items-center gap-1.5" role="group" aria-label="Abendprogramm Quick-Picker">
          {presets.map((preset) => {
            const active = presetId === preset.id;
            return (
              <button
                key={preset.id}
                type="button"
                aria-pressed={active}
                onClick={() => onPresetChange(preset.id)}
                className={`min-h-[34px] rounded-full px-3.5 text-xs font-semibold transition ${
                  active
                    ? "bg-[var(--faserf-accent)] text-white"
                    : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)] hover:text-[var(--faserf-text)]"
                }`}
              >
                {preset.label}
              </button>
            );
          })}
        </div>
        <button
          type="button"
          onClick={onRefreshFeed}
          disabled={loading}
          aria-label="Empfehlungen aktualisieren"
          className="inline-flex min-h-[34px] items-center gap-1.5 rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3 text-[11px] font-medium text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)] disabled:opacity-50"
        >
          <RefreshCw className={`h-3 w-3 ${loading ? "faserf-nonlinear-spin" : ""}`} aria-hidden="true" />
          Neu laden
        </button>
      </div>

      {/* Rail 1: Weiterschauen & Neue Folgen */}
      <HorizontalShelf
        title="Weiterschauen & Neue Folgen"
        subtitle="Nahtlos fortsetzen und aktuelle Episoden der letzten 30 Tage"
      >
        {continueWatching.length === 0 && catchUpEpisodes.length === 0 ? (
          <div className="w-full rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-5 text-xs text-[var(--faserf-text-muted)]">
            {hasServers
              ? "Aktuell keine laufenden Filme, Serien oder neuen Folgen."
              : "Jellyfin oder Emby in den Medien-Hub-Einstellungen verbinden, um Weiterschauen zu laden."}
          </div>
        ) : (
          <>
            {continueWatching.map((item) => (
              <div key={`cw-${item.id}`} className="w-56 shrink-0">
                <ArtworkCard
                  title={item.title}
                  subtitle={item.series_name || (item.production_year ? String(item.production_year) : "Weiterschauen")}
                  artwork={item.backdrop_url || item.image_url}
                  shape="video"
                  badge={item.progress_pct ? `${Math.round(item.progress_pct)}%` : "Resume"}
                  fallbackIcon={<Film className="h-6 w-6" />}
                  onClick={() => onOpenItem(item)}
                  onPlay={() => onOpenItem(item)}
                />
              </div>
            ))}
            {catchUpEpisodes.map((ep) => (
              <div key={`cu-${ep.seriesId}-${ep.seasonNumber}-${ep.episodeNumber}`} className="w-52 shrink-0">
                <ArtworkCard
                  title={ep.seriesTitle}
                  subtitle={ep.episodeTitle || `Staffel ${ep.seasonNumber} · Folge ${ep.episodeNumber}`}
                  artwork={ep.posterUrl ?? undefined}
                  shape="video"
                  badge={formatCatchUpBadge(ep)}
                  fallbackIcon={<Sparkles className="h-5 w-5" />}
                  onClick={() =>
                    onOpenItem({
                      id: ep.seriesId,
                      title: ep.seriesTitle,
                      series_name: ep.seriesTitle,
                      season_number: ep.seasonNumber,
                      episode_number: ep.episodeNumber,
                      type: "Series",
                      image_url: ep.posterUrl ?? undefined,
                    })
                  }
                />
              </div>
            ))}
          </>
        )}
      </HorizontalShelf>

      {/* Rail 2: Für dich in deiner Mediathek */}
      <HorizontalShelf
        title="Für dich in deiner Mediathek"
        subtitle={
          eveningFeed?.fromCache
            ? "Aus dem SWR-Cache geladen · passend zu deinem Quick-Picker"
            : "Personalisierte Auswahl direkt aus deiner Bibliothek"
        }
      >
        {localPicks.length === 0 ? (
          <div className="w-full rounded-2xl border border-dashed border-[var(--faserf-glass-border)] p-4 text-xs text-[var(--faserf-text-muted)]">
            {pluginOffline
              ? "StreamHub-Empfehlungsplugin nicht aktiv — lokale Mediathek-Vorschläge werden bereitgestellt, sobald es installiert ist."
              : "Keine Mediathek-Empfehlungen für diesen Filter gefunden."}
          </div>
        ) : (
          localPicks.map((item) => (
            <div key={`rec-${item.id}`} className="w-44 shrink-0">
              <ArtworkCard
                title={item.title}
                subtitle={item.reason || (item.year ? String(item.year) : item.mediaType)}
                artwork={item.posterUrl ?? undefined}
                shape="video"
                badge={item.bayesianRating ? `★ ${item.bayesianRating.toFixed(1)}` : item.isAnime ? "Anime" : undefined}
                fallbackIcon={<Sparkles className="h-5 w-5" />}
                onClick={() => onOpenRecommendation(item)}
                onPlay={() => onOpenRecommendation(item)}
              />
            </div>
          ))
        )}
      </HorizontalShelf>

      {/* Rail 3: Neu via Seerr */}
      <CinemaSeerrShelf
        title="Neu via Seerr"
        kind={seerrKind}
        items={seerrItems}
        requests={seerrRequests}
        onKindChange={onSeerrKindChange}
        onRequest={onSeerrRequest}
      />

      {/* Weekly Digest & Newsletter-Einstellungen */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <section
          aria-label="Weekly Digest"
          className="space-y-2.5 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-4 backdrop-blur-xl"
        >
          <div className="flex items-center justify-between gap-2">
            <h3 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
              <Newspaper className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
              Weekly Digest
            </h3>
            {weeklyDigest?.weekStart && weeklyDigest?.weekEnd && (
              <span className="text-[11px] text-[var(--faserf-text-muted)]">
                {weeklyDigest.weekStart} – {weeklyDigest.weekEnd}
              </span>
            )}
          </div>
          {weeklyDigest?.headline || weeklyDigest?.summary ? (
            <>
              <p className="text-xs font-semibold text-[var(--faserf-text)]">{weeklyDigest.headline}</p>
              <p className="text-xs text-[var(--faserf-text-muted)]">{weeklyDigest.summary}</p>
              {weeklyDigest.topPicks.length > 0 && (
                <div className="flex flex-wrap gap-1.5 pt-1">
                  {weeklyDigest.topPicks.slice(0, 4).map((pick) => (
                    <button
                      key={`wd-${pick.id}`}
                      type="button"
                      onClick={() => onOpenRecommendation(pick)}
                      className="rounded-full border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-2.5 py-1 text-[11px] font-medium text-[var(--faserf-text)] hover:bg-[var(--faserf-glass-surface-3)]"
                    >
                      {pick.title}
                    </button>
                  ))}
                </div>
              )}
            </>
          ) : (
            <p className="text-xs text-[var(--faserf-text-muted)]">
              Noch kein wöchentlicher Digest verfügbar (StreamHub Newsletter-Plugin erforderlich).
            </p>
          )}
        </section>

        <section
          aria-label="Newsletter-Einstellungen"
          className="flex flex-col justify-between gap-3 rounded-3xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-1)] p-4 backdrop-blur-xl"
        >
          <div className="space-y-1">
            <h3 className="flex items-center gap-2 text-sm font-semibold text-[var(--faserf-text)]">
              <Mail className="h-4 w-4 text-[var(--faserf-accent)]" aria-hidden="true" />
              Newsletter-Einstellungen
            </h3>
            <p className="text-xs text-[var(--faserf-text-muted)]">
              Steuere pro Benutzer, ob bereits gesehene oder begonnene Titel im Digest erscheinen.
            </p>
          </div>
          <div className="flex items-center justify-between gap-3 rounded-2xl border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] px-3.5 py-2.5">
            <span className="text-xs font-medium text-[var(--faserf-text)]">
              Gesehene &amp; begonnene Titel einbeziehen
            </span>
            <button
              type="button"
              role="switch"
              disabled={savingPrefs}
              aria-checked={Boolean(newsletterPrefs.includeWatchedOrInProgress)}
              aria-label="Gesehene und begonnene Titel im Newsletter einbeziehen"
              onClick={() => onToggleIncludeWatched(!Boolean(newsletterPrefs.includeWatchedOrInProgress))}
              className={`min-w-[54px] rounded-full px-3 py-1 text-xs font-semibold transition disabled:opacity-50 ${
                newsletterPrefs.includeWatchedOrInProgress
                  ? "bg-emerald-500/20 text-ok ring-1 ring-emerald-400/30"
                  : "bg-[var(--faserf-glass-surface-3)] text-[var(--faserf-text-muted)]"
              }`}
            >
              {newsletterPrefs.includeWatchedOrInProgress ? "An" : "Aus"}
            </button>
          </div>
        </section>
      </div>
    </div>
  );
}
