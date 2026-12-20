import type { Locator, Page } from '@playwright/test';
import { WorkspacePage } from './workspace.page';

/**
 * The live view: just enough for the protocol-v2 tests - model choice, the
 * record transport, the engine chip, and the waiting state.
 */
export class LivePage extends WorkspacePage {
  readonly model: Locator;
  readonly startRecording: Locator;
  readonly stopRecording: Locator;
  readonly waiting: Locator;
  readonly engine: Locator;
  readonly error: Locator;
  readonly transcript: Locator;

  constructor(page: Page) {
    super(page);
    this.model = page.getByRole('combobox', { name: 'Model' });
    this.startRecording = page.getByRole('button', { name: 'Start recording' });
    this.stopRecording = page.getByRole('button', { name: 'Stop recording' });
    this.waiting = page.getByRole('status');
    this.engine = page.locator('.engine');
    this.error = page.getByRole('alert');
    this.transcript = page.locator('.stream');
  }

  async open(): Promise<void> {
    await this.page.goto('/live');
  }
}
