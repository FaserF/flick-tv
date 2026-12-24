import React from "react";

export function MeshBackdrop({
  enabled = true,
  amoledBlack = false,
  accentHex = "#1ed760",
  intensity = "full",
}: {
  enabled?: boolean;
  amoledBlack?: boolean;
  accentHex?: string;
  intensity?: "full" | "reduced" | "off";
}) {
  if (amoledBlack) {
    return (
      <div
        className="pointer-events-none absolute inset-0 bg-[#000000] transition-opacity duration-500 ease-out"
        aria-hidden="true"
      />
    );
  }
  if (!enabled || intensity === "off") {
    return (
      <div
        className="pointer-events-none absolute inset-0 bg-[#09090f] transition-opacity duration-500 ease-out"
        aria-hidden="true"
      />
    );
  }
  const animateClass = intensity === "full" ? "motion-safe:animate-[meshDrift_14s_ease-in-out_infinite_alternate]" : "";
  return (
    <div
      className="pointer-events-none absolute inset-0 overflow-hidden bg-[#07070b] transition-opacity duration-500 ease-out"
      aria-hidden="true"
    >
      <style>{`
        @keyframes meshDrift {
          0% { transform: translate3d(0, 0, 0) scale(1); }
          100% { transform: translate3d(3%, 2.5%, 0) scale(1.045); }
        }
      `}</style>
      <div
        className={`absolute -left-24 -top-24 h-80 w-80 rounded-full blur-3xl opacity-30 transition-all duration-700 ease-out ${animateClass}`}
        style={{ background: `radial-gradient(circle, ${accentHex}, transparent 70%)` }}
      />
      <div
        className={`absolute -bottom-24 right-0 h-96 w-96 rounded-full blur-3xl opacity-20 transition-all duration-700 ease-out ${animateClass}`}
        style={{ background: "radial-gradient(circle, #38bdf8, transparent 70%)" }}
      />
      <div
        className="absolute left-1/3 top-1/3 h-72 w-72 rounded-full blur-3xl opacity-15 transition-opacity duration-500 ease-out"
        style={{ background: "radial-gradient(circle, #a855f7, transparent 70%)" }}
      />
    </div>
  );
}
