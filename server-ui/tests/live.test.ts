import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';
import { LivePage } from './pages/live.page';
import { holdModel, releaseModel } from './support/model-lease';
import { HISTORY_KEY } from './support/seed';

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

  // After start, navigates to the session detail page.
  await page.waitForURL(/\/live\/[0-9a-f-]+/);
  await expect(app.engine).toHaveText('vad', { timeout: 30_000 });
  await expect(app.waiting).toHaveCount(0);

  await releaseModel(page);
});

test('waiting clears as soon as transcript frames arrive', async ({ page }) => {
  // The server sends `started` once at session start, before any model
  // acquisition, so a queued final can arrive long after it. The client must
  // clear the waiting banner on the first transcript frame, not on `started`.
  // A stubbed socket lets the test drive the exact envelope sequence.
  test.setTimeout(60_000);
  await page.addInitScript(() => {
    interface StubSocket {
      onopen: ((event: Event) => void) | null;
      onmessage: ((event: MessageEvent) => void) | null;
      onerror: ((event: Event) => void) | null;
      onclose: ((event: CloseEvent) => void) | null;
      sent: string[];
      receive(data: string): void;
    }
    const sockets: StubSocket[] = [];
    // Emissions can arrive while start() is still awaiting getUserMedia or
    // before the app has attached its handlers, so they queue here and are
    // delivered as soon as a socket exists and has a message handler.
    const pending: string[] = [];

    class StubWebSocket {
      static readonly OPEN = 1;
      readyState = StubWebSocket.OPEN;
      onopen: ((event: Event) => void) | null = null;
      onerror: ((event: Event) => void) | null = null;
      onclose: ((event: CloseEvent) => void) | null = null;
      sent: string[] = [];
      #handler: ((event: MessageEvent) => void) | null = null;
      #queued: string[] = [];

      constructor() {
        sockets.push(this);
        // Deliver whatever was emitted before this socket existed.
        while (pending.length > 0) {
          this.receive(pending.shift() as string);
        }
        setTimeout(() => this.onopen?.(new Event('open')), 0);
      }

      get onmessage() {
        return this.#handler;
      }

      set onmessage(handler) {
        this.#handler = handler;
        while (this.#queued.length > 0 && handler) {
          handler(new MessageEvent('message', { data: this.#queued.shift() }));
        }
      }

      receive(data: string) {
        if (this.#handler) {
          this.#handler(new MessageEvent('message', { data }));
        } else {
          this.#queued.push(data);
        }
      }

      send(data: unknown) {
        this.sent.push(String(data));
      }

      close() {
        this.readyState = 3;
        this.onclose?.(new CloseEvent('close'));
      }
    }

    const w = window as unknown as {
      emitControl: (control: Record<string, unknown>) => void;
      WebSocket: unknown;
    };
    w.emitControl = (control) => {
      const last = sockets[sockets.length - 1];
      if (last) {
        last.receive(JSON.stringify(control));
      } else {
        pending.push(JSON.stringify(control));
      }
    };
    w.WebSocket = StubWebSocket;
  });

  const app = new LivePage(page);
  await app.open();
  await app.model.selectOption(MODEL);
  await app.startRecording.click();

  // After start, the page navigates to /live/<uuid> showing the session detail.
  await page.waitForURL(/\/live\/[0-9a-f-]+/);

  const emit = (control: Record<string, unknown>) =>
    page.evaluate((c) => {
      (
        window as unknown as { emitControl: (control: Record<string, unknown>) => void }
      ).emitControl(c);
    }, control);

  // The session goes live, then queues behind the current holder of the model.
  await emit({ type: 'started', engine: 'vad' });
  await expect(app.engine).toHaveText('vad', { timeout: 15_000 });
  await emit({ type: 'waiting' });
  await expect(app.waiting).toBeVisible();

  // The first partial proves the model is no longer queued: the banner clears.
  await emit({ type: 'partial', text: 'and so the spring', t0: 1000 });
  await expect(app.waiting).toHaveCount(0);

  // And again for a committed frame, including the wait in between.
  await emit({ type: 'waiting' });
  await expect(app.waiting).toBeVisible();
  await emit({ type: 'committed', text: 'and so the spring.', t0: 1000, t1: 2400 });
  await expect(app.waiting).toHaveCount(0);

  // The client asks the stub for the final sweep and settles back to idle.
  await app.stopRecording.click();
  await expect(app.statusLeft()).toContainText('done', { timeout: 15_000 });
  await expect(app.error).toHaveCount(0);

  const storedRuns = await page.evaluate((key) => {
    const stored = localStorage.getItem(key);
    return stored ? JSON.parse(stored).runs : [];
  }, HISTORY_KEY);
  expect(storedRuns).toHaveLength(1);
  expect(storedRuns[0].source).toBe('live');
  expect(storedRuns[0].displayName).toBe('Live session');
  expect(storedRuns[0].segments[0].text).toBe('and so the spring.');

  await page.reload();
  await expect(app.recentRun('Live session')).toBeVisible();
});

test('stopping and restarting a live session keeps the same id', async ({ page }) => {
  test.setTimeout(120_000);
  const app = new LivePage(page);
  await app.open();
  await app.model.selectOption(MODEL);

  await app.startRecording.click();
  // After start, navigates to the session detail page.
  await page.waitForURL(/\/live\/[0-9a-f-]+/);
  await expect(app.engine).toHaveText('vad', { timeout: 30_000 });

  // Stop asks the engine for its final sweep; the server answers by closing
  // the socket, and the page settles back without an error.
  await app.stopRecording.click();

  await expect(app.statusLeft()).toContainText('done', { timeout: 30_000 });
  await expect(app.error).toHaveCount(0);

  // The detail page offers a restart button; restarting reuses this run id
  // rather than creating another history entry or changing the URL.
  const sessionUrl = page.url();
  await app.startRecording.click();
  await expect(page).toHaveURL(sessionUrl);
  await expect(app.engine).toHaveText('vad', { timeout: 30_000 });
  await app.stopRecording.click();
  await expect(app.statusLeft()).toContainText('done', { timeout: 30_000 });

  const storedRuns = await page.evaluate((key) => {
    const stored = localStorage.getItem(key);
    return stored ? JSON.parse(stored).runs : [];
  }, HISTORY_KEY);
  expect(storedRuns).toHaveLength(1);
  expect(storedRuns[0].id).toBe(sessionUrl.split('/').pop());
});
