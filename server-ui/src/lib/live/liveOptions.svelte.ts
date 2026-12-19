/**
 * The per-session live options, stored in localStorage like the transcription settings.
 * They travel as query parameters on the /api/live WebSocket URL and are bound to the
 * server-side LiveOptions record, which clamps them and falls back to its defaults.
 */
export interface LiveSettings {
  language: string;
  vadEnabled: boolean;
  sensitivity: number;
  minSilenceMs: number;
  maxUtteranceMs: number;
  partialIntervalMs: number;
}

/** Also what "restore defaults" writes back, and what the server defaults to. */
export const DEFAULT_LIVE_SETTINGS: LiveSettings = {
  language: 'auto',
  vadEnabled: true,
  sensitivity: 0.5,
  minSilenceMs: 500,
  maxUtteranceMs: 15_000,
  partialIntervalMs: 1_000
};

const STORAGE_KEY = 'whisper-spring-live-settings';

function load(): LiveSettings {
  if (typeof window === 'undefined') return { ...DEFAULT_LIVE_SETTINGS };
  try {
    const stored = localStorage.getItem(STORAGE_KEY);
    if (stored) {
      return { ...DEFAULT_LIVE_SETTINGS, ...(JSON.parse(stored) as Partial<LiveSettings>) };
    }
  } catch {
    // Private mode, a full quota, or a value written by an older shape.
  }
  return { ...DEFAULT_LIVE_SETTINGS };
}

function save(settings: LiveSettings): void {
  if (typeof window === 'undefined') return;
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(settings));
  } catch {
    // Losing the preference is better than throwing out of an input handler.
  }
}

class LiveOptionsState {
  settings = $state<LiveSettings>({ ...DEFAULT_LIVE_SETTINGS });

  #hydrated = false;

  hydrate() {
    if (this.#hydrated) return;
    this.settings = load();
    this.#hydrated = true;
  }

  persist() {
    save($state.snapshot(this.settings));
  }

  update(patch: Partial<LiveSettings>) {
    Object.assign(this.settings, patch);
    this.persist();
  }

  reset() {
    this.settings = { ...DEFAULT_LIVE_SETTINGS };
    this.persist();
  }
}

export const liveOptions = new LiveOptionsState();
