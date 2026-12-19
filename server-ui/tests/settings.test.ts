import { expect, test } from '@playwright/test';
import { SettingsPage } from './pages/settings.page';
import { seedRuns } from './support/seed';

test('the server section reports the live endpoint and connection', async ({ page }) => {
  const app = new SettingsPage(page);
  await app.open();

  await expect(app.endpoint).toHaveText('http://localhost:8080');
  await expect(app.connectionChip).toContainText('reachable', { timeout: 15_000 });
  await expect(app.endpoints).toContainText('POST /api/transcription');
  await expect(app.endpoints).toContainText('WS /api/live?model=<id>');
});

test('the theme switches between dark and light and survives a reload', async ({ page }) => {
  const app = new SettingsPage(page);
  await app.open();

  await app.themeLight.click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
  await expect(app.themeLight).toHaveAttribute('aria-pressed', 'true');

  await page.reload();
  await expect(app.themeLight).toHaveAttribute('aria-pressed', 'true', { timeout: 15_000 });

  await app.themeDark.click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark');
});

test('delete all needs two clicks and clears the saved runs', async ({ page }) => {
  const app = new SettingsPage(page);
  await seedRuns(page, [
    { fileName: 'one.m4a', createdAt: '2026-01-01T10:00:00Z' },
    { fileName: 'two.m4a', createdAt: '2026-01-02T10:00:00Z' },
    { fileName: 'three.m4a', createdAt: '2026-01-03T10:00:00Z' }
  ]);
  await app.open();

  await expect(app.savedRunsDesc).toContainText('3 runs live in this browser');
  await expect(app.deleteAll).toBeEnabled();

  await app.deleteAll.click();
  await expect(app.confirmDeleteAll).toBeVisible();

  await app.confirmDeleteAll.click();
  await expect(app.savedRunsDesc).toContainText('No transcription runs are saved');
  await expect(app.deleteAll).toBeDisabled();
});

test('the about block shows version, source and storage', async ({ page }) => {
  const app = new SettingsPage(page);
  await app.open();

  await expect(app.aboutVersion).toHaveText(/^v[\w.-]+$/);
  await expect(app.sourceLink).toHaveAttribute(
    'href',
    'https://github.com/ferdinandmehlan/whisper-spring/'
  );
  await expect(app.sourceLink).toHaveAttribute('target', '_blank');
  await expect(app.preferences).toContainText('localStorage');
});
