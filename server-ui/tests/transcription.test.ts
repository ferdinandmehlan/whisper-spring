import { readFile } from 'node:fs/promises';
import { expect, test } from '@playwright/test';
import { fileURLToPath } from 'node:url';
import { TranscriptionPage } from './pages/transcription.page';
import { holdModel, releaseModel } from './support/model-lease';
import { HISTORY_KEY, seedRuns } from './support/seed';
import { stubTranscriptionStream } from './support/stream';

/** The model the compose stack mounts at /app/models. */
const MODEL = 'ggml-tiny';
const AUDIO = fileURLToPath(new URL('./fixtures/sample.m4a', import.meta.url));

/* ---------------------------------------------------------------------------
 * Workspace
 * ------------------------------------------------------------------------- */

test('the model dropdown lists what the server scans', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await app.open();
  await app.attachAudio(AUDIO);

  await expect(app.model.locator('option', { hasText: MODEL })).toHaveCount(1);
  await app.selectModel(MODEL);
  await expect(app.model).toHaveValue(MODEL);

  // The choice is persisted, so it survives a reload.
  await page.reload();
  await app.attachAudio(AUDIO);
  await expect(app.model).toHaveValue(MODEL, { timeout: 15_000 });
});

test('a transcription defaults to an available model', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await app.open();
  await app.attachAudio(AUDIO);

  // The test stack's catalog is non-empty, so a model is picked for us.
  await expect(app.model).not.toHaveValue('', { timeout: 15_000 });
  await expect(app.transcribe).toBeEnabled({ timeout: 15_000 });
});

test('an empty workspace invites a drop and shows nothing saved', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await app.open();

  await expect(app.dropTitle).toBeVisible();
  await expect(app.formats).toBeVisible();
  await expect(app.browseFiles).toBeVisible();
  await expect(app.transcribe).toHaveCount(0);
  await expect(app.statusLeft()).toHaveText('idle · /api/transcription');
  await expect(app.statusRight()).toHaveText('no saved runs');
});

test('picking a file shows it with its size, prompt and actions', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await app.open();
  await app.attachAudio(AUDIO);

  await expect(app.fileName).toHaveText('sample.m4a');
  await expect(app.fileSize).toHaveText('211 kB');
  await expect(app.prompt).toBeVisible();
  await expect(app.changeFile).toBeVisible();
  await expect(app.transcribe).toBeEnabled({ timeout: 15_000 });

  await app.removeFile.click();
  await expect(app.dropTitle).toBeVisible();
});

test('submitting without a model explains why', async ({ page }) => {
  const app = new TranscriptionPage(page);
  // No models reach the page, so no default is ever picked for it.
  await page.route('**/api/models**', (route) => route.abort());
  await app.open();
  await app.attachAudio(AUDIO);

  await expect(app.modelHint).toBeVisible();
  await expect(app.transcribe).toBeDisabled();

  await app.prompt.press('Enter');
  await expect(app.submitError).toHaveText('Select a model first — every request must name one.');
});

/* ---------------------------------------------------------------------------
 * Options
 * ------------------------------------------------------------------------- */

test('options survive a reload', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await app.open();
  await app.attachAudio(AUDIO);

  await app.language.selectOption('de');
  await app.translate.click();
  await app.bestCandidates.selectOption('4');
  await app.temperature.fill('0.5');

  await page.reload();
  await app.attachAudio(AUDIO);

  await expect(app.language).toHaveValue('de', { timeout: 15_000 });
  await expect(app.translate).toHaveAttribute('aria-pressed', 'true');
  await expect(app.bestCandidates).toHaveValue('4');
  await expect(app.temperature).toHaveValue('0.5');
});

test('restore defaults puts every option back', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await app.open();
  await app.attachAudio(AUDIO);

  await app.language.selectOption('de');
  await app.translate.click();
  await app.restoreDefaults.click();

  await expect(app.language).toHaveValue('auto');
  await expect(app.translate).toHaveAttribute('aria-pressed', 'false');
  await expect(app.temperature).toHaveValue('0');
});

/* ---------------------------------------------------------------------------
 * Saved runs
 * ------------------------------------------------------------------------- */

test('recent runs list the saved runs, newest first', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await seedRuns(page, [
    { fileName: 'old.m4a', createdAt: '2026-01-02T10:00:00Z' },
    { fileName: 'new.m4a', createdAt: '2026-01-03T10:00:00Z' }
  ]);
  await app.open();

  const list = app.page.locator('.recent-item');
  await expect(list).toHaveCount(2);
  await expect(list.first()).toContainText('new.m4a');
  await expect(list.last()).toContainText('old.m4a');

  // A rail row links to the run's own page, and marks itself once there.
  await app.recentRun('new.m4a').click();
  await expect(page).toHaveURL(/\/transcription\/[0-9a-f-]{36}$/);
  await expect(app.runTitle).toContainText('new.m4a');
  await expect(app.recentRun('new.m4a')).toHaveAttribute('aria-current', 'page');
});

