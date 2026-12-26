// SPDX-License-Identifier: GPL-3.0-only
import type { GamificationSessionAward, NexScoreRoom } from "./types";

export interface SyncedSudokuClaim {
  cell: number;
  row?: number;
  col?: number;
  value?: number | null;
  playerId: string;
  release?: boolean;
  tsMs: number;
}

export interface RoomLiveState {
  room: NexScoreRoom;
  myPlayerId: string;
  wsConnected: boolean;
  version: number;
  lockedClients: string[];
  remoteState: Record<string, unknown>;
  sudokuClaims: Record<number, SyncedSudokuClaim>;
  lastAwards: Record<string, GamificationSessionAward> | null;
  events: string[];
}

export interface AppliedRoomMessage {
  next: RoomLiveState;
  notice?: string;
  stateUpdated?: Record<string, unknown>;
  sudokuClaim?: SyncedSudokuClaim;
  awardsByPlayer?: Record<string, GamificationSessionAward>;
}

export function createInitialRoomLiveState(room: NexScoreRoom, myPlayerId: string): RoomLiveState {
  return {
    room,
    myPlayerId,
    wsConnected: false,
    version: room.version ?? 1,
    lockedClients: room.lockedClients ?? [],
    remoteState: room.state ?? {},
    sudokuClaims: {},
    lastAwards: null,
    events: [`Room ${room.code} ready (${room.gameId}).`],
  };
}

function appendEvent(events: string[], line: string): string[] {
  return [line, ...events].slice(0, 16);
}

function extractParticipants(rawPlayers: unknown, fallback: string[]): string[] {
  if (!Array.isArray(rawPlayers)) return fallback;
  const names = rawPlayers
    .map((p) => (p && typeof p === "object" ? String((p as { name?: string; id?: string }).name ?? (p as { id?: string }).id ?? "") : String(p)))
    .filter(Boolean);
  return names.length > 0 ? names : fallback;
}

export function isClientLocked(live: RoomLiveState | null): boolean {
  if (!live) return false;
  if (live.room.hostId && live.room.hostId === live.myPlayerId) return false;
  if (live.lockedClients.length === 0) return false;
  return live.lockedClients.includes("*") || live.lockedClients.includes(live.myPlayerId);
}

