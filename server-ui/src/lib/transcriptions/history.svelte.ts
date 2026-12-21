import type { TranscriptionSegment } from './transcriptions.svelte';

/**
 * Transcription history: every "Transcribe" click starts a run with an id
 * and a timestamp, streams its segments into it, and keeps it in localStorage
 * so it stays visitable under `/transcription/<id>` long after the server has
 * finished with it.
 *
 * Runs live in a module store (not in the route's component) for the same
 * reason as the options store: the transport that feeds a run outlives
 * navigating away from its page, so a run keeps updating while the user hops
 * around the SPA, and the sidebar's recent list reads the same source.
 */

export type RunStatus = 'waiting' | 'transcribing' | 'done' | 'failed';
export type RunSource = 'file' | 'live';

export interface TranscriptionRun {
  id: string;
  createdAt: string;
  status: RunStatus;
  segments: TranscriptionSegment[];
  fileName: string;
  fileSize: string;
  model: string;
  source: RunSource;
  displayName: string;
  prompt?: string;
  error?: string;

  /** The share of the audio processed so far, 0 to 100; transient, only while transcribing. */
  progress?: number;

  /** The length of the audio being processed in milliseconds; transient, like progress. */
  durationMs?: number;
}

export interface RunMeta {
  fileName: string;
  fileSize: string;
  model: string;
  prompt?: string;
  source?: RunSource;
  displayName?: string;
  createdAt?: string;
}

const STORAGE_KEY = 'whisper-spring-transcriptions';
const STORAGE_VERSION = 1;

/** Storage is always capped; the oldest run falls off without a ceremony. */
const MAX_RUNS = 50;

const INTERRUPTED = 'Interrupted — the page was reloaded or closed mid-run.';

interface StoredHistory {
  version: number;
  runs: TranscriptionRun[];
}

function load(): { runs: TranscriptionRun[]; swept: boolean } {
  if (typeof window === 'undefined') return { runs: [], swept: false };
  try {
    const stored = localStorage.getItem(STORAGE_KEY);
    if (!stored) return { runs: [], swept: false };

    const parsed = JSON.parse(stored) as StoredHistory | null;
    if (!parsed || parsed.version !== STORAGE_VERSION || !Array.isArray(parsed.runs)) {
      // A shape an older build wrote. Unreadable, but not worth an error.
      return { runs: [], swept: false };
    }

    // A run a previous page never finished: the fetch went with the
    // document, so whatever streamed in before the reload is all there is.
    let swept = false;
    const runs = parsed.runs.map((run) => {
      // Version 1 predates live runs and custom display names. Normalize those
      // fields in memory instead of discarding the existing history.
      const normalized: TranscriptionRun = {
        ...run,
        fileSize: run.fileSize ?? '',
        source: run.source ?? 'file',
        displayName: run.displayName ?? run.fileName
      };
      if (normalized.status === 'waiting' || normalized.status === 'transcribing') {
        swept = true;
        return {
          ...normalized,
          status: 'failed' as const,
          error: INTERRUPTED,
          progress: undefined,
          durationMs: undefined
        };
      }
      return normalized;
    });
    return { runs, swept };
  } catch {
    // Private mode, or a value written by an older shape.
    return { runs: [], swept: false };
  }
}

/**
 * Best-effort write. A full quota drops the oldest finished run and retries,
 * because losing history is better than throwing out of a stream callback;
 * once nothing can be dropped, this write quietly gives up.
 */
function save(runs: TranscriptionRun[]): void {
  if (typeof window === 'undefined') return;

  let kept = runs.slice(-MAX_RUNS);
  while (true) {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify({ version: STORAGE_VERSION, runs: kept }));
      return;
    } catch {
      if (kept.length === 0) return;
      const next = evict(kept);
      if (next.length === kept.length) return;
      kept = next;
    }
  }
}

/** The oldest run first, preferring one that has finished over one in flight. */
function evict(runs: TranscriptionRun[]): TranscriptionRun[] {
  const victim =
    runs.find((run) => run.status !== 'waiting' && run.status !== 'transcribing') ?? runs[0];
  return runs.filter((run) => run !== victim);
}

