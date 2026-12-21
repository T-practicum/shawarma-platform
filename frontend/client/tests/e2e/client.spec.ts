import { expect, test, type Locator, type Page } from '@playwright/test'
import { FixtureBackend, demoPhone, demoPassword, tokenFor } from '../../src/mocks/model'
import type { Order } from '../../src/shared/api/schemas'

async function installBackend(page: Page, backend: FixtureBackend) {
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const response = await backend.handle(new Request(request.url(), { method: request.method(), headers: request.headers(), body: request.postData() || undefined }))
    await route.fulfill({ status: response.status, headers: Object.fromEntries(response.headers.entries()), body: response.status === 204 ? undefined : await response.text() })
  })
}
async function login(page: Page) {
  await page.getByLabel('Телефон', { exact: true }).fill(demoPhone)
  await page.getByLabel('Пароль', { exact: true }).fill(demoPassword)
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
}
function completedOrder(orderId: number): Order {
  return {
    order_id: orderId, place_id: 1, status: 'COMPLETED', order_type: 'PICKUP', customer_name: 'Иван',
    subtotal_amount: 270, discount_amount: 0, total_amount: 270, created_at: '2026-11-18T12:00:00Z', completed_at: '2026-11-18T12:20:00Z', review: null,
    items: [{ dish_name: 'Шаурма классическая', quantity: 1, base_price: 270, subtotal: 270 }],
  }
}
async function addClassic(page: Page) {
  await page.goto('/places/1/items/12')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page).toHaveURL(/\/login/)
  await login(page)
  await expect(page).toHaveURL(/\/places\/1\/items\/12/)
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  await page.goto('/cart')
  await expect(page.getByRole('button', { name: /Заказать ·/ })).toBeEnabled()
}

test('Telegram opens a private order through ticket registration without restoring a browser account', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105)]
  await installBackend(page, backend)
  let restores = 0
  await page.route('**/api/v1/auth/refresh', route => { restores++; return route.fulfill({ status: 401 }) })
  await page.addInitScript(() => {
    Object.assign(window, { Telegram: { WebApp: { initData: 'user=raw%2Bdata', initDataUnsafe: { start_param: 'order_105' } } } })
  })
  await page.route('**/integrations/v1/auth/miniapp/session', route => {
    expect(route.request().postDataJSON()).toEqual({ provider: 'TELEGRAM', init_data: 'user=raw%2Bdata' })
    return route.fulfill({ json: { state: 'ACCOUNT_REQUIRED', miniapp_ticket: 'single-use', expires_in: 300 } })
  })
  await page.route('**/integrations/v1/auth/miniapp/register', route => {
    expect(route.request().postDataJSON()).toEqual({ miniapp_ticket: 'single-use' })
    return route.fulfill({ status: 201, json: { access_token: tokenFor(backend.state.accounts[0]!), token_type: 'Bearer', expires_in: 900 } })
  })
  await page.goto('/#tgWebAppData=example')
  await page.getByRole('button', { name: 'Продолжить с Telegram' }).click()
  await expect(page).toHaveURL('/orders/105')
  await expect(page.getByRole('heading', { name: 'Заказ №105' })).toBeVisible()
  expect(restores).toBe(0)
})

test('Telegram links an existing customer explicitly and resumes one add before subscribing', async ({ page }) => {
  await checkoutWithMessenger(page, 'TELEGRAM')
})

test('MAX links an existing customer and keeps the order when the subscription fails', async ({ page }) => {
  await checkoutWithMessenger(page, 'MAX')
})

async function checkoutWithMessenger(page: Page, provider: 'TELEGRAM' | 'MAX') {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  const name = provider === 'MAX' ? 'MAX' : 'Telegram'
  await page.addInitScript(provider => {
    const WebApp = { initData: 'signed-launch', initDataUnsafe: { start_param: 'place_1' } }
    Object.assign(window, provider === 'MAX' ? { WebApp } : { Telegram: { WebApp } })
  }, provider)
  let attempts = 0
  let links = 0
  let adds = 0
  let subscribed = false
  page.on('request', request => {
    if (request.method() === 'POST' && request.url().endsWith('/cart/items')) adds++
  })
  await page.route('**/integrations/v1/**', route => {
    const request = route.request()
    if (request.url().endsWith('/session')) return route.fulfill({ json: { state: 'ACCOUNT_REQUIRED', miniapp_ticket: 'ticket', expires_in: 300 } })
    if (request.url().endsWith('/link')) {
      expect(request.headers().authorization).toMatch(/^Bearer /)
      expect(request.postDataJSON()).toEqual({ miniapp_ticket: 'ticket' })
      links++
      return route.fulfill({ status: 204 })
    }
    if (request.url().endsWith('/bot-channels')) return route.fulfill({ json: { channels: [{ provider, linked: true, enabled: true, can_notify: true }] } })
    if (request.url().endsWith('/subscription')) {
      if (request.method() === 'PUT') {
        expect(request.postDataJSON()).toEqual({ enabled: true, provider })
        attempts++
        if (provider === 'MAX' && attempts === 1) return route.fulfill({ status: 503, json: { code: 'INTEGRATION_UNAVAILABLE' } })
        subscribed = true
      }
      return route.fulfill({ json: { enabled: subscribed, provider: subscribed ? provider : null } })
    }
    return route.fulfill({ status: 404 })
  })
  await page.goto(provider === 'MAX' ? '/#WebAppData=example' : '/#tgWebAppData=example')
  await page.locator('a[href^="/places/1/items/12"]').first().click()
  await page.getByLabel('Халапеньо').check()
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await page.getByRole('button', { name: 'Войти в аккаунт Шаурмы' }).click()
  await login(page)
  await expect(page.getByText(`Привязать ${name} к аккаунту`, { exact: false })).toBeVisible()
  expect(links).toBe(0)
  await page.getByRole('button', { name: 'Подтвердить привязку' }).click()
  await page.getByRole('link', { name: 'Проверить заказ' }).click()
  expect(links).toBe(1)
  expect(adds).toBe(1)
  await page.getByRole('button', { name, exact: true }).click()
  const orderRequest = page.waitForRequest(request => request.method() === 'POST' && request.url().endsWith('/api/v1/orders'))
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  const request = await orderRequest
  expect(request.headers()['idempotency-key']).toBeTruthy()
  expect(request.postDataJSON()).toEqual({})
  await expect(page).toHaveURL(/\/orders\/\d+$/)
  if (provider === 'MAX') {
    await expect(page.getByText(/Заказ оформлен. Уведомления не подключились/)).toBeVisible()
    await page.getByRole('button', { name, exact: true }).click()
  }
  await expect(page.getByRole('button', { name: 'Отключить' })).toBeVisible()
  expect(subscribed).toBe(true)
  expect(backend.state.orders[7]).toHaveLength(1)
}

test('MAX restores a committed registration after a lost response', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105)]
  await installBackend(page, backend)
  await page.addInitScript(() => {
    Object.assign(window, { WebApp: { initData: 'max-launch', initDataUnsafe: { start_param: 'order_105' } } })
  })
  let registered = false
  await page.route('**/integrations/v1/auth/miniapp/session', route => {
    expect(route.request().postDataJSON()).toEqual({ provider: 'MAX', init_data: 'max-launch' })
    return route.fulfill({ json: registered
      ? { state: 'AUTHENTICATED', session: { access_token: tokenFor(backend.state.accounts[0]!), token_type: 'Bearer', expires_in: 900 } }
      : { state: 'ACCOUNT_REQUIRED', miniapp_ticket: 'ticket', expires_in: 300 } })
  })
  await page.route('**/integrations/v1/auth/miniapp/register', route => {
    registered = true
    return route.abort()
  })
  await page.goto('/#WebAppData=example')
  await page.getByRole('button', { name: 'Продолжить с MAX' }).click()
  await expect(page.getByRole('heading', { name: 'Заказ №105' })).toBeVisible()
})

