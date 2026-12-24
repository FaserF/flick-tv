import { Disc3 } from "lucide-react";

export interface CodecBadgeProps {
  codec?: string;
  bitrateKbps?: number;
  lossless?: boolean;
  provider?: string;
}

/** Compact expressive pill indicating audio codec, bitrate, or lossless status. */
export function CodecBadge({ codec, bitrateKbps, lossless, provider }: CodecBadgeProps) {
  const normCodec = (codec ?? "").toUpperCase();
  const isLossless = Boolean(lossless || normCodec === "FLAC" || normCodec === "ALAC" || normCodec === "WAV");
  const label = isLossless
    ? `${normCodec || "FLAC"} · LOSSLESS`
    : normCodec
      ? `${normCodec}${bitrateKbps ? ` ${bitrateKbps}k` : ""}`
      : provider
        ? provider.toUpperCase()
        : "AUDIO";

  return (
    <span
      data-testid="codec-badge"
      className={`inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[10px] font-bold tracking-wider uppercase ${
        isLossless
          ? "border border-emerald-400/40 bg-emerald-500/15 text-emerald-300"
          : "border border-[var(--faserf-glass-border)] bg-[var(--faserf-glass-surface-2)] text-[var(--faserf-text-muted)]"
      }`}
    >
      <Disc3 className="h-2.5 w-2.5" />
      {label}
    </span>
  );
}
