import { LiquidMeshBackdrop } from "@faserf/addon-ui";

export function MeshBackdrop({
  enabled = true,
  amoledBlack = false,
  accentHex = "#fa233b",
  vibrantHex,
  mutedHex,
  intensity = "full",
}: {
  enabled?: boolean;
  amoledBlack?: boolean;
  accentHex?: string;
  vibrantHex?: string;
  mutedHex?: string;
  intensity?: "full" | "reduced" | "off";
}) {
  return (
    <LiquidMeshBackdrop
      enabled={enabled}
      amoledBlack={amoledBlack}
      dominantHex={accentHex}
      vibrantHex={vibrantHex}
      mutedHex={mutedHex}
      intensity={intensity}
      position="absolute"
    />
  );
}