test('MAX opens the bot and rechecks permission without replacing the current subscription', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [{ ...completedOrder(105), status: 'COOKING', completed_at: null }]
  await installBackend(page, backend)
  const data = 'query_id=test&user=%7B%22id%22%3A42%7D&start_param=order_105&hash=a%2Bb'
  await page.route('https://st.max.ru/js/max-web-app.js', route => route.fulfill({
    contentType: 'application/javascript',
    body: `window.WebApp = { initData: ${JSON.stringify(data)}, openMaxLink(url) { window.openedBot = url } }`,
  }))
  let ready = false
  let selected = 'TELEGRAM'
  let writes = 0
  await page.route('**/integrations/v1/**', route => {
    const req = route.request()
    if (req.url().endsWith('/session')) {
      expect(req.postDataJSON()).toEqual({ provider: 'MAX', init_data: data })
      return route.fulfill({ json: { state: 'AUTHENTICATED', session: { access_token: tokenFor(backend.state.accounts[0]!), token_type: 'Bearer', expires_in: 900 } } })
    }
    if (req.url().endsWith('/bot-channels')) return route.fulfill({ json: { channels: [
      { provider: 'MAX', enabled: true, linked: true, can_notify: ready },
      { provider: 'TELEGRAM', enabled: true, linked: true, can_notify: true },
    ] } })
    if (req.url().endsWith('/orders/105/subscription')) {
      if (req.method() === 'PUT') {
        expect(req.postDataJSON()).toEqual({ enabled: true, provider: 'MAX' })
        writes++
        selected = 'MAX'
      }
      return route.fulfill({ json: { enabled: true, provider: selected } })
    }
    return route.fulfill({ status: 404 })
  })
  await page.goto('/#WebAppData=' + encodeURIComponent(data))
  await expect(page).toHaveURL('/orders/105')
  await page.getByRole('button', { name: 'MAX', exact: true }).click()
  const chat = page.getByRole('link', { name: 'Открыть чат в MAX' })
  await expect(chat).toHaveAttribute('href', 'https://max.ru/shawarma_test_bot')
  await chat.click()
  expect(await page.evaluate(() => Reflect.get(window, 'openedBot'))).toBe('https://max.ru/shawarma_test_bot')
  ready = true
  await page.evaluate(() => window.dispatchEvent(new Event('focus')))
  await expect(page.getByText(/Чат доступен/)).toBeVisible()
  await expect(page.getByRole('button', { name: /Telegram/ })).toHaveAttribute('aria-pressed', 'true')
  expect(writes).toBe(0)
  await page.getByRole('button', { name: 'MAX', exact: true }).click()
  await expect(page.getByRole('button', { name: /MAX/ })).toHaveAttribute('aria-pressed', 'true')
  expect(writes).toBe(1)
})

test('MAX forwards raw WebAppData without Bridge and offers a fresh launch for an expired signature', async ({ page }) => {
  const data = 'user=%7B%22first_name%22%3A%22A%2BB%22%7D&start_param=orders&hash=expired'
  await page.route('https://st.max.ru/js/max-web-app.js', route => route.abort())
  await page.route('**/integrations/v1/auth/miniapp/session', route => {
    expect(route.request().postDataJSON()).toEqual({ provider: 'MAX', init_data: data })
    return route.fulfill({ status: 401, json: { code: 'AUTHENTICATION_FAILED' } })
  })
  await page.goto('/#WebAppData=' + encodeURIComponent(data))
  await expect(page.getByText(/Запуск устарел/)).toBeVisible()
  await expect(page.getByRole('link', { name: 'Открыть чат в MAX' })).toHaveAttribute('href', 'https://max.ru/shawarma_test_bot')
  expect(page.url()).not.toContain('WebAppData')
})

for (const origin of ['MAX', 'TELEGRAM'] as const) {
  const target = origin === 'MAX' ? 'TELEGRAM' : 'MAX'
  const name = target === 'MAX' ? 'MAX' : 'Telegram'
  test(`${origin} pairs with ${target} only after both windows show the same code`, async ({ page, context }) => {
    const backend = new FixtureBackend()
    const other = await context.newPage()
    const id = '49ecba99-004b-49ac-9ec7-bfca1f96dbbd'
    const token = 'A'.repeat(43)
    const link = `https://${target === 'MAX' ? 'max.ru' : 't.me'}/test_bot?startapp=link_${token}`
    let claimed = false
    let confirmed = false
    for (const [tab, messenger] of [[page, origin], [other, target]] as const) {
      await installBackend(tab, backend)
      await tab.addInitScript(({ messenger, payload }) => {
        const WebApp = { initData: 'signed-' + messenger, initDataUnsafe: { start_param: payload } }
        Object.assign(window, messenger === 'MAX' ? { WebApp } : { Telegram: { WebApp } })
      }, { messenger, payload: tab === page ? 'orders' : 'link_' + token })
      await tab.route('**/integrations/v1/**', route => {
        const req = route.request()
        const url = req.url()
        if (url.endsWith('/session')) {
          if (tab === other && !confirmed) return route.fulfill({ json: { state: 'ACCOUNT_REQUIRED', miniapp_ticket: 'ticket', expires_in: 300 } })
          return route.fulfill({ json: { state: 'AUTHENTICATED', session: { access_token: tokenFor(backend.state.accounts[0]!), token_type: 'Bearer', expires_in: 900 } } })
        }
        if (url.endsWith('/bot-channels')) return route.fulfill({ json: { channels: [{ provider: target, enabled: true, linked: confirmed, can_notify: false }] } })
        if (url.endsWith('/pairings')) {
          expect(req.postDataJSON()).toEqual({ provider: target })
          return route.fulfill({ status: 201, json: { pairing_id: id, launch_url: link } })
        }
        if (url.endsWith('/pairings/claim')) {
          expect(req.postDataJSON()).toEqual({ pairing_code: token, init_data: 'signed-' + target })
          claimed = true
          return route.fulfill({ json: { state: 'CLAIMED', comparison_code: '123456' } })
        }
        if (url.endsWith('/' + id)) return route.fulfill({ json: claimed ? { state: 'CLAIMED', comparison_code: '123456' } : { state: 'PENDING' } })
        if (url.endsWith('/' + id + '/confirm')) {
          expect(req.postDataJSON()).toEqual({ comparison_code: '123456' })
          confirmed = true
          return route.fulfill({ json: { state: 'CONFIRMED' } })
        }
        return route.fulfill({ status: 404 })
      })
    }
    await page.goto('/')
    await page.getByRole('link', { name: 'Подключить мессенджер' }).click()
    await page.getByRole('button', { name: 'Создать ссылку для ' + name }).click()
    await expect(page.getByRole('link', { name: 'Открыть ' + name })).toHaveAttribute('href', link)
    await other.goto('/')
    await other.getByRole('button', { name: 'Подключить ' + name }).click()
    await expect(other.getByText('123456')).toBeVisible()
    await expect(page.getByText('123456')).toBeVisible({ timeout: 10000 })
    expect(confirmed).toBe(false)
    await page.getByRole('button', { name: 'Коды совпадают, привязать' }).click()
    await expect(page).toHaveURL('/orders')
    await expect(page.getByRole('link', { name: 'Подключить мессенджер' })).toHaveCount(0)
    await other.getByRole('button', { name: 'Я подтвердил код в другом окне' }).click()
    await expect(other).toHaveURL('/orders')
    expect(confirmed).toBe(true)
  })
}

