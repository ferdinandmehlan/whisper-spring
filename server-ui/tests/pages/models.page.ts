import type { Locator, Page } from '@playwright/test';
import { WorkspacePage } from './workspace.page';

function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * The models view: the storage head, the local catalog, the downloadable
 * models table, and the catalog's error state.
 */
export class ModelsPage extends WorkspacePage {
  readonly storageTotal: Locator;
  readonly catalogList: Locator;
  readonly availableList: Locator;
  readonly availableHint: Locator;
  readonly catalogError: Locator;
  readonly switchingNote: Locator;

  constructor(page: Page) {
    super(page);
    const p = page;

    this.storageTotal = p.locator('.storage-head .app-value');
    this.catalogList = p.locator('ul.list').first();
    this.availableList = p.locator('ul[aria-label="downloadable models"]');
    this.availableHint = p.locator('.available .hint');
    this.catalogError = p.getByRole('alert');
    this.switchingNote = p.locator('.switching');
  }

  async open(): Promise<void> {
    await this.page.goto('/models');
  }

  /** The catalog (server-scanned) row for a model id. */
  catalogRow(modelId: string): Locator {
    return this.catalogList.locator('li.row').filter({ has: this.name(modelId) });
  }

  /** The downloadable-models row for a model id. */
  availableRow(modelId: string): Locator {
    return this.availableList.locator('li.row').filter({ has: this.name(modelId) });
  }

  installedChip(modelId: string): Locator {
    return this.availableRow(modelId).getByText('installed', { exact: true });
  }

  downloadButton(modelId: string): Locator {
    return this.availableRow(modelId).getByRole('button', { name: 'Download' });
  }

  progress(modelId: string): Locator {
    return this.availableRow(modelId).getByRole('progressbar', {
      name: `download progress of ${modelId}`
    });
  }

  cancelDownload(modelId: string): Locator {
    return this.availableRow(modelId).getByRole('button', {
      name: `Cancel download of ${modelId}`
    });
  }

  private name(modelId: string): Locator {
    return this.page.locator('.name', { hasText: new RegExp(`^${escapeRegExp(modelId)}$`) });
  }
}
