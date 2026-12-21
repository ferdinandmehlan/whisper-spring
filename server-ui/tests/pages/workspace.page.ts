import type { Locator, Page } from '@playwright/test';

export type View = 'Transcription' | 'Live' | 'Models' | 'Settings';

function escapeRegExp(text: string): string {
  return text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}

/**
 * The workspace shell every view shares: the three panes, the nav rail and its
 * collapse controls, the work-area status bar, and the recent-runs list.
 *
 * View-specific locators live on the subclasses; anything that is identical
 * across views lives here so tests never reach for raw selectors.
 */
export class WorkspacePage {
  readonly page: Page;

  readonly panes: Locator;
  readonly leftPane: Locator;
  readonly mainPane: Locator;
  readonly rightPane: Locator;

  constructor(page: Page) {
    this.page = page;
    this.panes = page.locator('.app-panes');
    this.leftPane = page.getByRole('complementary', { name: 'workspace' });
    this.mainPane = page.getByRole('region', { name: 'work area' });
    this.rightPane = page.getByRole('complementary').last();
  }

  /**
   * The rail's navigation link for a view. The accessible name includes the
   * shortcut kbd ("Models 3"), so match by prefix, not exact.
   */
  nav(view: View): Locator {
    return this.page.getByRole('link', { name: new RegExp(`^${view}\\b`) });
  }

  /** The rail item currently marked `aria-current="page"`. */
  activeNav(): Locator {
    return this.page.locator(
      '.rail nav a[aria-current="page"], .rail .rail-foot a[aria-current="page"]'
    );
  }

  async open(view: View): Promise<void> {
    await this.page.goto(`/${view.toLowerCase()}`);
    // Hydration completes just after load; wait for the rail so keyboard
    // shortcuts are already listening.
    await this.nav(view).waitFor();
  }

  /** The button that collapses the named pane (rail: `Collapse workspace`). */
  collapseButton(name: string): Locator {
    return this.page.getByRole('button', { name: `Collapse ${name}` });
  }

  /** The strip that expands a collapsed pane. */
  expandButton(name: string): Locator {
    return this.page.getByRole('button', { name: `Expand ${name}` });
  }

  statusBar(): Locator {
    return this.mainPane.locator('.status');
  }

  statusLeft(): Locator {
    return this.statusBar().locator('> span').first();
  }

  statusRight(): Locator {
    return this.statusBar().locator('> span').last();
  }

  /** The build version under the wordmark, e.g. `v0.1.0`. */
  version(): Locator {
    return this.page.locator('.brand .app-eyebrow');
  }

  /** A saved run's link in the rail's recent list; its name is `file · when`. */
  recentRun(fileName: string): Locator {
    return this.leftPane.getByRole('link', { name: new RegExp(escapeRegExp(fileName)) });
  }

  /** The pencil button that renames a saved run. */
  renameRun(displayName: string): Locator {
    return this.page.getByRole('button', { name: `Rename ${displayName}` });
  }

  /** The trash button that deletes a saved run. */
  deleteRun(displayName: string): Locator {
    return this.page.getByRole('button', { name: `Delete ${displayName}` });
  }
}
