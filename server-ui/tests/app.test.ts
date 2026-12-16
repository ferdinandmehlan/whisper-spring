import { expect, test, type Page } from '@playwright/test';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/** The model the compose stack mounts at /app/models. */
const MODEL = 'ggml-tiny';
const AUDIO = path.join(path.dirname(fileURLToPath(import.meta.url)), 'fixtures', 'sample.m4a');

test('app boots into the workspace shell', async ({ page }) => {
  await page.goto('/');

  await expect(page).toHaveURL(/\/transcription$/);
  await expect(page.locator('.app-panes')).toHaveCount(1);
  await expect(page.locator('.app-pane')).toHaveCount(3);
});

test('navigation shortcuts work with the rail open and collapsed', async ({ page }) => {
  await page.goto('/transcription');
  await page.getByRole('button', { name: 'Collapse workspace' }).click();
  await page.keyboard.press('2');
  await expect(page).toHaveURL(/\/live$/);
  await page.keyboard.press('3');
  await expect(page).toHaveURL(/\/models$/);
  await page.getByRole('button', { name: 'Expand workspace' }).click();
  await expect(page.getByRole('link', { name: 'Models' })).toHaveAttribute('aria-current', 'page');
  await page.keyboard.press('0');
  await expect(page).toHaveURL(/\/settings$/);
  await expect(page.getByRole('link', { name: 'Settings' })).toHaveAttribute(
    'aria-current',
    'page'
  );
  await page.keyboard.press('1');
  await expect(page).toHaveURL(/\/transcription$/);
  const language = page.getByRole('combobox', { name: 'Language' });
  await language.focus();
  await page.keyboard.press('2');
  await expect(page).toHaveURL(/\/transcription$/);
});

test('the model dropdown lists what the server scans', async ({ page }) => {
  await page.goto('/transcription');
  await page.locator('input[type=file]').setInputFiles(AUDIO);

  const model = page.getByRole('combobox', { name: 'Model' });
  await expect(model.locator('option', { hasText: MODEL })).toHaveCount(1);
  await model.selectOption(MODEL);
  await expect(model).toHaveValue(MODEL);

  // The choice is persisted, so it survives a reload.
  await page.reload();
  await page.locator('input[type=file]').setInputFiles(AUDIO);
  await expect(page.getByRole('combobox', { name: 'Model' })).toHaveValue(MODEL, {
    timeout: 15_000
  });
});

test('a transcription defaults to an available model', async ({ page }) => {
  await page.goto('/transcription');
  await page.locator('input[type=file]').setInputFiles(AUDIO);

  const model = page.getByRole('combobox', { name: 'Model' });
  // The test stack's catalog is non-empty, so a model is picked for us.
  await expect(model).not.toHaveValue('', { timeout: 15_000 });

  // With a model picked, a run can start right away.
  const transcribe = page.getByRole('button', { name: 'Transcribe', exact: true });
  await expect(transcribe).toBeEnabled();
});

test('a live session defaults to an available model', async ({ page }) => {
  await page.goto('/live');

  await expect(page.getByRole('combobox', { name: 'Model' })).not.toHaveValue('', {
    timeout: 15_000
  });
});

/*
 * A raw in-page WebSocket on the live endpoint holds the model lease, exactly
 * like a second client would. The UI under test never sees anything special:
 * it just has to wait its turn.
 */
async function holdModel(page: Page) {
  await page.evaluate(
    (modelId: string) =>
      new Promise<void>((resolve, reject) => {
        const socket = new WebSocket(
          `ws://${window.location.host}/api/live?model=${encodeURIComponent(modelId)}`
        );
        const timeout = setTimeout(() => {
          socket.close();
          reject(new Error(`holder for ${modelId} never reached started`));
        }, 60_000);
        socket.onmessage = (event) => {
          if (String(event.data).includes('"started"')) {
            clearTimeout(timeout);
            (window as unknown as { holder: WebSocket }).holder = socket;
            resolve();
          }
        };
        socket.onerror = () => reject(new Error(`holder for ${modelId} failed to connect`));
      }),
    MODEL
  );
}

async function releaseModel(page: Page) {
  await page.evaluate(() => {
    (window as unknown as { holder?: WebSocket }).holder?.close();
  });
}

test('a transcription waits its turn while another client holds the model', async ({ page }) => {
  test.setTimeout(180_000);
  await page.goto('/transcription');
  await page.locator('input[type=file]').setInputFiles(AUDIO);
  await page.getByRole('combobox', { name: 'Model' }).selectOption(MODEL);

  await holdModel(page);
  await page.getByRole('button', { name: 'Transcribe', exact: true }).click();

  // The press owns a run, so the URL becomes its own right away.
  await expect(page).toHaveURL(/\/transcription\/[0-9a-f-]{36}$/);

  await expect(page.getByText('waiting for a free model…')).toBeVisible({ timeout: 30_000 });
  await expect(page.locator('.app-chip').filter({ hasText: 'waiting for model' })).toBeVisible();

  await releaseModel(page);

  await expect(page.getByText('waiting for a free model…')).toBeHidden({ timeout: 90_000 });
  await expect(page.locator('.segment .text').first()).toBeVisible({ timeout: 90_000 });

  // What streamed in is kept in the browser, so a reload shows the run again.
  await page.reload();
  await expect(page.locator('.segment .text').first()).toBeVisible({ timeout: 30_000 });
});

test('a live session queues behind whoever holds the model', async ({ page }) => {
  test.setTimeout(180_000);
  await page.goto('/live');
  await page.getByRole('combobox', { name: 'Model' }).selectOption(MODEL);

  await holdModel(page);
  await page.getByRole('button', { name: 'Start recording' }).click();

  const waiting = page.locator('.waiting').filter({ hasText: 'Waiting for the model' });
  await expect(waiting).toBeVisible({ timeout: 30_000 });

  await releaseModel(page);

  await expect(waiting).toBeHidden({ timeout: 60_000 });
});