test('catalog loads published photos and preserves frames for missing place and dish photos', async ({ page }) => {
  const backend = new FixtureBackend()
  const published = '/api/v1/media/58c656af-778f-4c21-940b-fc5645f18e98'
  const missing = '/api/v1/media/9a6f93a0-2ec9-4d95-96ff-0997407629f9'
  const portrait = { url: published, width: 320, height: 640 }
  backend.places[0]!.photo = portrait
  backend.places[1]!.photo = { ...portrait, url: missing }
  const dishes = backend.menus.get(1)!
  dishes[0]!.photo = portrait
  dishes[1]!.photo = { url: missing, width: 152, height: 132 }
  await installBackend(page, backend)
  await page.route(`**${published}`, route => route.fulfill({
    contentType: 'image/svg+xml',
    body: '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="640"><rect width="320" height="640" fill="#ddd"/></svg>',
  }))
  await page.route(`**${missing}`, route => route.fulfill({ status: 404 }))

  async function expectPhotoToFillFrame(image: Locator) {
    await expect(image).toHaveCSS('object-fit', 'cover')
    await expect.poll(() => image.evaluate((img: HTMLImageElement) => {
      const frame = img.parentElement!.getBoundingClientRect()
      const bounds = img.getBoundingClientRect()
      return img.naturalHeight > 0 && bounds.width === frame.width && bounds.height === frame.height
    })).toBe(true)
  }

  await page.goto('/')
  const placeFrames = page.locator('.place-card__photo')
  const placeImage = placeFrames.first().locator('img')
  await expect(placeImage).toHaveAttribute('src', new RegExp(`${published}$`))
  await expectPhotoToFillFrame(placeImage)
  await placeFrames.nth(1).scrollIntoViewIfNeeded()
  await expect(placeFrames.nth(1).locator('svg')).toBeVisible()
  const cover = (await placeFrames.first().boundingBox())!
  const missingCover = (await placeFrames.nth(1).boundingBox())!
  expect(missingCover.width).toBeCloseTo(cover.width, 0)
  expect(missingCover.height).toBeCloseTo(cover.height, 0)
  expect(cover.width / cover.height).toBeCloseTo(2, 1)
  await page.goto('/places/1')
  await expect(page.locator('.place-intro img')).toHaveAttribute('src', new RegExp(`${published}$`))
  await expectPhotoToFillFrame(page.locator('.place-intro img'))
  const menuImages = page.locator('.menu-card__art img')
  await expect(menuImages.first()).toHaveAttribute('src', new RegExp(`${published}$`))
  await expectPhotoToFillFrame(menuImages.first())
  await menuImages.nth(1).scrollIntoViewIfNeeded()
  await expect(menuImages.nth(1)).toHaveAttribute('src', '/images/menu/shawarma.svg')
  const frames = page.locator('.menu-card__art')
  const publishedFrame = (await frames.first().boundingBox())!
  const fallbackFrame = (await frames.nth(1).boundingBox())!
  expect(fallbackFrame.width).toBeCloseTo(publishedFrame.width, 0)
  expect(fallbackFrame.height).toBeCloseTo(publishedFrame.height, 0)
  await page.goto('/places/1/items/12')
  const dishImage = page.locator('.item-overview__art img')
  await expect(dishImage).toHaveAttribute('alt', '')
  await expectPhotoToFillFrame(dishImage)
})

const yandexTiles = 'https://tiles.api-maps.yandex.ru/v1/tiles/**'
const osmTiles = 'https://tile.openstreetmap.org/**'
const testTile = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aF8sAAAAASUVORK5CYII=', 'base64')

test('places map switches layers and restores the selected point and viewport after visiting its menu', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.places[1]!.coordinates = { latitude: 54.735162, longitude: 55.958481 }
  await installBackend(page, backend)
  let tileRequests = 0
  for (const tiles of [yandexTiles, osmTiles]) {
    await page.route(tiles, route => {
      tileRequests += 1
      return route.fulfill({ contentType: 'image/png', body: testTile })
    })
  }
  await page.goto('/')
  const mapLink = page.getByRole('link', { name: 'Карта точек' })
  await expect(mapLink).toBeVisible()
  expect(tileRequests).toBe(0)
  await mapLink.click()
  await expect(page).toHaveURL('/?view=map')
  const map = page.getByRole('region', { name: 'Метки точек самовывоза' })
  const parkPin = map.getByRole('button', { name: 'Шаурма у Парка' })
  await expect(map.getByRole('button', { name: /Шаурма/ })).toHaveCount(2)
  await expect(page.getByRole('button', { name: 'Яндекс Карты' })).toHaveAttribute('aria-pressed', 'true')

  await parkPin.press('Enter')
  await expect(parkPin).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('button', { name: 'Приблизить' }).click()
  const viewport = await page.evaluate(() => window.history.state.placeMap.viewport)
  await page.getByRole('button', { name: 'OpenStreetMap' }).click()
  await expect(page.getByRole('button', { name: 'OpenStreetMap' })).toHaveAttribute('aria-pressed', 'true')
  await expect(parkPin).toHaveAttribute('aria-pressed', 'true')
  expect(await page.evaluate(() => window.history.state.placeMap.viewport)).toEqual(viewport)

  await page.getByRole('link', { name: 'Посмотреть меню' }).click()
  await expect(page).toHaveURL('/places/2')
  await page.goBack()
  await expect(parkPin).toHaveAttribute('aria-pressed', 'true')
  expect(await page.evaluate(() => window.history.state.placeMap.viewport)).toEqual(viewport)
  await page.reload()
  await expect(page.getByRole('button', { name: 'OpenStreetMap' })).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('button', { name: 'К списку' }).click()
  await expect(mapLink).toBeFocused()
})

test('zoom buttons keep the selected pin anchored on both map layers', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.places[1]!.coordinates = { latitude: 54.735162, longitude: 55.958481 }
  await installBackend(page, backend)
  for (const tiles of [yandexTiles, osmTiles]) {
    await page.route(tiles, route => route.fulfill({ contentType: 'image/png', body: testTile }))
  }
  await page.goto('/?view=map')
  const map = page.getByRole('region', { name: 'Метки точек самовывоза' })
  const pin = map.getByRole('button', { name: 'Шаурма у Парка' })
  const pinTip = () => pin.evaluate(marker => {
    const mapBounds = marker.closest('.leaflet-container')!.getBoundingClientRect()
    const bounds = marker.querySelector('.place-pin__dot')!.getBoundingClientRect()
    return { x: bounds.left + bounds.width / 2 - mapBounds.left, y: bounds.bottom - mapBounds.top }
  })

  const unselectedTip = await pinTip()
  await pin.press('Enter')
  await expect(pin).toHaveAttribute('aria-pressed', 'true')
  expect(Math.abs((await pinTip()).y - unselectedTip.y)).toBeLessThan(3)

  for (const provider of ['Яндекс Карты', 'OpenStreetMap', 'Яндекс Карты']) {
    await page.getByRole('button', { name: provider, exact: true }).click()
    await page.getByRole('button', { name: 'Показать все точки' }).click()
    const startZoom = await page.evaluate(() => window.history.state.placeMap.viewport.zoom)
    const startTip = await pinTip()
    const zoomIn = page.getByRole('button', { name: 'Приблизить', exact: true })
    await zoomIn.dblclick()
    await expect.poll(() => page.evaluate(() => window.history.state.placeMap.viewport.zoom)).toBe(startZoom + 2)
    const zoomedTip = await pinTip()
    expect(Math.abs(zoomedTip.x - startTip.x)).toBeLessThan(3)
    expect(Math.abs(zoomedTip.y - startTip.y)).toBeLessThan(3)
    await expect(zoomIn).toBeEnabled()
    await page.getByRole('button', { name: 'Отдалить', exact: true }).click()
    await expect.poll(() => page.evaluate(() => window.history.state.placeMap.viewport.zoom)).toBe(startZoom + 1)
  }
})

test('places map falls back after a Yandex error and can retry OpenStreetMap', async ({ page }) => {
  await installBackend(page, new FixtureBackend())
  let osmAvailable = false
  await page.route(yandexTiles, route => route.fulfill({ status: 403 }))
  await page.route(osmTiles, route => osmAvailable
    ? route.fulfill({ contentType: 'image/png', body: testTile })
    : route.fulfill({ status: 503 }))
  await page.goto('/?view=map')
  await expect(page.getByText('Яндекс Карты недоступны. Показываем OpenStreetMap.')).toBeVisible()
  const retry = page.getByRole('button', { name: 'Повторить загрузку' })
  await expect(retry).toBeVisible()
  await expect(page.getByRole('region', { name: 'Все точки' }).getByRole('button')).toHaveCount(2)
  expect(await page.evaluate(() => localStorage.getItem('shawarma-client:map-provider'))).toBeNull()
  osmAvailable = true
  await retry.click()
  await expect(page.locator('.leaflet-tile-loaded').first()).toBeVisible()
  await expect(retry).toBeHidden()
})

