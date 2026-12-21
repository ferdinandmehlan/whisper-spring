import type { Page } from '@playwright/test';

/**
 * A handle on the stubbed transcription stream, for pushing frames from the
 * test side while a run is held mid-transcription.
 */
export interface TranscriptionStreamStub {
  /** Push one SSE frame, e.g. `send('progress', { progress: 35 })`. */
  send(event: string, data: unknown): Promise<void>;

  /** End the stream; the run completes. */
  close(): Promise<void>;

  /** Break the stream; the run fails with the given message. */
  fail(message: string): Promise<void>;
}

/**
 * Replaces `fetch` for the transcription endpoint with a response whose body
 * is a stream the test fills frame by frame. A run started against this stub
 * stays mid-transcription for as long as the test wants, so the progress bar
 * can be asserted without racing the real model — which finishes too quickly
 * to catch on this machine.
 *
 * <p>Install this before the page loads: the override lives on `window` and
 * survives the client-side navigation to the run's page. The real server is
 * still needed for the model catalog the workspace loads.
 */
export async function stubTranscriptionStream(page: Page): Promise<TranscriptionStreamStub> {
  await page.addInitScript(() => {
    const nativeFetch = window.fetch.bind(window);

    window.fetch = (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
      if (!url.startsWith('/api/transcription')) return nativeFetch(input, init);

      const stream = new ReadableStream<Uint8Array>({
        start(controller) {
          (window as unknown as { sse?: ReadableStreamDefaultController<Uint8Array> }).sse =
            controller;
        }
      });
      return Promise.resolve(new Response(stream, { status: 200 }));
    };
  });

  return {
    send: (event, data) =>
      page.evaluate(
        ([name, payload]) => {
          const hook = window as unknown as { sse?: ReadableStreamDefaultController<Uint8Array> };
          const frame = `event:${name}\ndata: ${JSON.stringify(payload)}\n\n`;
          hook.sse?.enqueue(new TextEncoder().encode(frame));
        },
        [event, data]
      ),
    close: () =>
      page.evaluate(() => {
        const hook = window as unknown as { sse?: ReadableStreamDefaultController<Uint8Array> };
        hook.sse?.close();
      }),
    fail: (message) =>
      page.evaluate((text) => {
        const hook = window as unknown as { sse?: ReadableStreamDefaultController<Uint8Array> };
        hook.sse?.error(new Error(text));
      }, message)
  };
}
