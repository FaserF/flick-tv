// Lightweight showcase card mirroring `de.faserf:agy-core` & `plugins/antigravity`.
export function AgyShowcaseCard() {
  return (
    <section className="rounded-2xl border border-indigo-400/25 bg-[#0e1422]/85 p-5">
      <div className="flex items-center justify-between gap-4">
        <div className="space-y-1">
          <p className="text-xs font-semibold uppercase tracking-wider text-cyan-300">
            Official Plugin · Opt-In
          </p>
          <h2 className="text-base font-semibold text-slate-100">
            Antigravity Agents &amp; Zero-G Companion
          </h2>
          <p className="text-xs text-slate-400">
            Central monitoring, smart quota failover, native chat, Android 17 AVF node control, and
            Shared-Soul Tamagotchi companion powered by Home Assistant.
          </p>
        </div>
        <div
          aria-hidden="true"
          className="flex h-12 w-12 shrink-0 items-center justify-center rounded-2xl border border-cyan-300/40 bg-indigo-600/30 text-lg text-cyan-200"
        >
          ✦
        </div>
      </div>
    </section>
  );
}