test('places map ignores late Yandex tiles after switching to OpenStreetMap', async ({ page }) => {
  await installBackend(page, new FixtureBackend())
  let releaseTiles!: () => void
  const delayed = new Promise<void>(resolve => { releaseTiles = resolve })
  let finishedTile!: () => void
  const finished = new Promise<void>(resolve => { finishedTile = resolve })
  await page.route(yandexTiles, async route => {
    await delayed
    await route.fulfill({ contentType: 'image/png', body: testTile }).catch(() => undefined)
    finishedTile()
  })
  await page.route(osmTiles, route => route.fulfill({ contentType: 'image/png', body: testTile }))
  try {
    await page.goto('/?view=map', { waitUntil: 'domcontentloaded' })
    await expect(page.getByText('Яндекс Карты недоступны. Показываем OpenStreetMap.')).toBeVisible({ timeout: 15_000 })
    await expect(page.locator('.leaflet-tile-loaded').first()).toBeVisible()
    releaseTiles()
    await finished
    await expect(page.getByRole('button', { name: 'OpenStreetMap' })).toHaveAttribute('aria-pressed', 'true')
    await expect(page.getByRole('link', { name: 'OpenStreetMap contributors' })).toBeVisible()
  } finally { releaseTiles() }
})

test('a point without coordinates can be selected with the keyboard even if there are no map markers', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.places[1]!.status = 'CLOSED'
  await installBackend(page, backend)
  await page.route(yandexTiles, route => route.fulfill({ contentType: 'image/png', body: testTile }))
  await page.goto('/?view=map')
  await expect(page.getByRole('region', { name: 'Метки точек самовывоза' }).getByRole('button', { name: /Шаурма/ })).toHaveCount(1)
  backend.places[0]!.coordinates = null
  await page.reload()
  await expect(page.getByText('Точки пока не отмечены на карте.', { exact: false })).toBeVisible()
  const park = page.getByRole('button', { name: /Шаурма у Парка.*На карте пока не отмечена/ })
  await park.press('Space')
  const selected = page.getByRole('region', { name: 'Шаурма у Парка' })
  await expect(selected.getByRole('heading')).toBeFocused()
  await expect(selected.getByText('Закрыто')).toBeVisible()
  await selected.getByRole('link', { name: 'Посмотреть меню' }).click()
  await expect(page).toHaveURL('/places/2')
})

test('menu shows an add refusal beside the dish and keeps keyboard focus', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await page.goto('/login?returnTo=/places/1')
  await login(page)
  const lemonade = page.getByRole('article').filter({ has: page.getByRole('heading', { name: 'Лимонад' }) })
  const add = lemonade.getByRole('button', { name: 'Добавить Лимонад' })
  await add.focus()
  backend.menus.get(1)!.find(item => item.name === 'Лимонад')!.is_available = false
  await add.press('Enter')
  await expect(lemonade.getByRole('alert')).toHaveText('Блюдо или выбранная опция сейчас недоступны')
  await expect(add).toBeFocused()
  expect(backend.state.carts[7]).toBeUndefined()
})

test('only a missed pickup explains the no-show restriction', { tag: '@desktop-only' }, async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [
    { ...completedOrder(105), status: 'CANCELLED', completed_at: null, ready_at: '2026-11-18T12:10:00Z', cancelled_at: '2026-11-18T12:45:00Z', cancellation_reason: 'CLIENT_NO_SHOW' },
    { ...completedOrder(106), status: 'CANCELLED', completed_at: null, cancelled_at: '2026-11-18T12:05:00Z', cancellation_reason: 'OUT_OF_STOCK' },
  ]
  await installBackend(page, backend)
  await page.goto('/orders/105')
  await login(page)
  const hint = page.getByText(/После двух неявок за 30 дней.*72 часа/)
  await expect(hint).toBeVisible()
  await expect(hint).toContainText('в одной точке были готовы в один день по времени Уфы')
  await page.goto('/orders/106')
  await expect(page.getByText('Нужные ингредиенты закончились')).toBeVisible()
  await expect(hint).toHaveCount(0)
})

test('cart limits are available on hover and keyboard focus without moving checkout', { tag: '@desktop-only' }, async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await addClassic(page)
  const info = page.getByRole('button', { name: 'Лимиты заказа' })
  const hint = page.getByRole('tooltip')
  const promo = page.getByLabel('Промокод', { exact: true })
  const promoPosition = () => promo.evaluate(input => input.getBoundingClientRect().top + window.scrollY)
  const initialPosition = await promoPosition()
  await expect(hint).toBeHidden()
  await info.hover()
  await expect(hint).toBeVisible()
  await expect(hint).toHaveText(/24\s+часа.*30\s+товаров.*до скидок.*1\s+заказ до 4\s+000\s+₽.*до 2\s+заказов.*35\s+000\s+₽/)
  expect(await promoPosition()).toBe(initialPosition)
  await hint.hover()
  await expect(hint).toBeVisible()
  await page.getByRole('heading', { name: 'Итог заказа' }).hover()
  await expect(hint).toBeHidden()
  await promo.focus()
  await page.keyboard.press('Shift+Tab')
  await expect(info).toBeFocused()
  await expect(hint).toBeVisible()
  await page.keyboard.press('Escape')
  await expect(hint).toBeHidden()
  await expect(info).toBeFocused()
})

test.describe('touch cart limits', { tag: '@mobile-only' }, () => {
  test.use({ hasTouch: true, viewport: { width: 320, height: 760 } })
  test('tap toggles the hint and tapping elsewhere closes it', async ({ page }) => {
    const backend = new FixtureBackend()
    await installBackend(page, backend)
    await addClassic(page)
    const info = page.getByRole('button', { name: 'Лимиты заказа' })
    const hint = page.getByRole('tooltip')
    await info.tap()
    await expect(hint).toBeVisible()
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
    await info.tap()
    await expect(hint).toBeHidden()
    await info.tap()
    await expect(hint).toBeVisible()
    await page.getByRole('heading', { name: 'Итог заказа' }).tap()
    await expect(hint).toBeHidden()
    await expect(page.getByRole('button', { name: /Заказать ·/ })).toBeEnabled()
  })
})

test('promo validation leaves the cart intact and a full discount reaches checkout', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.promoDiscounts.set('FREE100', 100)
  await installBackend(page, backend)
  await addClassic(page)
  await page.setViewportSize({ width: 320, height: 800 })
  const input = page.getByLabel('Промокод', { exact: true })
  const apply = page.getByRole('button', { name: 'Применить', exact: true })
  const orderButton = page.getByRole('button', { name: /Заказать ·/ })
  await input.fill('Неверно')
  await apply.click()
  await expect(input).toHaveAttribute('aria-invalid', 'true')
  await input.fill('unknown')
  await apply.click()
  await expect(page.getByText('Промокод не подходит к этому заказу или больше не действует')).toBeVisible()
  await expect(orderButton).toBeDisabled()

  await input.fill('  free100  ')
  await input.press('Enter')
  await expect(input).toHaveValue('FREE100')
  await expect(orderButton).toHaveText(/0\s*₽/)
  await page.getByRole('button', { name: /Увеличить количество/ }).click()
  await expect(page.getByText('Корзина обновилась. Примените промокод ещё раз')).toBeVisible()
  await expect(orderButton).toBeDisabled()
  await apply.click()
  await expect(orderButton).toBeEnabled()
  await expect(page.getByText('К оплате 0 ₽. Заказ выдадут без оплаты')).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  expect(backend.state.carts[7]?.items[0]?.quantity).toBe(2)
  expect(backend.createCount).toBe(0)

  await orderButton.click()
  await expect(page).toHaveURL('/orders/105')
  await expect(page.getByText('Самовывоз. Без оплаты.')).toBeVisible()
  await expect(page.getByText('Скидка по промокоду')).toBeVisible()
  await page.reload()
  await expect(page.getByText('Самовывоз. Без оплаты.')).toBeVisible()
  expect(backend.state.orders[7]?.[0]).toMatchObject({ subtotal_amount: 540, discount_amount: 540, total_amount: 0 })
  expect(backend.createCount).toBe(1)
})