test('a recent run can be deleted from the rail', async ({ page }) => {
  const app = new TranscriptionPage(page);
  await seedRuns(page, [
    { fileName: 'keep.m4a', createdAt: '2026-01-02T10:00:00Z' },
    { fileName: 'drop.m4a', createdAt: '2026-01-03T10:00:00Z' }
  ]);
  await app.open();

  // The trash only appears on hover, so reach it through the row.
  await app.recentRun('drop.m4a').hover();
  await app.deleteRun('drop.m4a').click();

  await expect(app.recentRun('drop.m4a')).toHaveCount(0);
  await expect(app.recentRun('keep.m4a')).toBeVisible();
});

test('a recent live run can be renamed from the rail', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const id = crypto.randomUUID();
  await seedRuns(page, [
    {
      id,
      fileName: 'live-session',
      displayName: 'Live meeting',
      source: 'live',
      fileSize: '',
      segments: [{ start: 0, end: 900, text: 'Hello world.' }]
    }
  ]);
  await app.open();

  await app.recentRun('Live meeting').hover();
  await app.renameRun('Live meeting').click();
  const input = app.page.getByRole('textbox', { name: 'Rename Live meeting' });
  await input.fill('Meeting notes');
  await input.press('Enter');

  await expect(app.recentRun('Meeting notes')).toBeVisible();
  await app.recentRun('Meeting notes').click();
  await expect(app.runTitle).toContainText('Meeting notes');
  await expect(app.runChips.filter({ hasText: 'live' })).toBeVisible();
  await expect(app.firstSegment).toHaveText('Hello world.');

  const storedName = await page.evaluate((key) => {
    const stored = localStorage.getItem(key);
    return stored ? JSON.parse(stored).runs[0].displayName : null;
  }, HISTORY_KEY);
  expect(storedName).toBe('Meeting notes');
});

test('a saved run renders its segments on its own page', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const id = crypto.randomUUID();
  await seedRuns(page, [
    {
      id,
      fileName: 'sample.m4a',
      fileSize: '211 kB',
      segments: [
        { start: 0, end: 1_834, text: 'Hello world.' },
        { start: 1_834, end: 4_210, text: 'A second segment.' }
      ]
    }
  ]);
  await app.openRun(id);

  await expect(app.runTitle).toContainText('sample.m4a');
  await expect(app.runChips).toHaveCount(3);
  await expect(app.runChips.filter({ hasText: '211 kB' })).toBeVisible();
  await expect(app.runChips.filter({ hasText: MODEL })).toBeVisible();
  await expect(app.segments).toHaveCount(2);
  await expect(app.firstSegment).toHaveText('Hello world.');
  // A finished run shows no progress bar.
  await expect(app.runProgress).toHaveCount(0);
});

test('timestamps appear on demand for a finished run', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const id = crypto.randomUUID();
  await seedRuns(page, [
    {
      id,
      fileName: 'sample.m4a',
      segments: [
        { start: 0, end: 1_834, text: 'Hello world.' },
        { start: 1_834, end: 4_210, text: 'A second segment.' }
      ]
    }
  ]);
  await app.openRun(id);

  await expect(app.timestamps).toHaveCount(0);

  await app.includeTimestamps.click();
  await expect(app.includeTimestamps).toHaveAttribute('aria-pressed', 'true');
  await expect(app.timestamps).toHaveCount(2);
  await expect(app.timestamps.nth(0)).toHaveText('00:00');
  await expect(app.timestamps.nth(1)).toHaveText('00:01');
});

test('an unknown run id offers a way back', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const id = crypto.randomUUID();
  await app.openRun(id);

  await expect(app.missingTitle).toBeVisible();
  await expect(app.statusLeft()).toHaveText(`missing · ${id.slice(0, 8)}`);

  await app.newTranscription.click();
  await expect(page).toHaveURL(/\/transcription$/);
});

test('a run interrupted mid-stream is marked failed on the next visit', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const id = crypto.randomUUID();
  await seedRuns(page, [
    {
      id,
      fileName: 'sample.m4a',
      status: 'transcribing',
      progress: 35,
      durationMs: 60_000,
      segments: [{ start: 0, end: 900, text: 'Partial.' }]
    }
  ]);
  await app.openRun(id);

  await expect(app.runError).toBeVisible();
  await expect(app.runError).toContainText(
    'Interrupted — the page was reloaded or closed mid-run.'
  );
  // What streamed in before the reload is kept.
  await expect(app.firstSegment).toHaveText('Partial.');
  // The sweep drops the progress of a run that never finished.
  await expect(app.runProgress).toHaveCount(0);
});

/* ---------------------------------------------------------------------------
 * Progress
 * ------------------------------------------------------------------------- */