export function applyIncomingRoomMessage(
  live: RoomLiveState,
  msg: Record<string, unknown>,
): AppliedRoomMessage {
  const type = String(msg.type ?? "").toLowerCase();

  if (type === "room_snapshot") {
    const roomObj = (msg.room && typeof msg.room === "object" ? msg.room : {}) as Record<string, unknown>;
    const youObj = (msg.you && typeof msg.you === "object" ? msg.you : {}) as Record<string, unknown>;
    const myId = typeof youObj.id === "string" && youObj.id ? youObj.id : live.myPlayerId;
    const version = typeof roomObj.version === "number" ? roomObj.version : live.version;
    const lockedClients = Array.isArray(roomObj.locked_clients) ? roomObj.locked_clients.map(String) : live.lockedClients;
    const state = roomObj.state && typeof roomObj.state === "object" ? (roomObj.state as Record<string, unknown>) : live.remoteState;
    const nextRoom: NexScoreRoom = {
      ...live.room,
      gameId: typeof roomObj.game_id === "string" ? roomObj.game_id : typeof roomObj.game_type === "string" ? roomObj.game_type : live.room.gameId,
      hostId: typeof roomObj.host_id === "string" ? roomObj.host_id : live.room.hostId,
      hostName: typeof roomObj.host_name === "string" ? roomObj.host_name : live.room.hostName,
      participants: extractParticipants(roomObj.players, live.room.participants),
      version,
      lockedClients,
      state,
    };
    return {
      next: {
        ...live,
        myPlayerId: myId,
        room: nextRoom,
        version,
        lockedClients,
        remoteState: state,
        events: appendEvent(live.events, `Snapshot synced (v${version}, ${nextRoom.participants.length} players).`),
      },
      notice: `Connected to room ${nextRoom.code}`,
      stateUpdated: Object.keys(state).length > 0 ? state : undefined,
    };
  }

  if (type === "player_joined") {
    const player = (msg.player && typeof msg.player === "object" ? msg.player : {}) as { name?: string; id?: string };
    const name = player.name ?? player.id ?? "Player";
    const participants = live.room.participants.includes(name)
      ? live.room.participants
      : [...live.room.participants, name];
    return {
      next: {
        ...live,
        room: { ...live.room, participants },
        events: appendEvent(live.events, `${name} joined the room.`),
      },
      notice: `${name} joined room ${live.room.code}`,
    };
  }

  if (type === "player_left") {
    const player = (msg.player && typeof msg.player === "object" ? msg.player : {}) as { name?: string; id?: string };
    const name = player.name ?? player.id ?? "Player";
    const participants = live.room.participants.filter((p) => p !== name);
    return {
      next: {
        ...live,
        room: { ...live.room, participants },
        events: appendEvent(live.events, `${name} left the room.`),
      },
      notice: `${name} left room ${live.room.code}`,
    };
  }

  // Handle BOTH server-emitted "state_updated" and legacy "state_update"
  if (type === "state_updated" || type === "state_update") {
    const incomingVersion = typeof msg.version === "number" ? msg.version : live.version + 1;
    if (incomingVersion < live.version) {
      return { next: live };
    }
    const incomingState = msg.state && typeof msg.state === "object" ? (msg.state as Record<string, unknown>) : {};
    const lockedClients = Array.isArray(msg.locked_clients) ? msg.locked_clients.map(String) : live.lockedClients;
    const gameId = typeof msg.game_id === "string" && msg.game_id ? msg.game_id : live.room.gameId;
    const hostId = typeof msg.host_id === "string" && msg.host_id ? msg.host_id : live.room.hostId;
    const nextRoom: NexScoreRoom = {
      ...live.room,
      gameId,
      hostId,
      version: incomingVersion,
      lockedClients,
      state: incomingState,
    };
    return {
      next: {
        ...live,
        room: nextRoom,
        version: incomingVersion,
        lockedClients,
        remoteState: incomingState,
        events: appendEvent(live.events, `State updated v${incomingVersion} (${gameId}).`),
      },
      notice: `Live update from room ${live.room.code} (v${incomingVersion})`,
      stateUpdated: incomingState,
    };
  }

  if (type === "sudoku_cell_claim") {
    const rawCell = typeof msg.cell === "number" ? msg.cell : -1;
    const claim: SyncedSudokuClaim = {
      cell: rawCell,
      row: typeof msg.row === "number" ? msg.row : undefined,
      col: typeof msg.col === "number" ? msg.col : undefined,
      value: typeof msg.value === "number" ? msg.value : null,
      playerId: String(msg.player_id ?? msg.sender_id ?? "peer"),
      release: Boolean(msg.release),
      tsMs: typeof msg.ts_ms === "number" ? msg.ts_ms : Date.now(),
    };
    const nextClaims = { ...live.sudokuClaims };
    if (claim.cell >= 0) {
      if (claim.release) delete nextClaims[claim.cell];
      else nextClaims[claim.cell] = claim;
    }
    return {
      next: {
        ...live,
        sudokuClaims: nextClaims,
        events: appendEvent(
          live.events,
          `Sudoku cell ${claim.cell} ${claim.release ? "released" : `claimed=${claim.value ?? "?"}`} by ${claim.playerId}.`,
        ),
      },
      sudokuClaim: claim,
    };
  }

  if (type === "gamification_awards") {
    const awards = (msg.awards_by_player && typeof msg.awards_by_player === "object"
      ? msg.awards_by_player
      : {}) as Record<string, GamificationSessionAward>;
    return {
      next: {
        ...live,
        lastAwards: awards,
        events: appendEvent(live.events, `Gamification awards received (${Object.keys(awards).length} players).`),
      },
      notice: "XP & achievements updated!",
      awardsByPlayer: awards,
    };
  }

  return { next: live };
}
