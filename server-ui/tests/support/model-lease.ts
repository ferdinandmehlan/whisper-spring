import type { Page } from '@playwright/test';

/**
 * Holds the model lease exactly like a second client would: an in-page
 * transcription request.
 *
 * <p>Protocol v2 changed what holding means. A live session no longer queues
 * on connect, so the old holder - a raw socket sitting on the live endpoint -
 * no longer keeps the slot. The holder now does real work instead: one batch
 * transcription, which leases the model for the whole inference and releases
 * it when its stream ends. The request's promise sits on `window` so the test
 * releases the slot by letting it complete.
 *
 * <p>The audio crosses the evaluate boundary as base64. A Node Buffer does not
 * survive page.evaluate serialization - it arrives as undefined, the form part
 * becomes the literal string "undefined", and the server answers the
 * transcription with a 415 instead of holding the slot.
 */
export async function holdModel(
  page: Page,
  modelId: string,
  audio: ArrayBuffer | Uint8Array
): Promise<void> {
  const bytes = audio instanceof ArrayBuffer ? new Uint8Array(audio) : new Uint8Array(audio);
  const base64 = Buffer.from(bytes).toString('base64');
  await page.evaluate(
    ([model, base64]) => {
      const binary = atob(base64);
      const bytes = new Uint8Array(binary.length);
      for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);

      const form = new FormData();
      form.append('file', new Blob([bytes], { type: 'audio/m4a' }), 'sample.m4a');
      form.append('model', model);
      (window as unknown as { holder: Promise<unknown> }).holder = fetch('/api/transcription', {
        method: 'POST',
        body: form
      }).then((response) => {
        if (!response.ok) {
          return Promise.reject(new Error(`the holder answered HTTP ${response.status}`));
        }
        // The SSE stream stays open for the whole inference; reading it to the
        // end is what keeps the lease, so the promise settles exactly when the
        // model is free again.
        return response.text();
      });
    },
    [modelId, base64] as [string, string]
  );
}

/**
 * Waits until the holder's inference is done and the model is free again.
 */
export async function releaseModel(page: Page): Promise<void> {
  await page.evaluate(() => (window as unknown as { holder: Promise<unknown> }).holder);
}
