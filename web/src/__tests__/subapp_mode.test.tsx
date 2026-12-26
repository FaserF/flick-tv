import { describe, expect, it } from "vitest";
import { render, screen, fireEvent } from "@testing-library/react";
import { SubAppShellChrome } from "../components/SubAppShellChrome";
import { findSubAppById, resolveSubAppContext } from "../lib/subAppBridge";
import { resolveInitialShellContext } from "../lib/routeResolver";

describe("Sub-App PWA mode", () => {
  it("resolves server-injected Sub-App context and routes directly to target view", () => {
    const ctx = resolveInitialShellContext({
      hostname: "coding.example.com",
      pathname: "/",
      search: "",
    });
    expect(ctx.initialRoute).toBe("home");

    const resolved = resolveSubAppContext({
      hostname: "coding.example.com",
      pathname: "/",
      baseDomain: "example.com",
    });
    expect(resolved.isSubApp).toBe(true);
    expect(resolved.mode).toBe("standalone-subapp");
    expect(resolved.subApp?.id).toBe("coding_fleet");
    expect(resolved.subApp?.webRoute).toBe("hermes");
  });

  it("renders locked SubAppShellChrome with optional App Switcher popover", () => {
    const music = findSubAppById("music")!;
    render(
      <SubAppShellChrome
        subApp={music}
        launcherOrigin="https://example.com"
        subAppConfig={{
          baseDomain: "example.com",
          launcherOrigin: "https://example.com",
          ssoEnabled: true,
          domains: {},
          links: {
            music: "https://music.example.com",
            hermes: "https://hermes.example.com",
          },
        }}
        onOpenPalette={() => undefined}
        onOpenHandoff={() => undefined}
      >
        <div>Sub-App Body</div>
      </SubAppShellChrome>,
    );

    expect(screen.getByText("Music")).toBeTruthy();
    expect(screen.getByText("Sub-App Body")).toBeTruthy();
    fireEvent.click(screen.getByLabelText("Switch app"));
    expect(screen.getByText("Open Launcher Hub")).toBeTruthy();
    expect(screen.getByText("hermes")).toBeTruthy();
  });
});
