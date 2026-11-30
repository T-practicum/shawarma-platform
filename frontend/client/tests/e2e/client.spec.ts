import { expect, test, type Page } from '@playwright/test'
import { FixtureBackend, demoPhone, demoPassword } from '../../src/mocks/model'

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

test('an unreadable 404 is not treated as a missing order', async ({ page }) => {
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

test('a lazy failure inside the desktop item dialog preserves choices and checkout recovery', async ({ page }) => {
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

test('an unsaved draft prevents reload from the desktop update action', async ({ page }) => {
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