test('order limit keeps cart editable and allows a new attempt', { tag: '@desktop-only' }, async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await addClassic(page)
  const orderButton = page.getByRole('button', { name: /Заказать ·/ })
  const message = 'Следующий заказ можно оформить через 1 сек.'
  await page.route('**/api/v1/orders', route => route.fulfill({
    status: 409, json: { status: 409, code: 'ORDER_COOLDOWN_ACTIVE', message },
  }), { times: 1 })
  await orderButton.click()
  await expect(page.getByText(message, { exact: true })).toBeVisible()
  await expect(page.getByText('Проверяем, оформился ли заказ')).toHaveCount(0)
  await expect(orderButton).toBeEnabled()
  expect(backend.state.carts[7]?.items).toHaveLength(1)
  await orderButton.click()
  await expect(page).toHaveURL('/orders/105')
  expect(backend.createCount).toBe(1)
})

for (const scenario of [
  {
    code: 'ORDER_VALUE_LIMIT_EXCEEDED', quantity: 16, reductions: 2, correctedTotal: /3\s*780\s*₽/,
    message: 'Лимит на активные заказы за последние 24 часа до скидок — 4000.00 ₽. В этом заказе доступно 4000.00 ₽.',
  },
  {
    code: 'ORDER_QUANTITY_LIMIT_EXCEEDED', quantity: 31, reductions: 1, correctedTotal: /8\s*100\s*₽/,
    message: 'Лимит на активные заказы за последние 24 часа — 30 шт. В этом заказе доступно 30 шт.',
  },
]) {
  test('order limit clears after editing the cart without reload for ' + scenario.code, { tag: '@desktop-only' }, async ({ page }) => {
    const backend = new FixtureBackend()
    if (scenario.quantity > 30) backend.state.orders[7] = [completedOrder(104)]
    await installBackend(page, backend)
    await addClassic(page)
    backend.state.carts[7]!.items[0]!.quantity = scenario.quantity
    await page.reload()
    const orderButton = page.getByRole('button', { name: /Заказать ·/ })
    await page.route('**/api/v1/orders', route => route.fulfill({
      status: 409, json: { status: 409, code: scenario.code, message: scenario.message },
    }), { times: 1 })
    await orderButton.click()
    const warning = page.getByText(scenario.message, { exact: true })
    await expect(warning).toBeVisible()
    const decrease = page.getByRole('button', { name: /Уменьшить количество/ })
    for (let i = 0; i < scenario.reductions; i++) await decrease.click()
    await expect(orderButton).toHaveText(scenario.correctedTotal)
    await expect(warning).toHaveCount(0)
    await orderButton.click()
    await expect(page).toHaveURL('/orders/105')
    expect(backend.createCount).toBe(1)
  })
}

test('order limit allows reducing a 4320 ₽ cart after a refusal and reload', { tag: '@desktop-only' }, async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await addClassic(page)
  backend.state.carts[7]!.items[0]!.quantity = 16
  await page.reload()
  const orderButton = page.getByRole('button', { name: /Заказать ·/ })
  await expect(orderButton).toHaveText(/4\s*320\s*₽/)
  const message = 'Лимит на активные заказы за последние 24 часа до скидок — 4000.00 ₽. В этом заказе доступно 4000.00 ₽.'
  await page.route('**/api/v1/orders', route => route.fulfill({
    status: 409, json: { status: 409, code: 'ORDER_VALUE_LIMIT_EXCEEDED', message },
  }), { times: 1 })
  await orderButton.click()
  await expect(page.getByText(message, { exact: true })).toBeVisible()
  const decrease = page.getByRole('button', { name: /Уменьшить количество/ })
  await decrease.click()
  await expect(orderButton).toHaveText(/4\s*050\s*₽/)
  await page.reload()
  await decrease.click()
  await expect(orderButton).toHaveText(/3\s*780\s*₽/)
  await orderButton.click()
  await expect(page).toHaveURL('/orders/105')
  expect(backend.state.orders[7]?.[0]?.subtotal_amount).toBe(3780)
  expect(backend.createCount).toBe(1)
})

test('changed promo price and final promo refusal require the customer to confirm again', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await addClassic(page)
  const input = page.getByLabel('Промокод', { exact: true })
  const apply = page.getByRole('button', { name: 'Применить', exact: true })
  const orderButton = page.getByRole('button', { name: /Заказать ·/ })
  await input.fill('SHAWARMA10')
  await apply.click()
  await expect(orderButton).toHaveText(/243\s*₽/)
  backend.promoDiscounts.set('SHAWARMA10', 20)
  await orderButton.click()
  await expect(page.getByText('Сумма со скидкой изменилась. Примените промокод ещё раз')).toBeVisible()
  await expect(orderButton).toBeDisabled()
  expect(backend.createCount).toBe(0)
  await apply.click()
  await expect(orderButton).toHaveText(/216\s*₽/)

  await page.route('**/api/v1/orders', async route => {
    expect(route.request().postDataJSON()).toEqual({ promo_code: 'SHAWARMA10' })
    backend.promoDiscounts.delete('SHAWARMA10')
    await route.fallback()
  }, { times: 1 })
  await orderButton.click()
  await expect(page.getByText('Промокод не подходит к этому заказу или больше не действует')).toBeVisible()
  await expect(page.getByText('Проверяем, оформился ли заказ')).toHaveCount(0)
  await expect(orderButton).toBeDisabled()
  expect(backend.state.carts[7]?.items).toHaveLength(1)
  await page.getByRole('button', { name: 'Убрать промокод' }).click()
  await expect(orderButton).toHaveText(/270\s*₽/)
  await orderButton.click()
  await expect(page).toHaveURL('/orders/105')
  expect(backend.state.orders[7]?.[0]?.total_amount).toBe(270)
})

test('guest selection survives login; explicit add creates one order; kitchen status is readable', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend)
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  await page.goto('/places/1')
  await page.getByRole('heading', { name: 'Шаурма у Вуза', exact: true }).waitFor()
  await page.evaluate(() => document.fonts.ready)
  await page.screenshot({ path: test.info().outputPath('menu.png'), fullPage: true })
  await page.goto('/places/1/items/12')
  await page.getByLabel('Халапеньо').check()
  await page.getByRole('button', { name: /Увеличить количество/ }).click()
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await login(page)
  await expect(page.getByLabel('Халапеньо')).toBeChecked()
  expect(backend.state.carts[7]).toBeUndefined()
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  expect(backend.state.carts[7]!.items[0]!.quantity).toBe(2)
  await page.goto('/cart')
  await page.getByRole('button', { name: /Заказать ·/ }).waitFor()
  await page.screenshot({ path: test.info().outputPath('cart.png'), fullPage: true })
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page).toHaveURL('/orders/105')
  await expect(page.getByRole('heading', { name: 'Заказ принят', exact: true })).toBeVisible()
  const order = backend.state.orders[7]![0]!
  order.status = 'READY'; order.ready_at = new Date().toISOString()
  await page.getByRole('button', { name: 'Обновить состояние заказа' }).click()
  await expect(page.getByRole('heading', { name: 'Можно забирать', exact: true })).toBeVisible()
  await expect(page.getByText('К оплате на кассе', { exact: true })).toBeVisible()
  await expect(page.getByText('Уфа, ул. Заки Валиди, 32', { exact: true })).toBeVisible()
  await page.screenshot({ path: test.info().outputPath('ready.png'), fullPage: true })
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Можно забирать', exact: true })).toBeVisible()
  await page.goto('/orders')
  await expect(page.getByRole('heading', { name: 'Заказ №105', exact: true })).toHaveCount(1)
  expect(backend.createCount).toBe(1)
})

