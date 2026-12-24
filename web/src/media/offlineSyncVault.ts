import type { SyncSnapshotPayload } from "./mediaProApi";
import { fetchSyncRevision, fetchSyncSnapshot, pushSyncOutboxBatch } from "./mediaProApi";

export type OfflineSyncStatus = "idle" | "syncing" | "synced" | "offline_cached" | "error";

export type OutboxOpKind =
  | "like"
  | "unlike"
  | "queue_set"
  | "lyrics_offset"
  | "stats_record"
  | "content_filter_set"
  | "sleep_timer_set";

export interface OutboxOp {
  op_id: string;
  kind: OutboxOpKind;
  [key: string]: unknown;
}

export interface VaultEnvelope {
  schema_version: number;
  revision: number;
  last_sync_at_ms: number;
  snapshot: SyncSnapshotPayload | null;
}

export interface SyncCycleOutcome {
  status: OfflineSyncStatus;
  revision: number;
  updated: boolean;
  flushedOps: number;
}

const VAULT_STORAGE_KEY = "faserf_media_offline_vault_v1";
const OUTBOX_STORAGE_KEY = "faserf_media_offline_outbox_v1";
const CURRENT_SCHEMA_VERSION = 1;
const MAX_OUTBOX_OPS = 500;

export function readVaultEnvelope(): VaultEnvelope {
  try {
    const raw = localStorage.getItem(VAULT_STORAGE_KEY);
    if (!raw) return { schema_version: CURRENT_SCHEMA_VERSION, revision: 0, last_sync_at_ms: 0, snapshot: null };
    const parsed = JSON.parse(raw) as Partial<VaultEnvelope>;
    return {
      schema_version: typeof parsed.schema_version === "number" ? parsed.schema_version : CURRENT_SCHEMA_VERSION,
      revision: typeof parsed.revision === "number" ? parsed.revision : 0,
      last_sync_at_ms: typeof parsed.last_sync_at_ms === "number" ? parsed.last_sync_at_ms : 0,
      snapshot: parsed.snapshot ?? null,
    };
  } catch {
    return { schema_version: CURRENT_SCHEMA_VERSION, revision: 0, last_sync_at_ms: 0, snapshot: null };
  }
}

export function writeVaultEnvelope(envelope: VaultEnvelope): void {
  try {
    localStorage.setItem(VAULT_STORAGE_KEY, JSON.stringify(envelope));
  } catch {
    // Storage quota full or unavailable in restricted context.
  }
}

export function readOutbox(): OutboxOp[] {
  try {
    const raw = localStorage.getItem(OUTBOX_STORAGE_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? (parsed as OutboxOp[]) : [];
  } catch {
    return [];
  }
}

function writeOutbox(ops: OutboxOp[]): void {
  try {
    localStorage.setItem(OUTBOX_STORAGE_KEY, JSON.stringify(ops.slice(-MAX_OUTBOX_OPS)));
  } catch {
    // Storage unavailable.
  }
}

export function enqueueOutboxOp(op: { kind: OutboxOpKind; op_id?: string; [key: string]: unknown }): OutboxOp {
  const existing = readOutbox();
  const id = op.op_id ?? (typeof crypto !== "undefined" && crypto.randomUUID ? crypto.randomUUID() : `op-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`);
  const full: OutboxOp = { ...op, kind: op.kind, op_id: id };
  if (!existing.some((x) => x.op_id === id)) {
    existing.push(full);
    writeOutbox(existing);
  }
  return full;
}

export interface OfflineSyncDeps {
  getRevision: () => Promise<{ revision: number }>;
  pushOutbox: (ops: OutboxOp[]) => Promise<{ accepted: string[]; skipped_duplicates: string[] }>;
  getSnapshot: () => Promise<SyncSnapshotPayload>;
}

const DEFAULT_DEPS: OfflineSyncDeps = {
  getRevision: fetchSyncRevision,
  pushOutbox: pushSyncOutboxBatch,
  getSnapshot: fetchSyncSnapshot,
};

/**
 * Bitwarden-inspired single-flight offline-first sync coordinator:
 * coalesces overlapping fullSync calls, flushes pending outbox mutations first,
 * skips snapshot download when server revision matches local vault revision,
 * and falls back cleanly to the cached snapshot when offline.
 */
export class WebOfflineSyncCoordinator {
  private inFlight: Promise<SyncCycleOutcome> | null = null;
  private deps: OfflineSyncDeps;

  constructor(deps: OfflineSyncDeps = DEFAULT_DEPS) {
    this.deps = deps;
  }

  fullSync(force = false): Promise<SyncCycleOutcome> {
    if (this.inFlight) return this.inFlight;
    const run = this.executeCycle(force).finally(() => {
      if (this.inFlight === run) this.inFlight = null;
    });
    this.inFlight = run;
    return run;
  }

  private async executeCycle(force: boolean): Promise<SyncCycleOutcome> {
    const local = readVaultEnvelope();
    let flushedOps = 0;
    try {
      const pending = readOutbox();
      if (pending.length > 0) {
        const res = await this.deps.pushOutbox(pending);
        const acked = new Set([...(res.accepted ?? []), ...(res.skipped_duplicates ?? [])]);
        writeOutbox(pending.filter((op) => !acked.has(op.op_id)));
        flushedOps = acked.size;
      }
      const { revision } = await this.deps.getRevision();
      if (!force && flushedOps === 0 && revision <= local.revision && local.last_sync_at_ms > 0) {
        return { status: "synced", revision: local.revision, updated: false, flushedOps: 0 };
      }
      const snapshot = await this.deps.getSnapshot();
      writeVaultEnvelope({
        schema_version: snapshot.schema_version ?? CURRENT_SCHEMA_VERSION,
        revision: snapshot.revision,
        last_sync_at_ms: Date.now(),
        snapshot,
      });
      return { status: "synced", revision: snapshot.revision, updated: true, flushedOps };
    } catch {
      return { status: "offline_cached", revision: local.revision, updated: false, flushedOps };
    }
  }
}

export const offlineSyncCoordinator = new WebOfflineSyncCoordinator();
