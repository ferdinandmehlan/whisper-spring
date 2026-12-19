import { expect, test } from '@playwright/test';
import { WorkspacePage } from './pages/workspace.page';

test('app boots into the workspace shell', async ({ page }) => {
  const app = new WorkspacePage(page);
  await page.goto('/');

  await expect(page).toHaveURL(/\/transcription$/);
  await expect(app.panes).toHaveCount(1);
  await expect(app.panes.locator('.app-pane')).toHaveCount(3);
});

test('navigation shortcuts work with the rail open and collapsed', async ({ page }) => {
  const app = new WorkspacePage(page);
  await app.open('Transcription');

  await app.collapseButton('workspace').click();
  await page.keyboard.press('2');
  await expect(page).toHaveURL(/\/live$/);
  await page.keyboard.press('3');
  await expect(page).toHaveURL(/\/models$/);
  await app.expandButton('workspace').click();
  await expect(app.nav('Models')).toHaveAttribute('aria-current', 'page');

  await page.keyboard.press('0');
  await expect(page).toHaveURL(/\/settings$/);
  await expect(app.nav('Settings')).toHaveAttribute('aria-current', 'page');

  await page.keyboard.press('1');
  await expect(page).toHaveURL(/\/transcription$/);
});

test('navigation shortcuts are ignored while typing', async ({ page }) => {
  const app = new WorkspacePage(page);
  await app.open('Transcription');

  await app.page.getByRole('combobox', { name: 'Language' }).focus();
  await page.keyboard.press('2');
  await expect(page).toHaveURL(/\/transcription$/);
});

test('bracket keys collapse and expand the panes', async ({ page }) => {
  const app = new WorkspacePage(page);
  await app.open('Transcription');

  await page.keyboard.press('[');
  await expect(app.expandButton('workspace')).toBeVisible();
  await page.keyboard.press('[');
  await expect(app.collapseButton('workspace')).toBeVisible();

  await page.keyboard.press(']');
  await expect(app.expandButton('options')).toBeVisible();

  // With one pane hidden, `\` hides the rest; once both are hidden it brings
  // both back.
  await page.keyboard.press('\\');
  await expect(app.expandButton('workspace')).toBeVisible();
  await expect(app.expandButton('options')).toBeVisible();
  await page.keyboard.press('\\');
  await expect(app.collapseButton('workspace')).toBeVisible();
  await expect(app.collapseButton('options')).toBeVisible();
});

test('the rail shows the build version under the wordmark', async ({ page }) => {
  const app = new WorkspacePage(page);
  await app.open('Transcription');

  await expect(app.version()).toHaveText(/^v[\w.-]+$/);
});
