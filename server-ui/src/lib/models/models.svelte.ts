export interface ModelInfo {
  id: string;
  sizeBytes: number | null;
}

interface ModelListResponse {
  active: string | null;
  inUse: boolean;
  holder: string | null;
  models: ModelInfo[];
}

async function fetchModelList(): Promise<ModelListResponse> {
  const response = await fetch('/api/models');
  if (!response.ok) {
    throw new Error(`${response.status} ${response.statusText}`);
  }
  return (await response.json()) as ModelListResponse;
}

type Status = 'idle' | 'loading' | 'ready' | 'error';

class ModelsState {
  status = $state<Status>('idle');
  error = $state<string | null>(null);
  active = $state<string | null>(null);
  inUse = $state(false);
  holder = $state<string | null>(null);
  list = $state<ModelInfo[]>([]);

  get loaded(): ModelInfo | undefined {
    return this.list.find((model) => model.id === this.active);
  }

  get totalBytes(): number {
    return this.list.reduce((sum, model) => sum + (model.sizeBytes ?? 0), 0);
  }

  async load() {
    if (this.status === 'loading' || this.status === 'ready') return;
    await this.fetch();
  }

  async refresh() {
    if (this.status === 'loading') return;
    await this.fetch();
  }

  private async fetch() {
    this.status = 'loading';
    this.error = null;
    try {
      const data = await fetchModelList();
      this.active = data.active;
      this.inUse = data.inUse ?? false;
      this.holder = data.holder ?? null;
      this.list = data.models ?? [];
      this.status = 'ready';
    } catch (e) {
      this.status = 'error';
      this.error = e instanceof Error ? e.message : 'could not reach the server';
    }
  }
}

export const models = new ModelsState();