class HistoryState {
  runs = $state<TranscriptionRun[]>([]);

  #hydrated = false;

  /**
   * Pull stored runs into memory once. Only hydrate() and write paths call
   * this: reads (`get`, `recent`) must stay side-effect free because pages
   * and the sidebar evaluate them inside `$derived` expressions, where
   * mutating state is forbidden.
   */
  #ensure() {
    if (this.#hydrated) return;
    this.#hydrated = true;

    const { runs, swept } = load();
    this.runs = runs;
    if (swept) save(runs); // so the failure marker survives the very next visit
  }

  /** Idempotent: the module hydrates itself on client load; this is the backstop. */
  hydrate() {
    this.#ensure();
  }

  get(id: string): TranscriptionRun | undefined {
    return this.runs.find((run) => run.id === id);
  }

  /** All runs, newest first: the sidebar reads this directly. */
  get recent(): TranscriptionRun[] {
    return [...this.runs].sort((a, b) => b.createdAt.localeCompare(a.createdAt));
  }

  createRun(meta: RunMeta): TranscriptionRun {
    this.#ensure();

    const run: TranscriptionRun = {
      id: crypto.randomUUID(),
      createdAt: meta.createdAt ?? new Date().toISOString(),
      status: 'transcribing',
      segments: [],
      fileName: meta.fileName,
      fileSize: meta.fileSize,
      model: meta.model,
      prompt: meta.prompt,
      source: meta.source ?? 'file',
      displayName: meta.displayName ?? meta.fileName
    };
    this.runs.push(run);
    if (this.runs.length > MAX_RUNS) this.runs.splice(0, this.runs.length - MAX_RUNS);
    save($state.snapshot(this.runs));

    return run;
  }

  appendSegment(id: string, segment: TranscriptionSegment): void {
    const run = this.get(id);
    if (!run || run.status === 'done' || run.status === 'failed') return;

    run.segments.push(segment);
    save($state.snapshot(this.runs));
  }

  setStatus(id: string, status: RunStatus, error?: string): void {
    const run = this.get(id);
    if (!run) return;

    run.status = status;
    run.error = status === 'failed' ? (error ?? 'The transcription failed.') : undefined;
    if (status === 'done' || status === 'failed') {
      // Progress belongs to a run in flight; a finished one keeps no bar.
      run.progress = undefined;
      run.durationMs = undefined;
    }
    save($state.snapshot(this.runs));
  }

  /**
   * Record how far a running transcription has got. The percentage is
   * clamped to a whole number, and the audio length it belongs to rides
   * along when the started event reports it. Runs that finished or failed
   * keep no progress.
   */
  setProgress(id: string, progress: number, durationMs?: number): void {
    const run = this.get(id);
    if (!run || run.status === 'done' || run.status === 'failed') return;

    run.progress = Math.max(0, Math.min(100, Math.round(progress)));
    if (durationMs !== undefined) run.durationMs = durationMs;
    save($state.snapshot(this.runs));
  }

  /** Rename the user-visible label without changing the original file name. */
  renameRun(id: string, displayName: string): void {
    this.#ensure();
    const run = this.get(id);
    const trimmed = displayName.trim();
    if (!run || !trimmed) return;
    run.displayName = trimmed;
    save($state.snapshot(this.runs));
  }

  /**
   * Drop one run from the list. A run that's still streaming simply stops
   * growing: its transport finds no run to feed anymore and gives up.
   */
  remove(id: string): void {
    this.#ensure();
    this.runs = this.runs.filter((run) => run.id !== id);
    save($state.snapshot(this.runs));
  }

  /** Drop every saved run, including any that are in flight right now. */
  clear(): void {
    this.#ensure();
    this.runs = [];
    save([]);
  }
}

export const history = new HistoryState();

/**
 * Hydrate before the first component renders: pages and the sidebar read this
 * store from `$derived` expressions, so a lazy read-mutate would blow up with
 * `state_unsafe_mutation`. Top-level code runs outside any reactive context,
 * which makes this the one legal place to touch `$state` on the way in. The
 * window guard — same one load()/save() use — keeps prerender's Node out.
 */
if (typeof window !== 'undefined') history.hydrate();
