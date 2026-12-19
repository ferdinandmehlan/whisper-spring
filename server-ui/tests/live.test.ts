import { expect, test } from '@playwright/test';
import { LivePage } from './pages/live.page';
import { holdModel, releaseModel } from './support/model-lease';

/** The model the compose stack mounts at /app/models. */
const MODEL = 'ggml-tiny';

test('a live session defaults to an available model', async ({ page }) => {
  const app = new LivePage(page);
  await app.open();

  await expect(app.model).not.toHaveValue('', { timeout: 15_000 });
});

test('a live session queues behind whoever holds the model', async ({ page }) => {
  test.setTimeout(180_000);
  const app = new LivePage(page);
  await app.open();
  await app.model.selectOption(MODEL);

  await holdModel(page, MODEL);
  await app.startRecording.click();

  await expect(app.waiting).toBeVisible({ timeout: 30_000 });

  await releaseModel(page);

  await expect(app.waiting).toBeHidden({ timeout: 60_000 });
});
