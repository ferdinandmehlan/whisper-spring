import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';
import { LivePage } from './pages/live.page';
import { holdModel, releaseModel } from './support/model-lease';

/** The model the compose stack mounts at /app/models. */
const MODEL = 'ggml-tiny';
const AUDIO = fileURLToPath(new URL('./fixtures/sample.m4a', import.meta.url));

test('a live session defaults to an available model', async ({ page }) => {
  const app = new LivePage(page);
  await app.open();

  await expect(app.model).not.toHaveValue('', { timeout: 15_000 });
});

test('a live session starts without holding the model', async ({ page }) => {
  test.setTimeout(120_000);
  const app = new LivePage(page);
  await app.open();
  await app.model.selectOption(MODEL);

  // A batch transcription keeps the slot for the whole inference. A
  // protocol-v1 session would have queued behind it on connect; protocol v2
  // leases per inference, so the session starts without the model - and the
  // fake microphone stays silent, so no utterance ever has to queue up.
  await holdModel(page, MODEL, await readFile(AUDIO));
  await app.startRecording.click();

  await expect(app.engine).toHaveText('vad', { timeout: 30_000 });
  await expect(app.waiting).toHaveCount(0);

  await releaseModel(page);
});

test('stopping a live session ends it cleanly', async ({ page }) => {
  test.setTimeout(120_000);
  const app = new LivePage(page);
  await app.open();
  await app.model.selectOption(MODEL);

  await app.startRecording.click();
  await expect(app.engine).toHaveText('vad', { timeout: 30_000 });

  // Stop asks the engine for its final sweep; the server answers by closing
  // the socket, and the page settles back to idle without an error.
  await app.stopRecording.click();

  await expect(app.statusLeft()).toHaveText('idle · /api/live', { timeout: 30_000 });
  await expect(app.engine).toHaveCount(0);
  await expect(app.error).toHaveCount(0);
});
