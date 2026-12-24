// Lightweight showcase card mirroring `de.faserf:agy-core` & `plugins/antigravity`.
export function AgyShowcaseCard() {
  return (
    <section className="rounded-2xl border border-accent/25 bg-surface p-5">
      <div className="flex items-center justify-between gap-4">
        <div className="space-y-1">
          <p className="text-xs font-semibold uppercase tracking-wider text-accent-text">
            Official Plugin · Opt-In
          </p>
          <h2 className="text-base font-semibold text-text">
            Antigravity Agents &amp; Zero-G Companion
          </h2>
          <p className="text-xs text-text-muted">
            Central monitoring, smart quota failover, native chat, Android 17 AVF node control, and
            Shared-Soul Tamagotchi companion powered by Home Assistant.
          </p>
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
