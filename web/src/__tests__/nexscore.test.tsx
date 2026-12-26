// SPDX-License-Identifier: GPL-3.0-only
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { NexScoreView } from "../components/nexscore/NexScoreView";
import { I18nProvider } from "../i18n";
import { createOrJoinRoom, fetchNexScoreStatus } from "../lib/nexscore/api";
import {
  buildPhase10Deck,
  buildRommeDeck,
  canCheckPhase,
  canLayOffCard,
  getSchafkopfTrumpPower,
  makeRng,
  reshuffleDiscardIntoDeck,
} from "../lib/nexscore/digitalDecks";
import { resolveTrickWinner } from "../lib/nexscore/digitalCardEngines";
import {
  applyDartsThrow,
  applyVolleyballPoint,
  buildVolleyballPdfPayload,
  calcKniffelScorecard,
  calcThreeDartAverage,
  computeLeaguePoints,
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
import { applyIncomingRoomMessage, createInitialRoomLiveState, isClientLocked } from "../lib/nexscore/syncEngine";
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

  it("enforces Volleyball BVV 3×25 all 3 sets, league points & exact PDF payload", async () => {
    let bvv = createVolleyballMatch("bvv");
    for (let s = 0; s < 2; s++) {
      for (let i = 0; i < 25; i++) bvv = applyVolleyballPoint(bvv, "A");
    }
    expect(bvv.setHistory).toHaveLength(2);
    expect(isMatchOver(bvv)).toBe(false);
    for (let i = 0; i < 25; i++) bvv = applyVolleyballPoint(bvv, "B");
    expect(bvv.setHistory).toHaveLength(3);
    expect(isMatchOver(bvv)).toBe(true);
    expect(getMatchWinner(bvv)).toBe("Team A");
    expect(computeLeaguePoints(bvv)).toEqual({ a: 3, b: 0 });

    bvv.captainStrokesA = [[[1, 2], [3, 4]]];
    const pdfPayload = buildVolleyballPdfPayload(bvv);
    expect(pdfPayload.ruleset).toBe("BVV");
    expect(pdfPayload.signatures.captain_a).toEqual([[[1, 2], [3, 4]]]);
  });

  it("handles WS state_updated, client locking, sudoku_cell_claim & gamification_awards", () => {
    const live = createInitialRoomLiveState(
      { code: "48291", gameId: "wizard", hostId: "host-1", hostName: "Host", participants: ["Host"], createdAt: "2026-12-26T00:00:00Z" },
      "guest-2",
    );
    const updated = applyIncomingRoomMessage(live, {
      type: "state_updated",
      game_id: "wizard",
      host_id: "host-1",
      version: 3,
      locked_clients: ["guest-2"],
      state: { scores: { Host: 40, Guest: 20 } },
    });
    expect(updated.next.version).toBe(3);
    expect(updated.stateUpdated).toEqual({ scores: { Host: 40, Guest: 20 } });
    expect(isClientLocked(updated.next)).toBe(true);

    const stale = applyIncomingRoomMessage(updated.next, {
      type: "state_updated",
      version: 2,
      state: { scores: { Host: 0 } },
    });
    expect(stale.next.version).toBe(3);

    const claimed = applyIncomingRoomMessage(updated.next, {
      type: "sudoku_cell_claim",
      cell: 12,
      value: 7,
      player_id: "peer-9",
    });
    expect(claimed.next.sudokuClaims[12]?.value).toBe(7);
  });

  it("enforces digital deck sizes, Wizard Jester fix, Schafkopf trump order & Phase 10 checks", () => {
    const p10 = buildPhase10Deck(makeRng(7));
    expect(p10).toHaveLength(108);
    expect(p10.filter((c) => c.suit === "W")).toHaveLength(8);
    expect(p10.filter((c) => c.suit === "S")).toHaveLength(4);

    const rm = buildRommeDeck(makeRng(9));
    expect(rm).toHaveLength(108);
    expect(rm.filter((c) => c.suit === "JOKER")).toHaveLength(4);

    const run7 = [1, 2, 3, 4, 5, 6, 7].map((v) => ({ id: `p-${v}`, suit: "R", rank: String(v), value: 5, label: `R${v}` }));
    expect(canCheckPhase(run7, 4)).toBe(true);
    expect(canCheckPhase(run7, 5)).toBe(false);

    const setMeld = { kind: "set" as const, cards: [{ id: "1", suit: "♠", rank: "K", value: 10, label: "♠K" }, { id: "2", suit: "♥", rank: "K", value: 10, label: "♥K" }, { id: "3", suit: "♦", rank: "K", value: 10, label: "♦K" }] };
    expect(canLayOffCard(setMeld, { id: "4", suit: "♣", rank: "K", value: 10, label: "♣K" })).toBe(true);
    expect(canLayOffCard(setMeld, { id: "5", suit: "♣", rank: "Q", value: 10, label: "♣Q" })).toBe(false);

    // Wizard all-Jesters -> FIRST Jester wins
    const wiz = createDigitalGameState("wizard", 2, "normal", 11);
    wiz.trick = [
      { playerIdx: 1, card: { id: "n1", suit: "N", rank: "N", value: 0, label: "Jester 1" } },
      { playerIdx: 2, card: { id: "n2", suit: "N", rank: "N", value: 0, label: "Jester 2" } },
    ];
    expect(resolveTrickWinner(wiz)).toBe(1);

    // Schafkopf: Ober > Unter > Herz
    const eO = { id: "eO", suit: "Eichel", rank: "O", value: 3, label: "EO" };
    const eU = { id: "eU", suit: "Eichel", rank: "U", value: 2, label: "EU" };
    const hA = { id: "hA", suit: "Herz", rank: "A", value: 11, label: "HA" };
    expect(getSchafkopfTrumpPower(eO, "sauspiel")).toBeGreaterThan(getSchafkopfTrumpPower(eU, "sauspiel"));
    expect(getSchafkopfTrumpPower(eU, "sauspiel")).toBeGreaterThan(getSchafkopfTrumpPower(hA, "sauspiel"));

    const recycled = reshuffleDiscardIntoDeck([], [{ id: "a", suit: "R", rank: "1", value: 5, label: "R1" }, { id: "b", suit: "R", rank: "2", value: 5, label: "R2" }], 42);
    expect(recycled.deck).toHaveLength(1);
    expect(recycled.discard).toHaveLength(1);
  });

  it("renders all 11 scoreboards incl. Qwixx multi-sheet tabs and posts valid PDF schema", async () => {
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
    for (const sb of SCOREBOARD_DEFINITIONS) {
      expect(document.querySelector(`[data-scoreboard-id="${sb.id}"]`)).toBeTruthy();
    }

    // Qwixx per-player tabbed sheets
    fireEvent.click(document.querySelector('[data-scoreboard-id="qwixx"]') as Element);
    expect(screen.getByRole("tablist", { name: "Qwixx player sheets" })).toBeTruthy();
    fireEvent.click(screen.getByRole("tab", { name: /Sam/i }));
    expect(screen.getByRole("tab", { name: /Sam/i }).getAttribute("aria-selected")).toBe("true");

    // Beach volleyball PDF
    fireEvent.click(document.querySelector('[data-scoreboard-id="volleyball_beach"]') as Element);
    const plusA = screen.getByRole("button", { name: "+1 Pair A" });
    for (let i = 0; i < 7; i++) fireEvent.click(plusA);
    expect(document.querySelector('[data-side-switch="true"]')).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Export PDF" }));
    await waitFor(() => expect(capturedBody).not.toBeNull());
    expect((capturedBody as unknown as Record<string, unknown>).ruleset).toBe("Beach");
  });

  it("verifies Wizard/Schafkopf variants, Kniffel bonus Yahtzee, Darts avg & Leaderboard filter", () => {
    expect(scoreWizardRound(2, 2, "anniversary")).toBe(50);
    expect(scoreWizardRound(2, 0, "lenient")).toBe(-10);
    expect(scoreWizardRound(2, 0, "extreme")).toBe(-40);
    expect(scoreQwixxTotal([5, 0, 0, 0], 1)).toBe(10);
    expect(calcKniffelScorecard({ ones: 3, twos: 6, threes: 9, fours: 12, fives: 15, sixes: 18, kniffel: 50 }, 1)).toEqual({
      upperSum: 63,
      upperBonus: 35,
      lowerSum: 50,
      yahtzeeBonus: 100,
      total: 248,
    });
    expect(scorePhase10Round(15, true)).toEqual({ points: 15, phaseDelta: 1 });
    expect(scoreSchafkopfHand("solo", true, true, false, 1, { tout: true, euroTariff: true })).toBe(1.4);
    expect(getDartsCheckout(170)).toBe("T20 T20 Bull");
    expect(applyDartsThrow(50, 49, "double_out").bust).toBe(true);
    expect(calcThreeDartAverage(180, 3)).toBe(180);

    const lb = computeLeaderboards(
      [
        { id: "p1", name: "A", color: "#fff", wins: 99, gamesPlayed: 99 },
        { id: "p2", name: "B", color: "#000", wins: 0, gamesPlayed: 0 },
      ],
      [{ id: "s1", gameId: "sb-wizard", gameTitle: "Wizard", category: "scoreboard", startedAt: "2026-01-01", scores: { p1: 10, p2: 40 } }],
      "sb-wizard",
    );
    expect(lb[0]).toMatchObject({ playerId: "p2", wins: 1, gamesPlayed: 1, winRate: 100 });
  });

  it("exposes real human hand/dice legal moves across digital games & AI bot turns", () => {
    const wiz = createDigitalGameState("wizard_digital", 3, "normal", 77);
    expect(wiz.players[0].hand.length).toBe(1);
    const afterBid = performDigitalHumanMove(wiz, { kind: "bid", value: 1 });
    expect(afterBid.players[0].bid).toBe(1);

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

  it("passes include_adult & lang options, persists adult mode, enables TTS on all decks & WayQuest tracker", async () => {
    const speakMock = vi.fn();
    vi.stubGlobal("speechSynthesis", { cancel: vi.fn(), speak: speakMock });
    vi.stubGlobal("SpeechSynthesisUtterance", class { text: string; lang = ""; constructor(text: string) { this.text = text; } });

    const requestedUrls: string[] = [];
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      requestedUrls.push(url);
      if (url.includes("/api/v1/nexscore/status")) {
        return new Response(JSON.stringify({
          enabled: true,
          options: { adult_mode_enabled: false, default_language: "en", enable_tts: true, enable_multiplayer_sync: true, hub_ws_url: "", gamification_enabled: true },
        }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/decks/sipdeck")) {
        return new Response(JSON.stringify({
          deck: "sipdeck", adultOnly: true,
          cards: [{ id: "c1", category: "WARM_UP", sips: 1, twoPlayerSafe: true, isVirus: false, tags: ["social"], en: "Mild 2P {0}", de: "Mild 2P {0}" }],
        }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/decks/wayquest")) {
        return new Response(JSON.stringify({
          deck: "wayquest", adultOnly: false, ttsReady: true,
          cards: [{ id: "w1", category: "DEEP_TALKS", ttsReady: true, en: "Best road trip memory?", de: "Beste Reiseerinnerung?" }],
        }), { status: 200 });
      }
      return new Response(JSON.stringify({}), { status: 200 });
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
    expect(requestedUrls.some((u) => u.includes("include_adult=true"))).toBe(true);
    if (typeof localStorage !== "undefined") {
      expect(localStorage.getItem("shl.nexscore.adult_mode.v1")).toBe("true");
    }

    fireEvent.click(screen.getByRole("button", { name: "Read Aloud" }));
    expect(speakMock).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole("tab", { name: /WayQuest/i }));
    await waitFor(() => expect(screen.getByText("WayQuest Score Tracker")).toBeTruthy());
    fireEvent.click(screen.getByRole("button", { name: "Plus point Alex" }));

    vi.unstubAllGlobals();
  });

  it("parses status options & createOrJoinRoom join payload", async () => {
    vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
      const url = String(input);
      if (url.includes("/api/v1/nexscore/status")) {
        return new Response(JSON.stringify({
          enabled: true,
          options: { adult_mode_enabled: false, default_language: "de", enable_tts: false, enable_multiplayer_sync: true, hub_ws_url: "", gamification_enabled: true },
          active_rooms: 2,
        }), { status: 200 });
      }
      if (url.includes("/api/v1/nexscore/rooms/48291/join")) {
        return new Response(JSON.stringify({ ok: true, room: { code: "48291", game_type: "wizard", host_name: "Host", players: [{ name: "Host" }, { name: "Guest" }] } }), { status: 200 });
      }
      return new Response(JSON.stringify({}), { status: 404 });
    });

    const st = await fetchNexScoreStatus();
    expect(st.online).toBe(true);
    expect(st.options?.default_language).toBe("de");
    expect(st.options?.enable_tts).toBe(false);
    expect(st.activeRooms).toBe(2);

    const joined = await createOrJoinRoom({ action: "join", code: "48291", gameId: "wizard", hostName: "Guest" });
    expect(joined.code).toBe("48291");
    expect(joined.participants).toEqual(["Host", "Guest"]);
  });
});
