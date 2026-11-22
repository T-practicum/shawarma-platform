import { chromium } from '@playwright/test'
import { mkdir, writeFile } from 'node:fs/promises'
import { cpus, platform, arch, totalmem } from 'node:os'
import { FixtureBackend } from '../src/mocks/model.ts'
import { measureResponsiveness } from './responsiveness.mjs'

const url = process.env.PERF_BASE_URL || 'http://127.0.0.1:4174'
const browser = await chromium.launch({ headless: true })
const result = { measuredOn: new Date().toISOString(), kind: 'production-lab-with-fixture-api', baseUrl: url, browser: browser.version(), node: process.version, machine: { platform: platform(), arch: arch(), cpu: cpus()[0]?.model, logicalCpus: cpus().length, memoryGiB: Math.round(totalmem() / 1024 ** 3) }, profile: { width: 360, height: 800, cpuSlowdown: 4, downloadBitsPerSecond: 1600000, latencyMs: 150, coldRuns: 3, cacheDisabled: true }, budgets: { medianLcpMs: 2500, maxClsPerRun: 0.1, maxInteractionResponseMs: 200 }, routes: [] }
try {
  for (const path of ['/', '/places/1']) {
    const runs = []
    for (let run = 0; run < 3; run++) {
      const context = await browser.newContext({ viewport: { width: 360, height: 800 }, deviceScaleFactor: 1, isMobile: true })
      const page = await context.newPage()
      const backend = new FixtureBackend()
      await page.route('**/api/v1/**', async route => {
        const request = route.request()
        // Route-intercepted API fixtures receive the same latency separately.
        await new Promise(resolve => setTimeout(resolve, 150))
        const response = await backend.handle(new Request(request.url(), { method: request.method(), headers: request.headers(), body: request.postData() || undefined }))
        await route.fulfill({ status: response.status, headers: Object.fromEntries(response.headers), body: response.status === 204 ? undefined : await response.text() })
      })
      const cdp = await context.newCDPSession(page)
      await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 })
      await cdp.send('Network.enable')
      await cdp.send('Network.setCacheDisabled', { cacheDisabled: true })
      await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 150, downloadThroughput: 1600000 / 8, uploadThroughput: 750000 / 8 })
      await page.addInitScript(() => {
        window.__metrics = { lcp: 0, cls: 0 }
        new PerformanceObserver(list => { for (const entry of list.getEntries()) { window.__metrics.lcp = entry.startTime; window.__metrics.lcpElement = entry.element?.tagName + '.' + entry.element?.className } }).observe({ type: 'largest-contentful-paint', buffered: true })
        new PerformanceObserver(list => { for (const entry of list.getEntries()) if (!entry.hadRecentInput) window.__metrics.cls += entry.value }).observe({ type: 'layout-shift', buffered: true })
      })
      await page.goto(url + path)
      await page.getByRole('heading', { level: 1 }).waitFor()
      await page.waitForLoadState('networkidle')
      await page.waitForTimeout(1000)
      runs.push(await page.evaluate(() => ({ ...window.__metrics, resources: performance.getEntriesByType('resource').map(entry => ({ path: new URL(entry.name).pathname, startMs: Math.round(entry.startTime), durationMs: Math.round(entry.duration), transferBytes: entry.transferSize })) })))
      await context.close()
    }
    const medianLcp = runs.map(run => run.lcp).sort((a,b) => a-b)[1]
    result.routes.push({ path, runs, medianLcpMs: Math.round(medianLcp), passed: medianLcp <= 2500 && runs.every(run => run.cls <= 0.1) })
  }
  result.responsiveness = await measureResponsiveness(browser, url)
  await mkdir('artifacts', { recursive: true })
  await writeFile('artifacts/performance.json', JSON.stringify(result, null, 2) + '\n')
  console.log(JSON.stringify(result, null, 2))
  if (result.routes.some(route => !route.passed) || !result.responsiveness.passed) process.exitCode = 1
} finally { await browser.close() }
