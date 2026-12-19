import type { Locator, Page } from '@playwright/test';
import { WorkspacePage } from './workspace.page';

/**
 * The settings view: the server section, the theme switch, the saved-runs
 * controls, and the about block.
 */
export class SettingsPage extends WorkspacePage {
  readonly endpoint: Locator;
  readonly connectionChip: Locator;
  readonly modelValue: Locator;
  readonly endpoints: Locator;

  readonly themeDark: Locator;
  readonly themeLight: Locator;

  readonly savedRunsDesc: Locator;
  readonly deleteAll: Locator;
  readonly confirmDeleteAll: Locator;

  readonly aboutVersion: Locator;
  readonly sourceLink: Locator;
  readonly preferences: Locator;

  constructor(page: Page) {
    super(page);
    const p = page;

    const row = (title: string) =>
      p
        .locator('#server .app-row')
        .filter({ has: p.locator(`.app-row-title:text-is("${title}")`) });
    this.endpoint = row('Endpoint').locator('.endpoint');
    this.connectionChip = row('Connection').locator('.app-chip');
    this.modelValue = row('Model').locator('.endpoint');
    this.endpoints = row('Endpoints').locator('.endpoints');

    const theme = p.getByRole('group', { name: 'Theme' });
    this.themeDark = theme.getByRole('button', { name: 'dark' });
    this.themeLight = theme.getByRole('button', { name: 'light' });

    const history = p.locator('#history');
    this.savedRunsDesc = history.locator('.app-row-desc');
    this.deleteAll = history.getByRole('button', { name: 'Delete all' });
    this.confirmDeleteAll = history.getByRole('button', { name: 'Confirm — delete all' });

    const about = p.locator('#about');
    this.aboutVersion = about.locator('.app-value').first();
    this.sourceLink = about.getByRole('link', { name: 'ferdinandmehlan/whisper-spring' });
    this.preferences = about.locator('.app-value').last();
  }

  async open(): Promise<void> {
    await this.page.goto('/settings');
  }
}
