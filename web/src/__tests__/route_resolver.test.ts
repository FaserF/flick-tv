import { describe, expect, it } from "vitest";
import { resolveInitialShellContext } from "../lib/routeResolver";

describe("routeResolver", () => {
  it("opens Media Hub in music mode on music.* and media.* subdomains", () => {
    expect(resolveInitialShellContext({ hostname: "music.example.test", pathname: "/", search: "" })).toEqual({
      initialRoute: "media",
      initialMediaTab: "discover",
      mode: "music",
    });
    expect(resolveInitialShellContext({ hostname: "media.example.test", pathname: "/", search: "?tab=radio" })).toEqual({
      initialRoute: "media",
      initialMediaTab: "radio",
      mode: "music",
    });
  });

  it("supports /media path and ?mode=music query without breaking HA Ingress paths", () => {
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/media", search: "" }).mode).toBe("music");
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/api/hassio_ingress/abc123/media", search: "" }).mode).toBe("music");
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "?mode=music&tab=library" })).toEqual({
      initialRoute: "media",
      initialMediaTab: "library",
      mode: "music",
    });
  });

  it("defaults to Editorial Hub Home on standard hosts and ingress roots", () => {
    expect(resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "" })).toEqual({
      initialRoute: "home",
      initialMediaTab: "discover",
      mode: "hub",
    });
    expect(resolveInitialShellContext({ hostname: "ha.example.test", pathname: "/api/hassio_ingress/abc123/", search: "" }).initialRoute).toBe("home");
  });

  it("parses #plugins?plugin=<slug> and web+smarthome:// protocol links", () => {
    const pluginCtx = resolveInitialShellContext({ hostname: "hub.example.test", pathname: "/", search: "", hash: "#plugins?plugin=homeassistant" });
    expect(pluginCtx.initialRoute).toBe("plugins");
    expect(pluginCtx.initialPluginSlug).toBe("homeassistant");

    const protoCtx = resolveInitialShellContext({
      hostname: "hub.example.test",
      pathname: "/",
      search: "",
      hash: "#link=web%2Bsmarthome%3A%2F%2Fstore%2Fplugin%2Fmedia-hub",
    });
    expect(protoCtx.initialRoute).toBe("plugins");
    expect(protoCtx.initialPluginSlug).toBe("media-hub");

    const surfaceProto = resolveInitialShellContext({
      hostname: "hub.example.test",
      pathname: "/",
      search: "",
      hash: "#link=web%2Bsmarthome%3A%2F%2Fsmarthome",
    });
    expect(surfaceProto.initialRoute).toBe("smarthome");
  });
});
