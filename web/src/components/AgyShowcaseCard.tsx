// Lightweight showcase card mirroring `de.faserf:agy-core` & unified Antigravity app.
export function AgyShowcaseCard({ onOpen }: { onOpen?: () => void }) {
  return (
    <section className="rounded-2xl border border-accent/25 bg-surface p-5">
      <div className="flex items-center justify-between gap-4">
        <div className="space-y-1">
          <p className="text-xs font-semibold uppercase tracking-wider text-accent-text">
            Unified Virtual App
          </p>
          <h2 className="text-base font-semibold text-text">
            Antigravity &amp; Code Agents
          </h2>
          <p className="text-xs text-text-muted">
            Central sessions, fleet quotas, Paseo Code Agents, Android 17 AVF node control, and
            Zero-G companion powered by Home Assistant &amp; Hermes Hub.
          </p>
          {onOpen && (
            <button
              type="button"
              onClick={onOpen}
              className="mt-2 inline-flex items-center rounded-xl bg-accent px-3 py-1.5 text-xs font-semibold text-on-accent hover:opacity-90"
            >
              Open Antigravity
            </button>
          )}
        </div>
        <div
          aria-hidden="true"
          className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl border border-accent/30 bg-accent-soft text-lg text-accent-text"
        >
          ✦
        </div>
      </div>
    </section>
  );
}
