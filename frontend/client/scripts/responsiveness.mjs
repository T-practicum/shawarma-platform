import { FixtureBackend, demoPhone, demoPassword } from '../src/mocks/model.ts'

const budgetMs = 200
const actions = [
  { key: 'modifier-selection', selector: '.option-row input[value="102"]' },
  { key: 'quantity-change', selector: '.item-quantity button' },
  { key: 'clear-dialog-open', selector: '.cart-list__heading button' },
  { key: 'checkout-start', selector: '.cart-checkout button' },
]

async function measureAction(page, action, click) {
  await page.evaluate(({ key, selector }) => {
    window.__interactionProbe = { key, result: null }
    const normalize = value => (value || '').replace(/\s/g, '')
    const total = () => normalize(document.querySelector('.item-options__bottom strong.money')?.textContent)
    const check = () => {
      if (key === 'modifier-selection') return document.querySelector('.option-row input[value="102"]')?.checked === true && total() === '300₽'
      if (key === 'quantity-change') return document.querySelector('.item-quantity .quantity-control__value')?.textContent?.trim() === '2' && total() === '600₽'
      if (key === 'clear-dialog-open') {
        const dialog = document.querySelector('.app-dialog[open]')
        return dialog?.querySelector('h2')?.textContent === 'Очистить корзину?' && document.activeElement?.textContent?.trim() === 'Оставить заказ'
      }
      if (key === 'checkout-start') {
        const button = document.querySelector('.cart-checkout button')
        return button?.disabled === true && /Проверяем|Оформляем/.test(button.textContent || '')
      }
      return false
    }
    const capture = event => {
      if (!(event.target instanceof Element) || !event.target.closest(selector)) return
      document.removeEventListener('click', capture, true)
      const started = performance.now()
      const frame = () => {
        const elapsed = performance.now() - started
        if (check()) window.__interactionProbe.result = { clickToFrameMs: elapsed, domVerified: true }
        else if (elapsed >= 5000) window.__interactionProbe.result = { clickToFrameMs: elapsed, domVerified: false, error: 'Expected DOM state was not reached' }
        else requestAnimationFrame(frame)
      }
      requestAnimationFrame(frame)
    }
    document.addEventListener('click', capture, true)
  }, action)
  await click()
  await page.waitForFunction(() => window.__interactionProbe?.result != null, undefined, { timeout: 6000 })
  const measured = await page.evaluate(() => window.__interactionProbe.result)
  return { action: action.key, ...measured, clickToFrameMs: Math.round(measured.clickToFrameMs * 10) / 10, passed: measured.domVerified && measured.clickToFrameMs <= budgetMs }
}

export async function measureResponsiveness(browser, url) {
  const report = {
    kind: 'lab-click-to-frame-after-verified-dom-update',
    method: 'Capture-phase performance.now() to requestAnimationFrame after the expected Vue DOM and focus state; checkout responses are held until the visible busy state is measured.',
    fieldInpMeasured: false,
    budgetMs,
    profile: { width: 360, height: 800, cpuSlowdown: 4, downloadBitsPerSecond: 1600000, latencyMs: 150, runs: 3 },
    runs: [],
    actions: [],
    passed: false,
  }
  for (let run = 0; run < 3; run++) {
    const context = await browser.newContext({ viewport: { width: 360, height: 800 }, deviceScaleFactor: 1, isMobile: true })
    const page = await context.newPage()
    const backend = new FixtureBackend()
    let holdResponses = false
    const held = []
    const samples = []
    let phase = 'setup'
    try {
      await page.route('**/api/v1/**', async route => {
        if (holdResponses) await new Promise(resolve => held.push(resolve))
        const request = route.request()
        await new Promise(resolve => setTimeout(resolve, 150))
        const response = await backend.handle(new Request(request.url(), { method: request.method(), headers: request.headers(), body: request.postData() || undefined }))
        await route.fulfill({ status: response.status, headers: Object.fromEntries(response.headers), body: response.status === 204 ? undefined : await response.text() })
      })
      const cdp = await context.newCDPSession(page)
      await cdp.send('Emulation.setCPUThrottlingRate', { rate: 4 })
      await cdp.send('Network.enable')
      await cdp.send('Network.setCacheDisabled', { cacheDisabled: true })
      await cdp.send('Network.emulateNetworkConditions', { offline: false, latency: 150, downloadThroughput: 1600000 / 8, uploadThroughput: 750000 / 8 })
      await page.goto(url + '/places/1/items/12')
      await page.getByLabel('Халапеньо').waitFor()
      await page.waitForLoadState('networkidle')
      await page.evaluate(() => document.fonts.ready)
      phase = actions[0].key
      samples.push(await measureAction(page, actions[0], () => page.getByLabel('Халапеньо').click()))
      phase = actions[1].key
      samples.push(await measureAction(page, actions[1], () => page.getByRole('button', { name: /Увеличить количество/ }).click()))

      phase = 'login-and-cart-setup'
      await page.getByRole('button', { name: /Добавить ·/ }).click()
      await page.getByLabel('Телефон', { exact: true }).fill(demoPhone)
      await page.getByLabel('Пароль', { exact: true }).fill(demoPassword)
      await page.getByRole('button', { name: 'Войти', exact: true }).click()
      await page.getByRole('button', { name: /Добавить ·/ }).click()
      await page.getByText('Блюдо добавлено в корзину', { exact: true }).waitFor()
      await page.goto(url + '/cart')
      await page.getByRole('button', { name: /Заказать ·/ }).waitFor()
      await page.waitForFunction(() => document.querySelector('.cart-checkout button')?.disabled === false)
      phase = actions[2].key
      samples.push(await measureAction(page, actions[2], () => page.getByRole('button', { name: 'Очистить', exact: true }).click()))
      await page.keyboard.press('Escape')
      await page.getByRole('dialog', { name: 'Очистить корзину?', exact: true }).waitFor({ state: 'hidden' })

      holdResponses = true
      phase = actions[3].key
      const checkout = await measureAction(page, actions[3], () => page.getByRole('button', { name: /Заказать ·/ }).click())
      checkout.beforeFixtureResponse = holdResponses
      samples.push(checkout)
      holdResponses = false
      held.splice(0).forEach(resolve => resolve())
      await page.getByRole('heading', { name: 'Заказ принят', exact: true }).waitFor()
      report.runs.push({ run: run + 1, samples, passed: samples.every(sample => sample.passed) })
    } catch {
      // Keep fixture credentials and tokens out of locator/network failure output.
      report.runs.push({ run: run + 1, samples, passed: false, error: `Scenario did not complete during ${phase}` })
    } finally {
      holdResponses = false
      held.splice(0).forEach(resolve => resolve())
      await context.close()
    }
  }
  report.actions = actions.map(({ key }) => {
    const samples = report.runs.map(run => run.samples.find(sample => sample.action === key)).filter(Boolean)
    const durations = samples.map(sample => sample.clickToFrameMs).sort((a, b) => a - b)
    return { action: key, completedRuns: samples.length, medianMs: durations[Math.floor(durations.length / 2)] ?? null, maxMs: durations[durations.length - 1] ?? null, passed: samples.length === 3 && samples.every(sample => sample.passed) }
  })
  report.passed = report.runs.every(run => run.passed)
  return report
}