test('completed order history loads more and saves a review from the order detail', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = Array.from({ length: 21 }, (_, index) => completedOrder(125 - index))
  await installBackend(page, backend)
  await page.goto('/orders')
  await login(page)
  await expect(page).toHaveURL('/orders')
  await page.setViewportSize({ width: 320, height: 800 })
  const reviewLink = page.getByRole('link', { name: 'Оставить отзыв о заказе №105', exact: true })
  await expect(reviewLink).toHaveCount(0)
  await page.getByRole('button', { name: 'Показать ещё', exact: true }).click()
  await expect(reviewLink).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  await reviewLink.click()
  await expect(page).toHaveURL('/orders/105#review')
  await expect(page.getByRole('heading', { name: 'Как вам заказ?' })).toBeFocused()
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  await expect(page.getByRole('radio', { name: '1 из 5' })).toBeFocused()
  await page.getByRole('radio', { name: '5 из 5' }).press('Space')
  const comment = page.getByRole('textbox', { name: /Комментарий/ })
  await comment.fill('🍋'.repeat(501))
  await expect(comment).toHaveAttribute('aria-invalid', 'true')
  await comment.fill('Заказ выдали быстро. Спасибо!')
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  const saved = page.getByRole('region', { name: 'Ваш отзыв' })
  await expect(saved.getByText('5 из 5')).toBeVisible()
  await expect(saved.getByText('Заказ выдали быстро. Спасибо!')).toBeVisible()
  await page.reload()
  await expect(saved.getByText('Заказ выдали быстро. Спасибо!')).toBeVisible()
  await expect(page.getByRole('button', { name: 'Отправить отзыв' })).toHaveCount(0)
  await page.getByRole('link', { name: 'Все заказы' }).click()
  await page.getByRole('button', { name: 'Показать ещё', exact: true }).click()
  await expect(page.getByRole('link', { name: 'Посмотреть отзыв о заказе №105, оценка 5 из 5' })).toBeVisible()
})

test('an older completed order can be added to the cart from history and repeated from its details', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105), completedOrder(103)]
  await installBackend(page, backend)
  let detailReads = 0
  let detailsUnavailable = true
  await page.route('**/api/v1/orders/103', route => {
    detailReads++
    if (detailsUnavailable) return route.fulfill({ status: 503, json: { code: 'INTERNAL_ERROR', status: 503 } })
    return route.fallback()
  })

  await page.goto('/orders')
  await login(page)
  await page.setViewportSize({ width: 320, height: 800 })
  const addFromHistory = page.getByRole('button', { name: 'Добавить в корзину заказ №103', exact: true })
  await expect(addFromHistory).toBeEnabled()
  expect(detailReads).toBe(0)
  await addFromHistory.click()
  await expect(page.getByText(/Не удалось загрузить состав заказа/)).toBeVisible()
  expect(backend.state.carts[7]).toBeUndefined()

  detailsUnavailable = false
  await addFromHistory.click()
  await expect(page.getByText('Добавлено позиций: 1.', { exact: true })).toBeVisible()
  expect(detailReads).toBe(2)
  expect(backend.state.carts[7]?.items[0]?.quantity).toBe(1)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)

  await page.getByRole('link', { name: 'Открыть заказ №103', exact: true }).click()
  const repeatOrder = page.getByRole('button', { name: 'Повторить заказ №103', exact: true })
  await expect(repeatOrder).toHaveClass(/button--primary/)
  await expect(page.getByRole('link', { name: 'Выбрать еду', exact: true })).toHaveCount(0)
  await repeatOrder.click()
  await expect(page.getByText('Добавлено позиций: 1.', { exact: true })).toBeVisible()
  expect(backend.state.carts[7]?.items[0]?.quantity).toBe(2)
})

test('a lost review response is recovered from the server without repeating the write', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105)]
  await installBackend(page, backend)
  let attempts = 0
  await page.route('**/api/v1/orders/105/review', async route => {
    attempts++
    const request = route.request()
    const response = await backend.handle(new Request(request.url(), { method: request.method(), headers: request.headers(), body: request.postData() }))
    expect(response.status).toBe(201)
    await route.abort('connectionreset')
  })
  await page.goto('/orders/105#review')
  await login(page)
  await expect(page).toHaveURL('/orders/105#review')
  await page.getByRole('radio', { name: '4 из 5' }).press('Space')
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  await expect(page.getByRole('region', { name: 'Ваш отзыв' }).getByText('4 из 5')).toBeVisible()
  expect(attempts).toBe(1)
  expect(backend.state.orders[7]?.[0]?.review).toMatchObject({ rating: 4, comment: null })
})

test('reviews of a place require login and load the next page after a read failure', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[8] = Array.from({ length: 21 }, (_, index) => ({
    ...completedOrder(130 - index),
    review: {
      rating: index === 0 ? 3 : 5,
      comment: index === 0 ? null : `Отзыв покупателя ${index}`,
      created_at: new Date(Date.UTC(2026, 10, 18, 12, 30 - index)).toISOString(),
    },
  }))
  await installBackend(page, backend)
  const cursors: (string | null)[] = []
  let nextPageUnavailable = true
  await page.route(/\/api\/v1\/places\/1\/reviews(?:\?|$)/, route => {
    expect(route.request().headers().authorization).toMatch(/^Bearer /)
    const cursor = new URL(route.request().url()).searchParams.get('cursor')
    cursors.push(cursor)
    if (cursor && nextPageUnavailable) return route.fulfill({ status: 503, json: { code: 'INTERNAL_ERROR', status: 503 } })
    return route.fallback()
  })

  await page.goto('/places/1?category=DRINKS')
  await page.getByRole('link', { name: 'Отзывы', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Войдите, чтобы посмотреть отзывы' })).toBeVisible()
  expect(cursors).toEqual([])
  await login(page)
  await expect(page).toHaveURL('/places/1/reviews?category=DRINKS')
  await page.setViewportSize({ width: 320, height: 800 })
  await expect(page.getByRole('heading', { name: 'Отзывы о точке' })).toBeVisible()
  await expect(page.getByText('3 из 5', { exact: true })).toBeVisible()
  await expect(page.getByText('Отзыв покупателя 20', { exact: true })).toHaveCount(0)
  await page.getByRole('button', { name: 'Показать ещё', exact: true }).click()
  await expect(page.getByText('Отзыв покупателя 1', { exact: true })).toBeVisible()
  const retry = page.getByRole('button', { name: 'Повторить загрузку', exact: true })
  await expect(retry).toBeVisible()
  nextPageUnavailable = false
  await retry.click()
  await expect(page.getByText('Отзыв покупателя 20', { exact: true })).toBeVisible()
  expect(cursors[0]).toBeNull()
  expect(new Set(cursors.slice(1)).size).toBe(1)
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  await page.getByRole('link', { name: 'К меню', exact: true }).click()
  await expect(page).toHaveURL('/places/1?category=DRINKS')

  await page.goto('/places/2/reviews')
  await expect(page.getByRole('heading', { name: 'У этой точки пока нет отзывов' })).toBeVisible()
  await page.goto('/places/999/reviews')
  await expect(page.getByRole('heading', { name: 'Точка не найдена' })).toBeVisible()
})

test('a saved order review refreshes the cached reviews of its place', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.state.orders[7] = [completedOrder(105)]
  await installBackend(page, backend)
  await page.goto('/places/1/reviews')
  await login(page)
  await expect(page.getByRole('heading', { name: 'У этой точки пока нет отзывов' })).toBeVisible()
  await page.getByRole('link', { name: 'Заказы', exact: true }).click()
  await page.getByRole('link', { name: 'Оставить отзыв о заказе №105', exact: true }).click()
  await page.getByRole('radio', { name: '5 из 5' }).check()
  await page.getByRole('textbox', { name: /Комментарий/ }).fill('Сытно и свежо')
  await page.getByRole('button', { name: 'Отправить отзыв' }).click()
  await expect(page.getByRole('heading', { name: 'Ваш отзыв' })).toBeVisible()
  await page.getByRole('link', { name: 'Все отзывы о точке', exact: true }).click()
  await expect(page).toHaveURL('/places/1/reviews')
  await expect(page.getByText('Сытно и свежо', { exact: true })).toBeVisible()
})

