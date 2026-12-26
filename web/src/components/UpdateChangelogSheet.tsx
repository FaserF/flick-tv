import { AlertTriangle, CheckCircle2, ExternalLink, Sparkles, Wrench } from "lucide-react";
import type { AggregatedChangelogResponse } from "../lib/ecosystemApi";

interface UpdateChangelogSheetProps {
  markdown?: string;
  aggregated?: AggregatedChangelogResponse | null;
  releaseDate?: string;
  sha256?: string;
  releaseUrl?: string;
}

const CATEGORY_META: Record<string, { label: string; className: string; Icon: typeof Sparkles }> = {
  breaking: { label: "Breaking", className: "bg-red-500/15 text-red-300 border-red-500/30", Icon: AlertTriangle },
  highlights: { label: "Highlights", className: "bg-amber-500/15 text-amber-300 border-amber-500/30", Icon: Sparkles },
  features: { label: "Features", className: "bg-emerald-500/15 text-emerald-300 border-emerald-500/30", Icon: CheckCircle2 },
  fixes: { label: "Fixes", className: "bg-sky-500/15 text-sky-300 border-sky-500/30", Icon: Wrench },
};

function renderSimpleMarkdown(md: string) {
  return md.split(/\r?\n/).map((line, idx) => {
    const trimmed = line.trim();
    if (!trimmed) return <div key={idx} className="h-1.5" />;
    if (trimmed.startsWith("### ")) {
      return <h5 key={idx} className="mt-2 text-[11px] font-semibold text-text">{trimmed.slice(4)}</h5>;
    }
    if (trimmed.startsWith("## ") || trimmed.startsWith("# ")) {
      return <h4 key={idx} className="mt-2 text-xs font-bold text-accent-text">{trimmed.replace(/^#+\s*/, "")}</h4>;
    }
    if (trimmed === "---") {
      return <hr key={idx} className="my-2 border-border" />;
    }
    if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
      return (
        <div key={idx} className="flex gap-1.5 text-[11px] text-text-muted">
          <span aria-hidden="true">•</span>
          <span>{trimmed.slice(2)}</span>
        </div>
      );
    }
    return <p key={idx} className="text-[11px] text-text-muted">{trimmed}</p>;
  });
}

export function UpdateChangelogSheet({
  markdown,
  aggregated,
  releaseDate,
  sha256,
  releaseUrl,
}: UpdateChangelogSheetProps) {
  const categories = aggregated?.categories ?? {};
  const categoryKeys = Object.keys(categories).filter((k) => k !== "other" && (categories[k]?.length ?? 0) > 0);

  return (
    <div className="space-y-2 rounded-lg border border-border bg-surface/60 p-2.5 text-xs">
      {(releaseDate || sha256 || releaseUrl) && (
        <div className="flex flex-wrap items-center gap-1.5 text-[10px]">
          {releaseDate && <span className="rounded bg-bg px-1.5 py-0.5 text-text-muted">{releaseDate}</span>}
          {sha256 && <span className="rounded bg-bg px-1.5 py-0.5 font-mono text-text-muted">SHA-256 {sha256.slice(0, 12)}…</span>}
          {releaseUrl && (
            <a href={releaseUrl} target="_blank" rel="noreferrer" className="inline-flex items-center gap-1 text-accent-text hover:underline">
              Release <ExternalLink className="h-2.5 w-2.5" />
            </a>
          )}
        </div>
      )}

      {categoryKeys.length > 0 && (
        <div className="space-y-2">
          {categoryKeys.map((key) => {
            const meta = CATEGORY_META[key] ?? {
              label: key,
              className: "bg-surface text-text-muted border-border",
              Icon: Sparkles,
            };
            const Icon = meta.Icon;
            return (
              <div key={key} className="space-y-1">
                <span className={`inline-flex items-center gap-1 rounded border px-1.5 py-0.5 text-[10px] font-semibold ${meta.className}`}>
                  <Icon className="h-3 w-3" />
                  {meta.label} ({categories[key].length})
                </span>
                <ul className="space-y-0.5 pl-3 text-[11px] text-text-muted list-disc">
                  {categories[key].slice(0, 12).map((item, i) => (
                    <li key={i}>{item}</li>
                  ))}
                </ul>
              </div>
            );
          })}
        </div>
      )}

      {(markdown || aggregated?.markdown) && categoryKeys.length === 0 && (
        <div className="max-h-48 overflow-auto pr-1">{renderSimpleMarkdown(markdown || aggregated?.markdown || "")}</div>
      )}
    </div>
  );
}
