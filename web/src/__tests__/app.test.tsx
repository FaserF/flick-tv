import { describe, expect, it } from "vitest";
import { resolveLang } from "../i18n";

describe("web i18n resolution", () => {
  it("defaults to en for non-German system locales", () => {
    expect(resolveLang("system", "en-US")).toBe("en");
    expect(resolveLang("system", "fr-FR")).toBe("en");
    expect(resolveLang("system", "ja-JP")).toBe("en");
  });

  it("uses de for German system locales", () => {
    expect(resolveLang("system", "de")).toBe("de");
    expect(resolveLang("system", "de-DE")).toBe("de");
    expect(resolveLang("system", "de-AT")).toBe("de");
  });

  it("respects explicit overrides", () => {
    expect(resolveLang("en", "de-DE")).toBe("en");
    expect(resolveLang("de", "en-US")).toBe("de");
  });
});
