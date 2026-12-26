import { describe, expect, it, vi } from "vitest";
import {
  AutoBackup24hController,
  createLauncherConfigDocument,
  decryptSecretsWebCrypto,
  filterConfigSections,
} from "../lib/faserfConfigBackupBridge";
import { applyWebPwaConfigDocument } from "../lib/configBackupBridge";

describe("web config backup v2", () => {
  it("encrypts secrets, filters sections, and applies web settings", async () => {
    const doc = await createLauncherConfigDocument({
      platform: "web_pwa",
      deviceId: "web_test",
      deviceName: "Web Test",
      appVersion: "1.0.0",
      passphrase: "strong-passphrase",
      sections: {
        common: { ecosystem: { haToken: "tok-123", haUrl: "https://ha.example.com" } },
        web: { theme: "dark", language: "de", activePreset: "default", hideUnavailableFeatures: true },
      },
    });
    expect(doc.secretsEnc?.alg).toBe("AES-256-GCM");
    const decrypted = await decryptSecretsWebCrypto(doc.secretsEnc!, "strong-passphrase");
    expect(decrypted["common.ecosystem.haToken"]).toBe("tok-123");

    const settingsOnly = filterConfigSections(doc, ["settings"]);
    expect(settingsOnly.web?.theme).toBe("dark");
    expect(settingsOnly.common?.ecosystem).toBeUndefined();

    const onLanguage = vi.fn();
    const onPreset = vi.fn();
    const count = applyWebPwaConfigDocument(doc, ["settings"], { onLanguage, onPreset });
    expect(count).toBeGreaterThanOrEqual(3);
    expect(onLanguage).toHaveBeenCalledWith("de");
    expect(onPreset).toHaveBeenCalledWith("default");
  });

  it("skips 24h auto-backup upload when sha256 is unchanged", async () => {
    const store = new Map<string, string>();
    vi.stubGlobal("localStorage", {
      getItem: (k: string) => store.get(k) ?? null,
      setItem: (k: string, v: string) => { store.set(k, v); },
      removeItem: (k: string) => { store.delete(k); },
      clear: () => { store.clear(); },
    });
    let now = 5_000_000;
    const upload = vi.fn().mockResolvedValue({ unchanged: false });
    const build = () =>
      createLauncherConfigDocument({
        platform: "web_pwa",
        deviceId: "web_auto",
        deviceName: "Web",
        appVersion: "1.0.0",
        sections: { web: { theme: "dark" } },
      });
    const ctrl = new AutoBackup24hController("web_auto", build, upload, () => true, () => now);
    expect((await ctrl.runIfDue(false)).ran).toBe(true);
    now += 25 * 3600 * 1000;
    expect((await ctrl.runIfDue(false)).skipped).toBe("unchanged");
    expect(upload).toHaveBeenCalledTimes(1);
    vi.unstubAllGlobals();
  });
});
