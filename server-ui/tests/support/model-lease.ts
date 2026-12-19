import type { Page } from '@playwright/test';

/**
 * Holds the model lease exactly like a second client would: a raw in-page
 * WebSocket on the live endpoint. The UI under test sees nothing special —
 * it just has to wait its turn.
 */
export async function holdModel(page: Page, modelId: string): Promise<void> {
  await page.evaluate(
    (model: string) =>
      new Promise<void>((resolve, reject) => {
        const socket = new WebSocket(
          `ws://${window.location.host}/api/live?model=${encodeURIComponent(model)}`
        );
        const timeout = setTimeout(() => {
          socket.close();
          reject(new Error(`holder for ${model} never reached started`));
        }, 60_000);
        socket.onmessage = (event) => {
          if (String(event.data).includes('"started"')) {
            clearTimeout(timeout);
            (window as unknown as { holder: WebSocket }).holder = socket;
            resolve();
          }
        };
        socket.onerror = () => reject(new Error(`holder for ${model} failed to connect`));
      }),
    modelId
  );
}

export async function releaseModel(page: Page): Promise<void> {
  await page.evaluate(() => {
    (window as unknown as { holder?: WebSocket }).holder?.close();
  });
}