test('saved places keep their server order and can be removed with the keyboard', async ({ page }) => {
  const backend = new FixtureBackend()
  backend.places[1]!.status = 'CLOSED'
  await installBackend(page, backend)
  await page.goto('/places/2?category=DRINKS')
  await page.getByRole('link', { name: 'Войти, чтобы сохранить «Шаурма у Парка»' }).click()
  await expect(page.getByRole('heading', { name: 'Войдите для доступа к избранному' })).toBeVisible()
  await login(page)
  await expect(page).toHaveURL('/places/2?category=DRINKS')
  expect(backend.state.favorites[7]).toBeUndefined()
  const park = page.getByRole('button', { name: 'Избранное для точки «Шаурма у Парка»' })
  const university = page.getByRole('button', { name: 'Избранное для точки «Шаурма у Вуза»' })
  await park.click()
  await expect(park).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('link', { name: 'Все точки', exact: true }).click()
  await university.click()
  await expect(university).toHaveAttribute('aria-pressed', 'true')
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await page.setViewportSize({ width: 320, height: 800 })
  await page.reload()
  await expect(page.getByRole('heading', { level: 2 })).toHaveText(['Шаурма у Вуза', 'Шаурма у Парка'])
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320)
  await expect(page.getByRole('article').nth(1).getByText('Закрыто')).toBeVisible()
  await expect(park).toHaveAttribute('aria-pressed', 'true')
  await university.press('Enter')
  await expect(university).toHaveCount(0)
  await expect(park).toBeFocused()
  await park.press('Enter')
  await expect(page.getByRole('heading', { name: 'В избранном пока пусто' })).toBeVisible()
  await expect(page.getByRole('heading', { level: 1 })).toBeFocused()
})

test('favorites recover after failed responses and stay private when changing accounts', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  let readsFail = true
  await page.route('**/api/v1/favorites', route => readsFail
    ? route.fulfill({ status: 503, json: { code: 'INTERNAL_ERROR', status: 503, message: 'Unavailable' } })
    : route.fallback())
  let additions = 0
  await page.route('**/api/v1/favorites/1', async route => {
    const request = route.request()
    if (request.method() !== 'PUT') return route.fallback()
    additions += 1
    if (additions > 1) {
      const response = await backend.handle(new Request(request.url(), { method: 'PUT', headers: request.headers() }))
      expect(response.status).toBe(204)
    }
    await route.abort('connectionreset')
  })

  await page.goto('/favorites')
  await page.getByRole('link', { name: 'Вернуться к выбору' }).click()
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await login(page)
  await expect(page.getByRole('heading', { name: 'Не удалось загрузить избранное' })).toBeVisible()
  readsFail = false
  await page.getByRole('button', { name: 'Попробовать ещё раз' }).click()
  await page.getByRole('link', { name: 'Выбрать точку', exact: true }).click()
  const university = page.getByRole('button', { name: 'Избранное для точки «Шаурма у Вуза»' })
  await university.click()
  const unconfirmed = page.getByRole('alert').filter({ hasText: 'Не удалось подтвердить изменение избранного' })
  await expect(unconfirmed).toBeVisible()
  await expect(university).toHaveAttribute('aria-pressed', 'false')
  expect(additions).toBe(1)
  await university.click()
  await expect(university).toHaveAttribute('aria-pressed', 'true')
  await expect(unconfirmed).toHaveCount(0)
  expect(additions).toBe(2)
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Шаурма у Вуза' })).toBeVisible()

  await page.getByLabel('Меню аккаунта').click()
  await page.getByRole('button', { name: 'Выйти' }).click()
  await page.getByRole('link', { name: 'Избранное', exact: true }).click()
  await page.getByRole('link', { name: 'Создать аккаунт' }).click()
  await page.getByLabel('Имя', { exact: true }).fill('Мария')
  await page.getByLabel('Телефон', { exact: true }).fill('+79000000002')
  await page.getByLabel('Пароль', { exact: true }).fill(demoPassword)
  await page.getByRole('button', { name: 'Создать аккаунт' }).click()
  await expect(page.getByRole('heading', { name: 'В избранном пока пусто' })).toBeVisible()
  expect(backend.state.favorites[7]).toEqual([1])
})

for (const status of [404, 500]) {
  test(`committed order with POST ${status} remains unknown after reload`, async ({ page }) => {
    const backend = new FixtureBackend(); backend.postCommitStatus = status; await installBackend(page, backend)
    await addClassic(page)
    await page.getByRole('button', { name: /Заказать ·/ }).click()
    await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
    expect(backend.state.orders[7]).toHaveLength(1)
    await page.reload()
    await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
    await page.getByRole('button', { name: 'Проверить', exact: true }).click()
    await expect(page.getByRole('link', { name: 'Заказ №105', exact: true })).toBeVisible()
    await expect(page.getByRole('button', { name: /Заказать ·/ })).toHaveCount(0)
    expect(backend.createCount).toBe(1)
  })
}

test('changed dishes at the same amount require fresh confirmation', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  backend.menus.get(1)!.find(item => item.id === 13)!.base_price = 270
  backend.state.carts[7]!.items[0]!.menu_item_id = 13
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('alert').filter({ hasText: 'Состав или цены обновились' })).toBeVisible()
  expect(backend.createCount).toBe(0)
  await expect(page.getByRole('heading', { name: 'Шаурма сырная' })).toBeVisible()
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page).toHaveURL('/orders/105')
  expect(backend.createCount).toBe(1)
})

test('storage write failure prevents checkout without losing the cart', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.evaluate(() => {
    const original = Storage.prototype.setItem
    Storage.prototype.setItem = function (key, value) { if (key.endsWith(':checkout')) throw new DOMException('Blocked', 'QuotaExceededError'); return original.call(this, key, value) }
  })
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('alert').filter({ hasText: 'Не удалось сохранить состояние оформления' })).toBeVisible()
  expect(backend.createCount).toBe(0)
  await expect(page.getByRole('button', { name: /Удалить Шаурма классическая/ })).toBeEnabled()
})

test('different point replacement requires a dialog and preserves cancellation', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.goto('/places/2/items/112')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  const dialog = page.getByRole('dialog', { name: 'Начать корзину в другой точке?' })
  await expect(dialog).toBeVisible()
  await expect(dialog.getByRole('button', { name: 'Оставить корзину', exact: true })).toBeFocused()
  await page.keyboard.press('Escape')
  expect(backend.state.carts[7]!.place_id).toBe(1)
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await dialog.getByRole('button', { name: 'Заменить корзину' }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  expect(backend.state.carts[7]!.place_id).toBe(2)
})

test('unavailable cart has no partial or zero total and supports removal', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  backend.menus.get(1)!.find(item => item.id === 12)!.is_available = false
  await page.reload()
  await expect(page.getByText('Полная стоимость неизвестна. Исправьте недоступные позиции.')).toBeVisible()
  await expect(page.getByRole('button', { name: /Заказать ·/ })).toBeDisabled()
  await page.getByRole('button', { name: 'Удалить Шаурма классическая' }).click()
  await expect(page.getByRole('heading', { name: 'Корзина пока пустая' })).toBeVisible()
})

test('direct missing order and mobile 320px content remain usable', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.goto('/orders/999')
  await expect(page.getByRole('heading', { name: 'Заказ не найден' })).toBeVisible()
  await page.setViewportSize({ width: 320, height: 700 })
  await page.goto('/places/1')
  await expect(page.getByRole('heading', { name: 'Шаурма у Вуза', exact: true })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
  await page.goto('/cart')
  await expect(page.getByRole('button', { name: /Заказать ·/ })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth)).toBe(true)
})