test('a running transcription shows its progress bar and processed time', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const stream = await stubTranscriptionStream(page);
  await app.open();
  await app.attachAudio(AUDIO);
  await app.selectModel(MODEL);

  await app.transcribe.click();
  await expect(page).toHaveURL(/\/transcription\/[0-9a-f-]{36}$/);

  await stream.send('started', { model: MODEL, durationMs: 60_000 });
  await stream.send('progress', { progress: 35 });

  await expect(app.progressBar).toHaveAttribute('aria-valuenow', '35');
  await expect(app.progressLabel).toHaveText('Transcribing… 35% · 00:21 / 01:00');

  // Finishing the stream drops the bar: a done run keeps no progress.
  await stream.close();
  await expect(app.runProgress).toHaveCount(0);
});

test('progress shows a plain percentage when the audio length is unknown', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const stream = await stubTranscriptionStream(page);
  await app.open();
  await app.attachAudio(AUDIO);
  await app.selectModel(MODEL);

  await app.transcribe.click();
  await expect(page).toHaveURL(/\/transcription\/[0-9a-f-]{36}$/);

  await stream.send('started', { model: MODEL });
  await stream.send('progress', { progress: 35 });

  await expect(app.progressBar).toHaveAttribute('aria-valuenow', '35');
  await expect(app.progressLabel).toHaveText('Transcribing… 35%');
});

test('the transcript follows the newest segment until the reader scrolls up', async ({ page }) => {
  const app = new TranscriptionPage(page);
  const stream = await stubTranscriptionStream(page);
  await app.open();
  await app.attachAudio(AUDIO);
  await app.selectModel(MODEL);

  await app.transcribe.click();
  await expect(page).toHaveURL(/\/transcription\/[0-9a-f-]{36}$/);
  await stream.send('started', { model: MODEL, durationMs: 60_000 });

  // Enough segments to overflow the pane and force real scrolling.
  for (let i = 0; i < 40; i += 1) {
    await stream.send('segment', {
      start: i * 1000,
      end: i * 1000 + 900,
      text: `Line number ${i}`
    });
  }

  // Pinned to the bottom: the newest segment stays in view while the run
  // header keeps its place at the top of the page.
  await expect(app.segments.last()).toBeInViewport();
  await expect(app.runTitle).toBeVisible();

  // Scrolling up detaches the view: later segments must not drag it back.
  await app.segmentsPane.evaluate((el) => {
    el.scrollTop = 0;
    el.dispatchEvent(new Event('scroll'));
  });
  await stream.send('segment', { start: 40_000, end: 40_900, text: 'Line number 40' });
  await expect(app.segments.last()).not.toBeInViewport();

  await stream.close();
});

/* ---------------------------------------------------------------------------
 * The real thing
 * ------------------------------------------------------------------------- */

test('a transcription streams segments, survives a reload, and exports', async ({
  page,
  context
}) => {
  test.setTimeout(120_000);
  const app = new TranscriptionPage(page);
  await app.open();
  await app.attachAudio(AUDIO);
  await app.selectModel(MODEL);

  await app.transcribe.click();

  // The press owns a run, so the URL becomes its own right away.
  await expect(page).toHaveURL(/\/transcription\/[0-9a-f-]{36}$/);
  await expect(app.firstSegment).toBeVisible({ timeout: 60_000 });

  // What streamed in is kept in the browser, so a reload shows the run again.
  await page.reload();
  await expect(app.firstSegment).toBeVisible({ timeout: 30_000 });

  // The export buttons hand the transcript out, as clipboard text and as a
  // file named after the audio.
  const firstText = await app.firstSegment.innerText();
  await context.grantPermissions(['clipboard-read', 'clipboard-write']);
  await app.copyTranscript.click();
  await expect
    .poll(async () => page.evaluate(() => navigator.clipboard.readText()))
    .toContain(firstText);

  const download = await Promise.all([
    page.waitForEvent('download'),
    app.downloadTranscript.click()
  ]).then(([result]) => result);
  expect(download.suggestedFilename()).toBe('sample.txt');
});

test('a transcription waits its turn while another client holds the model', async ({ page }) => {
  test.setTimeout(180_000);
  const app = new TranscriptionPage(page);
  await app.open();
  await app.attachAudio(AUDIO);
  await app.selectModel(MODEL);

  // The holder transcribes the same fixture: one inference, and the slot is
  // held until its stream ends.
  await holdModel(page, MODEL, await readFile(AUDIO));
  await app.transcribe.click();

  await expect(page).toHaveURL(/\/transcription\/[0-9a-f-]{36}$/);
  await expect(app.waitingForModel).toBeVisible({ timeout: 30_000 });
  await expect(app.waitingChip).toBeVisible();

  await releaseModel(page);

  await expect(app.waitingForModel).toBeHidden({ timeout: 90_000 });
  await expect(app.firstSegment).toBeVisible({ timeout: 90_000 });

  await page.reload();
  await expect(app.firstSegment).toBeVisible({ timeout: 30_000 });
});
