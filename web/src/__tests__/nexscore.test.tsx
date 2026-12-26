// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { NexScoreView } from "../components/nexscore/NexScoreView";
import { I18nProvider } from "../i18n";
import { createOrJoinRoom, fetchNexScoreStatus } from "../lib/nexscore/api";
import {
  applyDartsThrow,
  applyVolleyballPoint,
  buildVolleyballPdfPayload,
  calcKniffelScorecard,
  computeLeaderboards,
  createDigitalGameState,
  createVolleyballMatch,
  decodeSudokuHash,
  decodeSudokuShareCode,
  encodeSudokuHash,
  encodeSudokuShareCode,
  findSudokuConflicts,
  generateDailySudoku,
  generateSudoku,
  getDartsCheckout,
  getMatchWinner,
  isMatchOver,
  performDigitalHumanMove,
  scorePhase10Round,
  scoreQwixxTotal,
  scoreSchafkopfHand,
  scoreWizardRound,
} from "../lib/nexscore/engines";
import { DIGITAL_GAME_DEFINITIONS, SCOREBOARD_DEFINITIONS, type SudokuVariant } from "../lib/nexscore/types";

describe("NexScoreView & engines", () => {
  afterEach(() => {
    vi.restoreAllMocks();
    if (typeof window !== "undefined") window.location.hash = "";
    if (typeof localStorage !== "undefined") localStorage.clear();
  });

  it("gates game content behind opt-in banner when optInDisabled is true", async () => {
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
    expect(document.querySelector('[data-scoreboard-id="volleyball"]')).toBeNull();
    expect(screen.queryByRole("tab", { name: /Multiplayer/i })).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Enable NexScore" }));
    await waitFor(() => expect(onEnable).toHaveBeenCalledTimes(1));
    expect(fetchMock).toHaveBeenCalledWith(
      expect.stringContaining("/api/v1/extensions/nexscore/toggle?enabled=true"),
      expect.objectContaining({ method: "POST" }),
    );
  });

  it("generates conflict-free givens across all 4 Sudoku variants including diagonal & hyper", () => {
    const variants: SudokuVariant[] = ["standard", "diagonal", "hyper", "mini6x6"];
    for (const v of variants) {
      const puzzle = generateSudoku(v, 5, 4242 + v.length);
      expect(findSudokuConflicts([...puzzle.givens], puzzle).size).toBe(0);
      expect(findSudokuConflicts([...puzzle.solution], puzzle).size).toBe(0);
    }
    const daily = generateDailySudoku("diagonal", new Date("2026-12-26T00:00:00Z"));
    expect(findSudokuConflicts([...daily.givens], daily).size).toBe(0);

    const code = encodeSudokuShareCode("hyper", 7, 12345);
    expect(decodeSudokuShareCode(code)).toEqual({ variant: "hyper", level: 7, seed: 12345 });
    const hash = encodeSudokuHash("hyper", 7, 12345);
    expect(decodeSudokuHash(hash)).toEqual({ variant: "hyper", level: 7, seed: 12345 });
  });

  it("enforces Volleyball BVV 3×25 all 3 sets and exact server PDF payload schema", async () => {
    let bvv = createVolleyballMatch("bvv");
    // Team A wins 2 sets 25-0 -> match must NOT end yet!
    for (let s = 0; s < 2; s++) {
      for (let i = 0; i < 25; i++) bvv = applyVolleyballPoint(bvv, "A");
    }
    expect(bvv.setHistory).toHaveLength(2);
    expect(isMatchOver(bvv)).toBe(false);
    // 3rd set goes to 25 (NOT 15!)
    for (let i = 0; i < 15; i++) bvv = applyVolleyballPoint(bvv, "B");
    expect(isMatchOver(bvv)).toBe(false);
    for (let i = 0; i < 10; i++) bvv = applyVolleyballPoint(bvv, "B");
    expect(bvv.setHistory).toHaveLength(3);
    expect(isMatchOver(bvv)).toBe(true);
    expect(getMatchWinner(bvv)).toBe("Team A");

    bvv.captainStrokesA = [[[1, 2], [3, 4]]];
    const pdfPayload = buildVolleyballPdfPayload(bvv);
    expect(pdfPayload.ruleset).toBe("BVV");
    expect(pdfPayload.team_a).toBe("Team A");
    expect(pdfPayload.team_b).toBe("Team B");
    expect(pdfPayload.sets).toEqual([
      expect.objectContaining({ score_a: 25, score_b: 0 }),
      expect.objectContaining({ score_a: 25, score_b: 0 }),
      expect.objectContaining({ score_a: 0, score_b: 25 }),
    ]);
    expect(pdfPayload.signatures.captain_a).toEqual([[[1, 2], [3, 4]]]);
  });

  it("renders all 11 scoreboards incl. volleyball_beach & generic and posts valid PDF schema", async () => {
    let capturedBody: Record<string, unknown> | null = null;
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
      const url = String(input);
      if (url.includes("/api/v1/nexscore/status")) {
        return new Response(JSON.stringify({ enabled: true, pdf_engine: "pure_python_pdf14", decks: ["sipdeck"] }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/volleyball/pdf")) {
        capturedBody = JSON.parse(String(init?.body ?? "{}")) as Record<string, unknown>;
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
    expect(SCOREBOARD_DEFINITIONS.some((s) => s.id === "generic")).toBe(true);
    expect(SCOREBOARD_DEFINITIONS.some((s) => s.id === "volleyball_beach")).toBe(true);
    for (const sb of SCOREBOARD_DEFINITIONS) {
      expect(document.querySelector(`[data-scoreboard-id="${sb.id}"]`)).toBeTruthy();
    }

    // Beach scoreboard triggers side-switch at 7 total pts
    fireEvent.click(document.querySelector('[data-scoreboard-id="volleyball_beach"]') as Element);
    const plusA = screen.getByRole("button", { name: "+1 Pair A" });
    for (let i = 0; i < 7; i++) fireEvent.click(plusA);
    expect(document.querySelector('[data-side-switch="true"]')).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: /Hand Signals/i }));
    expect(screen.getByText(/#14 Ball In \/ Out/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Close" }));

    fireEvent.click(screen.getByRole("button", { name: "Export PDF" }));
    await waitFor(() => expect(capturedBody).not.toBeNull());
    const body = capturedBody as unknown as Record<string, unknown>;
    expect(body.ruleset).toBe("Beach");
    expect(Array.isArray(body.sets)).toBe(true);
    expect(body.signatures).toMatchObject({ captain_a: [], captain_b: [], referee: [] });

    // Phase 10 UI advances phase
    fireEvent.click(document.querySelector('[data-scoreboard-id="phase10"]') as Element);
    fireEvent.click(screen.getByLabelText("Alex phase done"));
    fireEvent.click(screen.getByRole("button", { name: "Record Phase 10 Round" }));
    expect(screen.getByText("Phase 2/10")).toBeTruthy();
  });

  it("verifies Wizard, Qwixx, Kniffel, Phase10, Schafkopf, Darts & Leaderboard helpers", () => {
    expect(scoreWizardRound(2, 2)).toBe(40);
    expect(scoreWizardRound(2, 0)).toBe(-20);
    expect(scoreQwixxTotal([5, 0, 0, 0], 1)).toBe(10);
    expect(calcKniffelScorecard({ ones: 3, twos: 6, threes: 9, fours: 12, fives: 15, sixes: 18, kniffel: 50 })).toEqual({
      upperSum: 63,
      upperBonus: 35,
      lowerSum: 50,
      total: 148,
    });
    expect(scorePhase10Round(15, true)).toEqual({ points: 15, phaseDelta: 1 });
    expect(scoreSchafkopfHand("solo", true, true, false, 1)).toBe(70);
    expect(getDartsCheckout(170)).toBe("T20 T20 Bull");
    expect(applyDartsThrow(50, 49, true).bust).toBe(true);

    const lb = computeLeaderboards(
      [
        { id: "p1", name: "A", color: "#fff", wins: 99, gamesPlayed: 99 },
        { id: "p2", name: "B", color: "#000", wins: 0, gamesPlayed: 0 },
      ],
      [{ id: "s1", gameId: "sb-wizard", gameTitle: "Wizard", category: "scoreboard", startedAt: "2026-01-01", scores: { p1: 10, p2: 40 } }],
    );
    expect(lb[0]).toMatchObject({ playerId: "p2", wins: 1, gamesPlayed: 1, winRate: 100 });
    expect(lb[1]).toMatchObject({ playerId: "p1", wins: 0, gamesPlayed: 1, winRate: 0 });
  });

  it("exposes real human hand/dice legal moves across digital games & AI bot turns", () => {
    const wiz = createDigitalGameState("wizard_digital", 3, "normal", 77);
    expect(wiz.players[0].hand.length).toBe(3);
    const afterBid = performDigitalHumanMove(wiz, { kind: "bid", value: 1 });
    expect(afterBid.players[0].bid).toBe(1);

    const kn = createDigitalGameState("kniffel_digital", 2, "normal", 99);
    expect(kn.dice).toHaveLength(5);

    vi.spyOn(globalThis, "fetch").mockResolvedValue(new Response(JSON.stringify({ enabled: true }), { status: 200 }));
    render(
      <I18nProvider>
        <NexScoreView />
      </I18nProvider>,
    );
    fireEvent.click(screen.getByRole("button", { name: /Digital \+ Bots/i }));
    expect(DIGITAL_GAME_DEFINITIONS).toHaveLength(7);
    expect(screen.getByTestId("human-hand").querySelectorAll("button").length).toBeGreaterThan(0);

    fireEvent.click(document.querySelector('[data-digital-game="kniffel"]') as Element);
    expect(screen.getByRole("button", { name: /Roll \(2 left\)/i })).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Next Bot Turn" }));
    expect(screen.getByText(/R1 · You scored/i)).toBeTruthy();
  });

  it("fixes createOrJoinRoom join endpoint/unwrap and fetchNexScoreStatus enabled:false", async () => {
    const fetchMock = vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/nexscore/status")) {
        return new Response(JSON.stringify({ enabled: false, decks: ["sipdeck", "wayquest"], active_rooms: 3 }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/rooms/48291/join")) {
        return new Response(
          JSON.stringify({ ok: true, room: { code: "48291", game_type: "wizard", host_name: "Host", players: [{ name: "Host" }, { name: "Guest" }] } }),
          { status: 200 },
        );
      }
      return new Response(JSON.stringify({}), { status: 404 });
    });

    const st = await fetchNexScoreStatus();
    expect(st.online).toBe(false);
    expect(st.enabled).toBe(false);
    expect(st.decksAvailable).toEqual(["sipdeck", "wayquest"]);
    expect(st.activeRooms).toBe(3);

    const joined = await createOrJoinRoom({ action: "join", code: "48291", gameId: "wizard", hostName: "Guest" });
    expect(fetchMock).toHaveBeenCalledWith(expect.stringContaining("/api/v1/nexscore/rooms/48291/join"), expect.objectContaining({ method: "POST" }));
    expect(joined.code).toBe("48291");
    expect(joined.participants).toEqual(["Host", "Guest"]);
  });

  it("loads Party Decks with adult gate default false, filters, WayQuest TTS & FactQuest source", async () => {
    const speakMock = vi.fn();
    vi.stubGlobal("speechSynthesis", { cancel: vi.fn(), speak: speakMock });
    vi.stubGlobal("SpeechSynthesisUtterance", class { text: string; lang = ""; constructor(text: string) { this.text = text; } });

    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/nexscore/decks/sipdeck")) {
        return new Response(JSON.stringify({
          deck: "sipdeck", adultOnly: true,
          hydration: { id: "hydration", emoji: "💧", en: "Drink water!", de: "Wasser trinken!" },
          cards: [
            { id: "c1", category: "WARM_UP", sips: 1, twoPlayerSafe: true, isVirus: false, tags: ["social"], en: "Mild 2P {0}", de: "Mild 2P {0}" },
            { id: "c2", category: "WILD_CARDS", sips: 4, twoPlayerSafe: false, isVirus: true, tags: ["dares"], en: "Wild Group {0}", de: "Wild Gruppe {0}" },
          ],
        }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/decks/factquest")) {
        return new Response(JSON.stringify({
          deck: "factquest", adultOnly: false,
          cards: [{ id: "f1", category: "SCIENCE", sourceUrl: "https://example.org/fact", en: "Water expands when frozen.", de: "Wasser dehnt sich aus." }],
        }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/decks/wayquest")) {
        return new Response(JSON.stringify({
          deck: "wayquest", adultOnly: false, ttsReady: true,
          cards: [{ id: "w1", category: "DEEP_TALKS", ttsReady: true, en: "Best road trip memory?", de: "Beste Reiseerinnerung?" }],
        }), { status: 200 });
      }
      return new Response(JSON.stringify({ enabled: true }), { status: 200 });
    });

    render(
      <I18nProvider>
        <NexScoreView />
      </I18nProvider>,
    );

    fireEvent.click(screen.getByRole("button", { name: /Party Decks/i }));
    expect(screen.getByText("18+ Party Deck")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /I am 18\+/i }));
    await waitFor(() => expect(screen.getByText(/Mild 2P/)).toBeTruthy());

    fireEvent.change(screen.getByLabelText("Intensity filter"), { target: { value: "wild" } });
    expect(screen.getByText(/Wild Group/)).toBeTruthy();
    expect(screen.getByText("Virus Card")).toBeTruthy();

    fireEvent.click(screen.getByRole("tab", { name: /FactQuest/i }));
    await waitFor(() => expect(screen.getByText("Water expands when frozen.")).toBeTruthy());
    expect(screen.getByRole("link", { name: "Source" }).getAttribute("href")).toBe("https://example.org/fact");

    fireEvent.click(screen.getByRole("tab", { name: /WayQuest/i }));
    await waitFor(() => expect(screen.getByText("Best road trip memory?")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Read Aloud" }));
    expect(speakMock).toHaveBeenCalledTimes(1);

    vi.unstubAllGlobals();
  });
});
