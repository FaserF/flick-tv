// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { NexScoreView } from "../components/nexscore/NexScoreView";
import { I18nProvider } from "../i18n";
import { applyDartsThrow, decodeSudokuHash, encodeSudokuHash, getDartsCheckout } from "../lib/nexscore/engines";
import { DIGITAL_GAME_DEFINITIONS, SCOREBOARD_DEFINITIONS } from "../lib/nexscore/types";

describe("NexScoreView", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    if (typeof window !== "undefined") {
      window.location.hash = "";
    }
  });

  it("shows opt-in banner when disabled and triggers enable callback", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockResolvedValue(
      new Response(JSON.stringify({ enabled: true }), { status: 200 }),
    );
    const onEnable = vi.fn();

    render(
      <I18nProvider>
        <NexScoreView optInDisabled={true} onEnablePlugin={onEnable} />
      </I18nProvider>,
    );

    expect(screen.getByText("NexScore is opt-in")).toBeTruthy();
    expect(screen.getByText("Opt-in")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Enable NexScore" }));
    await waitFor(() => expect(onEnable).toHaveBeenCalledTimes(1));
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/extensions/nexscore/toggle?enabled=true"),
      expect.objectContaining({ method: "POST" }),
    );
  });

  it("renders all 11 scoreboards, Volleyball side-switch, 14 hand signals, and PDF export", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/nexscore/status")) {
        return new Response(JSON.stringify({ online: true, pdfReady: true }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/volleyball/pdf")) {
        return new Response(new Blob(["%PDF-1.4"], { type: "application/pdf" }), { status: 200 });
      }
      return new Response(JSON.stringify({}), { status: 200 });
    });

    render(
      <I18nProvider>
        <NexScoreView />
      </I18nProvider>,
    );

    expect(SCOREBOARD_DEFINITIONS).toHaveLength(11);
    for (const sb of SCOREBOARD_DEFINITIONS) {
      expect(document.querySelector(`[data-scoreboard-id="${sb.id}"]`)).toBeTruthy();
    }

    // Beach preset triggers side-switch indicator at 7 total points
    fireEvent.click(screen.getByRole("button", { name: "Beach (2v2)" }));
    const plusA = screen.getByRole("button", { name: "+1 Team A" });
    for (let i = 0; i < 7; i++) {
      fireEvent.click(plusA);
    }
    expect(document.querySelector('[data-side-switch="true"]')).toBeTruthy();

    // Open 14 hand signals modal
    fireEvent.click(screen.getByRole("button", { name: /Hand Signals/i }));
    expect(screen.getByRole("dialog", { name: "Hand Signals" })).toBeTruthy();
    expect(screen.getByText(/#14 Ball In \/ Out/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Close" }));

    // Export Volleyball PDF
    fireEvent.click(screen.getByRole("button", { name: "Export PDF" }));
    await waitFor(() =>
      expect(fetchMock).toHaveBeenCalledWith(
        expect.stringContaining("/api/v1/nexscore/volleyball/pdf"),
        expect.objectContaining({ method: "POST" }),
      ),
    );

    // Darts helper assertions
    expect(getDartsCheckout(170)).toBe("T20 T20 Bull");
    expect(applyDartsThrow(50, 49, true).bust).toBe(true);
    expect(applyDartsThrow(40, 40, true).finished).toBe(true);
  });

  it("supports Sudoku 4 variants, logical hints, and share URL hash round-trip", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ online: true }), { status: 200 }));

    render(
      <I18nProvider>
        <NexScoreView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("button", { name: /Sudoku/i }));
    expect(screen.getByRole("tab", { name: "Standard 9×9" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Diagonal (X)" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Hyper (Windoku)" })).toBeTruthy();
    expect(screen.getByRole("tab", { name: "Mini 6×6" })).toBeTruthy();

    fireEvent.click(screen.getByRole("tab", { name: "Mini 6×6" }));
    expect(screen.getByRole("grid", { name: "Sudoku mini6x6 board" })).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Hint" }));
    expect(screen.getByText(/R\dC\d/)).toBeTruthy();

    const hash = encodeSudokuHash("hyper", 7, 12345);
    expect(decodeSudokuHash(hash)).toEqual({ variant: "hyper", level: 7, seed: 12345 });
  });

  it("loads Party Decks with SipDeck filters, FactQuest source URLs, and WayQuest TTS", async () => {
    const speakMock = vi.fn();
    vi.stubGlobal("speechSynthesis", { cancel: vi.fn(), speak: speakMock });
    vi.stubGlobal(
      "SpeechSynthesisUtterance",
      class {
        text: string;
        lang = "";
        constructor(text: string) {
          this.text = text;
        }
      },
    );

    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/nexscore/decks/sipdeck")) {
        return new Response(
          JSON.stringify({
            deck: "sipdeck",
            adultOnly: true,
            hydration: { id: "hydration", emoji: "💧", en: "Drink water!", de: "Wasser trinken!" },
            cards: [
              { id: "c1", category: "WARM_UP", sips: 1, twoPlayerSafe: true, isVirus: false, tags: ["social"], en: "Mild 2P {0}", de: "Mild 2P {0}" },
              { id: "c2", category: "WILD_CARDS", sips: 4, twoPlayerSafe: false, isVirus: true, tags: ["dares"], en: "Wild Group {0}", de: "Wild Gruppe {0}" },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/nexscore/decks/factquest")) {
        return new Response(
          JSON.stringify({
            deck: "factquest",
            adultOnly: false,
            cards: [
              { id: "f1", category: "SCIENCE", sourceUrl: "https://example.org/fact", en: "Water expands when frozen.", de: "Wasser dehnt sich aus." },
            ],
          }),
          { status: 200 },
        );
      }
      if (url.includes("/api/v1/nexscore/decks/wayquest")) {
        return new Response(
          JSON.stringify({
            deck: "wayquest",
            adultOnly: false,
            ttsReady: true,
            cards: [{ id: "w1", category: "DEEP_TALKS", ttsReady: true, en: "Best road trip memory?", de: "Beste Reiseerinnerung?" }],
          }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({ online: true }), { status: 200 });
    });

    render(
      <I18nProvider>
        <NexScoreView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("button", { name: /Party Decks/i }));
    await waitFor(() => expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/api/v1/nexscore/decks/sipdeck"), expect.anything()));

    // Adult gate present first
    expect(screen.getByText("18+ Party Deck")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /I am 18\+/i }));
    await waitFor(() => expect(screen.getByText(/Mild 2P/)).toBeTruthy());

    // Filter to Wild (3+ sips) -> shows Virus card
    fireEvent.change(screen.getByLabelText("Intensity filter"), { target: { value: "wild" } });
    expect(screen.getByText(/Wild Group/)).toBeTruthy();
    expect(screen.getByText("Virus Card")).toBeTruthy();

    // FactQuest source URL
    fireEvent.click(screen.getByRole("tab", { name: /FactQuest/i }));
    await waitFor(() => expect(screen.getByText("Water expands when frozen.")).toBeTruthy());
    expect(screen.getByRole("link", { name: "Source" }).getAttribute("href")).toBe("https://example.org/fact");

    // WayQuest TTS read-aloud
    fireEvent.click(screen.getByRole("tab", { name: /WayQuest/i }));
    await waitFor(() => expect(screen.getByText("Best road trip memory?")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Read Aloud" }));
    expect(speakMock).toHaveBeenCalledTimes(1);

    vi.unstubAllGlobals();
  });

  it("exposes all 7 digital AI-bot games and advances bot turns", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ online: true }), { status: 200 }));

    render(
      <I18nProvider>
        <NexScoreView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("button", { name: /Digital \+ Bots/i }));
    expect(DIGITAL_GAME_DEFINITIONS).toHaveLength(7);
    for (const game of DIGITAL_GAME_DEFINITIONS) {
      expect(document.querySelector(`[data-digital-game="${game.id}"]`)).toBeTruthy();
    }

    fireEvent.click(document.querySelector('[data-digital-game="phase10"]') as Element);
    expect(screen.getByText("Phase 10 (Digital + Bots)")).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Next Bot Turn" }));
    expect(screen.getByText(/R1 · You:/)).toBeTruthy();
  });
});