test('a private 401 returns to login with the same context', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.route('**/api/v1/orders/999', route => route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 'AUTHENTICATION_FAILED', status: 401 }) }))
  await page.goto('/orders/999')
  await expect(page).toHaveURL(/\/login\?/)
  expect(new URL(page.url()).searchParams.get('returnTo')).toBe('/orders/999')
  await expect(page.getByRole('heading', { name: 'Войдите, чтобы продолжить заказ' })).toBeVisible()
})

test('an unreadable 404 is not treated as a missing order', { tag: '@desktop-only' }, async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.route('**/api/v1/orders/999', route => route.fulfill({ status: 404, contentType: 'text/html', body: '<html>Bad gateway</html>' }))
  await page.goto('/orders/999')
  await expect(page.getByRole('heading', { name: 'Не удалось загрузить заказ' })).toBeVisible()
  await expect(page.getByRole('heading', { name: 'Заказ не найден' })).toHaveCount(0)
})

test('a failed lazy chunk allows safe reload with the checkout marker', async ({ page }) => {
  const backend = new FixtureBackend(); backend.postCommitStatus = 500; await installBackend(page, backend); await addClassic(page)
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
  await page.route('**/src/modules/orders/OrdersPage.vue', route => route.abort())
  await page.getByRole('link', { name: 'Заказы', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Обновить страницу', exact: true })).toBeVisible()
  await page.unroute('**/src/modules/orders/OrdersPage.vue')
  await page.getByRole('button', { name: 'Обновить страницу', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
  expect(backend.createCount).toBe(1)
})

test('keyboard deletion focuses an enabled neighbour and the empty-cart heading', async ({ page }) => {
  const backend = new FixtureBackend(); await installBackend(page, backend); await addClassic(page)
  await page.goto('/places/1/items/16')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  await page.goto('/cart')
  await expect(page.getByRole('button', { name: /Уменьшить количество.*Чёрный чай/ })).toBeDisabled()
  await page.getByRole('button', { name: 'Удалить Шаурма классическая' }).focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('heading', { name: 'Шаурма классическая', exact: true })).toHaveCount(0)
  await expect(page.getByRole('button', { name: /Увеличить количество.*Чёрный чай/ })).toBeFocused()
  await page.getByRole('button', { name: 'Удалить Чёрный чай' }).focus()
  await page.keyboard.press('Enter')
  await expect(page.getByRole('heading', { name: 'Корзина пока пустая', exact: true })).toBeFocused()
})

test('a lazy failure inside the desktop item dialog preserves choices and checkout recovery', { tag: '@desktop-only' }, async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 })
  const backend = new FixtureBackend(); backend.postCommitStatus = 500; await installBackend(page, backend); await addClassic(page)
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page.getByRole('heading', { name: 'Проверяем, оформился ли заказ' })).toBeVisible()
  await page.goto('/places/1/items/13')
  const dialog = page.getByRole('dialog', { name: 'Шаурма сырная', exact: true })
  await expect(dialog).toBeVisible()
  await dialog.getByLabel('Халапеньо').check()
  await dialog.getByRole('button', { name: /Увеличить количество/ }).click()
  await page.route('**/src/modules/cart/CartPage.vue', route => route.abort())
  await dialog.getByRole('link', { name: 'Проверить корзину', exact: true }).click()
  await expect(dialog.getByRole('button', { name: 'Обновить страницу', exact: true })).toBeVisible()
  await page.unroute('**/src/modules/cart/CartPage.vue')
  await dialog.getByRole('button', { name: 'Обновить страницу', exact: true }).click()
  await expect(dialog).toBeVisible()
  await expect(dialog.getByLabel('Халапеньо')).toBeChecked()
  await expect(dialog.locator('.quantity-control__value')).toHaveText('2')
  await expect(dialog.getByRole('button', { name: /Добавить ·/ })).toBeDisabled()
  expect(backend.createCount).toBe(1)
})

test('an unsaved draft prevents reload from the desktop update action', { tag: '@desktop-only' }, async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 900 })
  const backend = new FixtureBackend(); await installBackend(page, backend)
  await page.goto('/places/1/items/13')
  const dialog = page.getByRole('dialog', { name: 'Шаурма сырная', exact: true })
  await expect(dialog).toBeVisible()
  await page.evaluate(() => {
    const original = Storage.prototype.setItem
    Storage.prototype.setItem = function (key, value) { if (key.endsWith(':draft')) throw new DOMException('Blocked', 'QuotaExceededError'); return original.call(this, key, value) }
  })
  await dialog.getByLabel('Халапеньо').check()
  await dialog.getByRole('button', { name: /Увеличить количество/ }).click()
  await page.evaluate(() => window.dispatchEvent(new Event('vite:preloadError', { cancelable: true })))
  let navigations = 0
  page.on('framenavigated', frame => { if (frame === page.mainFrame()) navigations += 1 })
  await dialog.getByRole('button', { name: 'Обновить страницу', exact: true }).click()
  await expect(dialog.getByRole('alert').filter({ hasText: 'Не удалось сохранить выбранные опции' })).toBeVisible()
  await expect(dialog.getByLabel('Халапеньо')).toBeChecked()
  await expect(dialog.locator('.quantity-control__value')).toHaveText('2')
  expect(navigations).toBe(0)
})

test('session restores on reload via refresh, recovers a read from 401, and revokes on logout', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  let refreshCount = 0
  let forceCart401Once = false
  await page.route('**/api/v1/**', async route => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    if (path.endsWith('/auth/refresh')) refreshCount += 1
    if (forceCart401Once && path.endsWith('/cart')) {
      forceCart401Once = false
      return route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 'AUTHENTICATION_FAILED', status: 401 }) })
    }
    return route.fallback()
  })

  await addClassic(page)
  refreshCount = 0
  await page.evaluate(() => sessionStorage.clear())
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Шаурма классическая' })).toBeVisible()
  expect(refreshCount).toBe(1)

  await page.getByRole('link', { name: 'Заказы', exact: true }).click()
  await expect(page).toHaveURL('/orders')
  forceCart401Once = true
  await page.goto('/cart')
  await expect(page.getByRole('heading', { name: 'Шаурма классическая' })).toBeVisible()
  expect(refreshCount).toBe(2)

  await page.getByLabel('Меню аккаунта').click()
  const [logoutResponse] = await Promise.all([
    page.waitForResponse('/api/v1/auth/logout'),
    page.getByRole('button', { name: 'Выйти' }).click(),
  ])
  expect(logoutResponse.request().method()).toBe('POST')
  expect(logoutResponse.request().headers()['x-auth-request']).toBe('1')
  expect(logoutResponse.status()).toBe(204)
  await expect(page).toHaveURL('/')
  await page.goto('/cart')
  await expect(page).toHaveURL(/\/login/)
})

test('expired refresh while adding an item keeps the draft across re-login and places show coordinates when set', async ({ page }) => {
  const backend = new FixtureBackend()
  await installBackend(page, backend)
  await page.goto('/')
  await expect(page.getByRole('link', { name: 'Открыть точку «Шаурма у Вуза» на карте' })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Открыть точку «Шаурма у Парка» на карте' })).toHaveCount(0)

  await page.goto('/places/1/items/12')
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await login(page)
  await expect(page).toHaveURL('/places/1/items/12')
  await page.getByLabel('Халапеньо').check()
  await page.getByRole('button', { name: /Увеличить количество/ }).click()

  backend.state.refreshSessions = []
  backend.state.activeRefreshToken = null
  await page.route('**/api/v1/cart', route => route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 'AUTHENTICATION_FAILED', status: 401 }) }), { times: 1 })
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page).toHaveURL(/\/login\?/)
  expect(new URL(page.url()).searchParams.get('returnTo')).toBe('/places/1/items/12')
  await expect(page.getByText('Выбранное блюдо сохранено. После входа вы сможете проверить и добавить его.')).toBeVisible()

  await login(page)
  await expect(page).toHaveURL('/places/1/items/12')
  await expect(page.getByLabel('Халапеньо')).toBeChecked()
  await expect(page.locator('.quantity-control__value')).toHaveText('2')
})
