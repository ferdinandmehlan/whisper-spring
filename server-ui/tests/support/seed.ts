import type { Page } from '@playwright/test';

export const SETTINGS_KEY = 'whisper-spring-settings';
export const HISTORY_KEY = 'whisper-spring-transcriptions';

export interface SeedSegment {
  start: number;
  end: number;
  text: string;
}

export interface SeedRun {
  id?: string;
  createdAt?: string;
  status?: 'waiting' | 'transcribing' | 'done' | 'failed';
  segments?: SeedSegment[];
  fileName: string;
  fileSize?: string;
  model?: string;
  source?: 'file' | 'live';
  displayName?: string;
  prompt?: string;
  error?: string;
  progress?: number;
  durationMs?: number;
}

/**
 * Writes a localStorage entry before the app hydrates, so a test can start
 * from a known browser state without running a real transcription.
 */
export async function seedStorage(page: Page, key: string, value: unknown): Promise<void> {
  await page.addInitScript(
    ([storedKey, storedValue]) => {
      localStorage.setItem(storedKey as string, storedValue as string);
    },
    [key, JSON.stringify(value)]
  );
}

/** The options store merges the stored value over its defaults. */
export function seedSettings(page: Page, patch: Record<string, unknown>): Promise<void> {
  return seedStorage(page, SETTINGS_KEY, patch);
}

/**
 * Runs in the exact shape `history.svelte.ts` reads:
 * `{ version: 1, runs: [...] }`.
 */
export function seedRuns(page: Page, runs: SeedRun[]): Promise<void> {
  const stored = runs.map((run) => ({
    id: run.id ?? crypto.randomUUID(),
    createdAt: run.createdAt ?? new Date().toISOString(),
    status: run.status ?? 'done',
    segments: run.segments ?? [],
    fileName: run.fileName,
    fileSize: run.fileSize ?? '0 B',
    model: run.model ?? 'ggml-tiny',
    ...(run.source ? { source: run.source } : {}),
    ...(run.displayName ? { displayName: run.displayName } : {}),
    ...(run.prompt ? { prompt: run.prompt } : {}),
    ...(run.error ? { error: run.error } : {}),
    ...(run.progress != null ? { progress: run.progress } : {}),
    ...(run.durationMs != null ? { durationMs: run.durationMs } : {})
  }));
  return seedStorage(page, HISTORY_KEY, { version: 1, runs: stored });
}
