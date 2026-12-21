import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: './tests/e2e',
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: process.env.CI ? 1 : 0,
  workers: process.env.CI ? 2 : 3,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: { baseURL: 'http://127.0.0.1:4173', trace: 'retain-on-failure', screenshot: 'only-on-failure' },
  projects: [
    { name: 'chromium', grepInvert: /@mobile-only\b/, use: { ...devices['Desktop Chrome'] } },
    { name: 'mobile', grepInvert: /@desktop-only\b/, use: { ...devices['Pixel 7'] } },
    { name: 'webkit', grepInvert: /@desktop-only\b/, use: { ...devices['iPhone 13'] } },
  ],
  webServer: {
    command: 'npm run dev -- --port 4173 --strictPort',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: !process.env.CI,
    env: {
      VITE_MAX_BOT_NAME: 'shawarma_test_bot',
      VITE_YANDEX_TILES_API_KEY: 'playwright-tiles-key',
      VITE_OSM_TILE_URL: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
    },
  },
})
