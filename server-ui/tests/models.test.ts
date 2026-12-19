import { expect, test } from '@playwright/test';
import { ModelsPage } from './pages/models.page';

/** The model the compose stack mounts at /app/models. */
const MODEL = 'ggml-tiny';
/** `formatBytes(77_691_713)` — the catalog and the storage head agree on it. */
const MODEL_SIZE = '74 MB';

test('the catalog lists the models the server scans', async ({ page }) => {
  const app = new ModelsPage(page);
  await app.open();

  const row = app.catalogRow(MODEL);
  await expect(row).toBeVisible({ timeout: 15_000 });
  await expect(row.getByText(MODEL_SIZE)).toBeVisible();
  // The chip says what the server reports right now: loaded, in use or
  // available — which one varies with what the other tests have run.
  await expect(row.locator('.app-chip')).toHaveText(/available|loaded|in use/);
});

test('the storage head totals what is on disk', async ({ page }) => {
  const app = new ModelsPage(page);
  await app.open();

  await expect(app.storageTotal).toHaveText(MODEL_SIZE, { timeout: 15_000 });
  await expect(app.statusRight()).toHaveText(`${MODEL_SIZE} on disk`);
});

test('the available table marks installed models and offers the rest', async ({ page }) => {
  const app = new ModelsPage(page);
  await app.open();

  await expect(app.installedChip(MODEL)).toBeVisible({ timeout: 15_000 });
  await expect(app.downloadButton('ggml-base')).toBeVisible();
  expect(await app.availableList.locator('li.row').count()).toBeGreaterThan(1);
  await expect(app.availableHint).toContainText('whisper.model-download.base-url');
});

test('the switching note explains how a held model queues callers', async ({ page }) => {
  const app = new ModelsPage(page);
  await app.open();

  await expect(app.switchingNote).toContainText(
    'every other caller queues in order and waits; requests are never rejected'
  );
});

test('a missing models endpoint says so', async ({ page }) => {
  const app = new ModelsPage(page);
  await page.route('**/api/models**', (route) => route.abort());
  await app.open();

  await expect(app.catalogError).toBeVisible();
  await expect(app.catalogError).toContainText('GET /api/models failed');
  await expect(app.statusRight()).toHaveText('not ready');
});

test('a download can start, show progress and be cancelled', async ({ page }) => {
  test.slow();
  test.setTimeout(300_000);
  // The transfer is proxied by the server container, so without a route to
  // the model host there is nothing to watch.
  const reachable = await fetch('https://huggingface.co', {
    method: 'HEAD',
    signal: AbortSignal.timeout(10_000)
  })
    .then(() => true)
    .catch(() => false);
  test.skip(!reachable, 'no route to huggingface.co');

  const app = new ModelsPage(page);
  await app.open();

  const model = 'ggml-base-q5_1';
  await app.downloadButton(model).click({ timeout: 15_000 });

  await expect(app.progress(model)).toBeVisible({ timeout: 30_000 });
  await app.cancelDownload(model).click();

  // Whether the transfer resumes its Download button or reports a failure,
  // the progress bar goes away.
  await expect(app.progress(model)).toHaveCount(0, { timeout: 15_000 });
});
