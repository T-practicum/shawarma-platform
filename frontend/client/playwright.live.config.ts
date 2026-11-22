import { defineConfig, devices } from '@playwright/test'

export default defineConfig({
  testDir: './tests/integration',
  testMatch: '**/*.spec.ts',
  outputDir: './artifacts/live-test-results',
  workers: 1,
  retries: 0,
  reporter: [['list']],
  use: { baseURL: 'http://127.0.0.1:18081', trace: 'retain-on-failure' },
  projects: [{ name: 'live-mobile', use: { ...devices['Pixel 7'] } }],
})
