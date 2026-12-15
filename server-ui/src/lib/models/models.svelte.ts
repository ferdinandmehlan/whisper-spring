export interface ModelInfo {
  id: string;
  sizeBytes: number | null;
}

/** The transfer state of a model download in flight. */
export interface DownloadProgress {
  bytesDone: number;
  bytesTotal: number | null;
}

/** A known ggml model the server can download, and its state on this server. */
export interface AvailableModel {
  id: string;
  sizeBytes: number | null;
  installed: boolean | null;
  download: DownloadProgress | null;
  error: string | null;
}

interface ModelListResponse {
  active: string | null;
  inUse: boolean;
  holder: string | null;
  models: ModelInfo[];
  available: AvailableModel[];
}

async function fetchModelList(): Promise<ModelListResponse> {
  const response = await fetch('/api/models');
  if (!response.ok) {
    throw new Error(`${response.status} ${response.statusText}`);
  }
  return (await response.json()) as ModelListResponse;
}

type Status = 'idle' | 'loading' | 'ready' | 'error';

/** How often an in-flight download re-reads the catalog. */
const POLL_INTERVAL_MS = 1500;

class ModelsState {
  status = $state<Status>('idle');
  error = $state<string | null>(null);
  active = $state<string | null>(null);
  inUse = $state(false);
  holder = $state<string | null>(null);
  list = $state<ModelInfo[]>([]);
  /** The known ggml catalog the server can download, with its local state. */
  available = $state<AvailableModel[]>([]);
  /** The model whose start was just accepted; settled once the server reports a terminal state. */
  pending = $state<string | null>(null);
  /** The message of the last rejected download or cancel action, null when none. */
  actionError = $state<string | null>(null);

  private fetching = false;
  private timer: ReturnType<typeof setInterval> | null = null;

  get loaded(): ModelInfo | undefined {
    return this.list.find((model) => model.id === this.active);
  }

  get totalBytes(): number {
    return this.list.reduce((sum, model) => sum + (model.sizeBytes ?? 0), 0);
  }

  /** The download currently in flight, if any. */
  get inFlight(): AvailableModel | undefined {
    return this.available.find((model) => model.download != null);
  }

  async load() {
    if (this.status === 'loading' || this.status === 'ready') return;
    await this.fetch();
  }

  async refresh() {
    if (this.status === 'loading') return;
    await this.fetch();
  }

  /**
   * Starts downloading a known model. The transfer runs on the server; while it is in flight
   * this state keeps polling the catalog, and the row in the available list shows the progress.
   */
  async download(id: string) {
    this.actionError = null;
    try {
      const response = await fetch(`/api/models/${encodeURIComponent(id)}/download`, {
        method: 'POST'
      });
      if (!response.ok) {
        this.actionError = await actionMessage(response, `the download of ${id} was not accepted`);
        return;
      }
      this.pending = id;
      await this.refresh();
    } catch (e) {
      this.actionError = e instanceof Error ? e.message : 'could not reach the server';
    }
  }

  /** Cancels the in-flight download of a known model. */
  async cancelDownload(id: string) {
    this.actionError = null;
    try {
      const response = await fetch(`/api/models/${encodeURIComponent(id)}/download/cancel`, {
        method: 'POST'
      });
      if (!response.ok) {
        this.actionError = await actionMessage(response, `the cancel of ${id} was not accepted`);
        return;
      }
      await this.refresh();
    } catch (e) {
      this.actionError = e instanceof Error ? e.message : 'could not reach the server';
    }
  }

  private async fetch() {
    if (this.fetching) return;
    this.fetching = true;
    this.status = 'loading';
    this.error = null;
    try {
      const data = await fetchModelList();
      this.active = data.active;
      this.inUse = data.inUse ?? false;
      this.holder = data.holder ?? null;
      this.list = data.models ?? [];
      this.available = data.available ?? [];
      this.settlePending();
      this.status = 'ready';
    } catch (e) {
      this.status = 'error';
      this.error = e instanceof Error ? e.message : 'could not reach the server';
    } finally {
      this.fetching = false;
      this.syncPolling();
    }
  }

  /**
   * Clears the pending id once the server no longer reports the transfer in flight and the
   * attempt has left a trace - the file is installed, or a failure is on record.
   */
  private settlePending() {
    if (this.pending == null) return;
    const entry = this.available.find((model) => model.id === this.pending);
    const anythingInFlight = this.available.some((model) => model.download != null);
    if (
      entry != null &&
      (entry.installed === true || (entry.download == null && !anythingInFlight))
    ) {
      this.pending = null;
    }
  }

  /** Keeps a poller alive while a download is in flight, and no other time. */
  private syncPolling() {
    const active = this.pending != null || this.inFlight != null;
    if (active && this.timer == null) {
      this.timer = setInterval(() => {
        void this.fetch();
      }, POLL_INTERVAL_MS);
    } else if (!active && this.timer != null) {
      clearInterval(this.timer);
      this.timer = null;
    }
  }
}

/** The message of a rejected action, from the ProblemDetail or OpenAI error shape. */
async function actionMessage(response: Response, fallback: string): Promise<string> {
  try {
    const body = (await response.json()) as { detail?: unknown; error?: { message?: unknown } };
    const detail =
      typeof body.detail === 'string'
        ? body.detail
        : body.error?.message != null
          ? String(body.error.message)
          : null;
    if (detail && detail.length > 0) return detail;
  } catch {
    // Not a JSON error body; fall through to the fallback.
  }
  return fallback;
}

export const models = new ModelsState();
