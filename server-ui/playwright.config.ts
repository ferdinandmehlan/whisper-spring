import { defineConfig } from '@playwright/test';

export default defineConfig({
  testDir: 'tests',
  use: {
    // Base URL to use in actions like `await page.goto('/')`.
    baseURL: 'http://localhost:8080',
    // Collect trace when retrying the failed test.
    trace: 'on-first-retry',
    // Live-session tests open a microphone: fake media keeps them runnable on
    // headless machines without input hardware or permission prompts.
    launchOptions: {
      args: [
        '--use-fake-ui-for-media-stream',
        '--use-fake-device-for-media-stream',
        '--autoplay-policy=no-user-gesture-required'
      ]
    }
  }
});
