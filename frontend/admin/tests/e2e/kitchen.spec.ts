import { test, expect, type Page } from '@playwright/test'
import { createDemoOrders, demoPlaces } from '../../src/mocks/fixtures'

async function fixture(page: Page, options: { loseReply?: boolean; oldOrder?: boolean } = {}) {
  const orders = createDemoOrders(Date.now()).filter((order) => order.place_id === 1)
  if (options.oldOrder) {
    const old = orders.find((order) => order.order_id === 104)!
    old.created_at = new Date(Date.now() - 25 * 60 * 60 * 1000).toISOString()
  }
  let patches = 0
  let queueFails = false
  let hasRefreshSession = false
  let forceUnauthorizedOnce = false
  const makeToken = (jti: string) =>
    `${btoa('{}')}.${Buffer.from(
      JSON.stringify({
        employee_id: 1,
        place_id: 1,
        role: 'COOK',
        full_name: 'Александр Соколов',
        sub: 'cook',
        iat: Math.floor(Date.now() / 1000),
        exp: Math.floor(Date.now() / 1000) + 900,
        jti,
      }),
    ).toString('base64url')}.test`
  let activeToken = makeToken('cook-1')
  const refreshCalls: string[] = []
  const logoutCalls: string[] = []
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body })
    if (path.endsWith('/auth/login')) {
      const body = request.postDataJSON() as { password: string }
      if (body.password !== 'demo1234')
        return json({ code: 'AUTHENTICATION_FAILED', message: 'Wrong credentials' }, 401)
      hasRefreshSession = true
      return json({ access_token: activeToken, token_type: 'Bearer', expires_in: 900 })
    }
    if (path.endsWith('/auth/refresh')) {
      if (!hasRefreshSession)
        return json({ code: 'AUTHENTICATION_FAILED', message: 'Session ended' }, 401)
      refreshCalls.push(request.headers()['x-auth-request'] ?? '')
      if (request.headers()['x-auth-request'] !== '1')
        return json({ code: 'ACCESS_DENIED', message: 'Missing header' }, 403)
      activeToken = makeToken(`cook-${refreshCalls.length + 1}`)
      return json({ access_token: activeToken, token_type: 'Bearer', expires_in: 900 })
    }
    if (path.endsWith('/auth/logout')) {
      logoutCalls.push(request.headers()['x-auth-request'] ?? '')
      if (request.headers()['x-auth-request'] !== '1')
        return json({ code: 'ACCESS_DENIED', message: 'Missing header' }, 403)
      hasRefreshSession = false
      return route.fulfill({ status: 204 })
    }
    if (path.endsWith('/places/1')) return json(demoPlaces[0])
    if (forceUnauthorizedOnce && path.endsWith('/kitchen/orders')) {
      forceUnauthorizedOnce = false
      return json({ code: 'AUTHENTICATION_FAILED', message: 'Expired' }, 401)
    }
    if (request.headers().authorization !== `Bearer ${activeToken}`)
      return json({ code: 'AUTHENTICATION_FAILED' }, 401)
    if (path.endsWith('/auth/me'))
      return json({
        id: 1,
        place_id: 1,
        username: 'cook',
        full_name: 'Александр Соколов',
        role: 'COOK',
        is_active: true,
        created_at: '2026-11-11T08:00:00Z',
      })
    if (path.endsWith('/kitchen/orders'))
      return queueFails
        ? json({ code: 'INTERNAL_SERVER_ERROR' }, 503)
        : json(orders.filter((order) => ['ACCEPTED', 'COOKING', 'READY'].includes(order.status)))
    const id = Number(path.match(/orders\/(\d+)/)?.[1])
    const order = orders.find((entry) => entry.order_id === id)
    if (!order) return json({ code: 'RESOURCE_NOT_FOUND' }, 404)
    if (request.method() === 'PATCH') {
      patches++
      const body = request.postDataJSON() as {
        status: typeof order.status
        cancellation_reason?: typeof order.cancellation_reason
        cancellation_comment?: string
      }
      order.status = body.status
      const now = new Date().toISOString()
      if (body.status === 'COOKING') order.cooking_started_at = now
      if (body.status === 'READY') order.ready_at = now
      if (body.status === 'COMPLETED') order.completed_at = now
      if (body.status === 'CANCELLED') {
        order.cancelled_at = now
        order.cancellation_reason = body.cancellation_reason!
        order.cancellation_comment = body.cancellation_comment || null
      }
      if (options.loseReply) return route.abort('failed')
    }
    return json(order)
  })
  return {
    patches: () => patches,
    refreshCalls: () => refreshCalls,
    logoutCalls: () => logoutCalls,
    forceQueue401Once: () => {
      forceUnauthorizedOnce = true
    },
    failQueue: () => {
      queueFails = true
    },
  }
}

async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('Логин', { exact: true }).fill('cook')
  await page.getByLabel('Пароль', { exact: true }).fill('demo1234')
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
  await expect(page.getByRole('heading', { name: /^Кухня/ })).toBeVisible()
  await expect(page.locator('#order-107')).toBeVisible()
}

test('cook cannot access menu creation and can complete an order after reload', async ({ page }) => {
  const api = await fixture(page)
  await login(page)
  await expect(page.getByRole('link', { name: 'Меню', exact: true })).toHaveCount(0)
  await page.goto('/menu/new')
  await expect(page).toHaveURL('/kitchen')
  await expect(page.getByRole('heading', { name: /^Кухня/ })).toBeVisible()

  await page.reload()
  await expect(page.locator('#order-107')).toBeVisible()
  await page.goto('/kitchen/orders/107')
  await expect(page.getByText('Без лука', { exact: true })).toBeVisible()
  await expect(page.getByText('Без чесночного соуса', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Начать готовить', exact: true }).click()
  await page.getByRole('button', { name: 'Готов к выдаче', exact: true }).click()
  await page.getByRole('button', { name: 'Выдан', exact: true }).click()
  await expect(page.locator('.order-card .badge')).toHaveText('Выдан')
  await page.getByRole('link', { name: 'К очереди' }).click()
  await expect(page.locator('#order-107')).toHaveCount(0)
  expect(api.patches()).toBe(3)
})

test('kitchen warns about no-show consequences only for missed pickups', async ({ page }) => {
  await fixture(page, { oldOrder: true })
  await login(page)
  await expect(page.getByText('Заказ открыт уже сутки или дольше. Проверьте статус.')).toHaveCount(1)
  await page.goto('/kitchen/orders/104')
  await page.getByRole('button', { name: 'Отменить заказ № 104' }).click()
  const reason = page.getByLabel('Причина отмены')
  await reason.selectOption('CLIENT_NO_SHOW')
  const hint = page.getByText(/После двух неявок за 30 дней.*72 часа/)
  await expect(hint).toBeVisible()
  await expect(hint).toContainText('первая неявка за день готовности заказов по времени Уфы')
  await reason.selectOption('OUT_OF_STOCK')
  await expect(hint).toHaveCount(0)
})

test('cancellation requires reason and preserves the comment', async ({ page }) => {
  await fixture(page)
  await login(page)
  await page.goto('/kitchen/orders/107')
  await page.getByRole('button', { name: 'Отменить заказ № 107' }).click()
  const dialog = page.getByRole('dialog')
  await expect(dialog.getByRole('button', { name: 'Отменить заказ', exact: true })).toBeDisabled()
  await page.getByLabel('Причина отмены').selectOption('OUT_OF_STOCK')
  await page.getByLabel('Комментарий', { exact: false }).fill('Закончился лаваш 🌯')
  await dialog.getByRole('button', { name: 'Отменить заказ', exact: true }).click()
  await expect(dialog).toHaveCount(0)
  await expect(page.locator('.order-card .badge')).toHaveText('Отменён')
  await expect(page.getByText('Закончился лаваш 🌯')).toBeVisible()
})

test('lost command response is reconciled without sending it twice', async ({ page }) => {
  const api = await fixture(page, { loseReply: true })
  await login(page)
  await page.goto('/kitchen/orders/107')
  await page.getByRole('button', { name: 'Начать готовить' }).click()
  await expect(page.getByText(/Состояние проверено/)).toBeVisible()
  await expect(page.locator('.order-card .badge')).toHaveText('Готовится')
  expect(api.patches()).toBe(1)
})

test('failed refresh keeps queue and disables commands', async ({ page }) => {
  const api = await fixture(page)
  await login(page)
  api.failQueue()
  await page.getByRole('button', { name: 'Обновить', exact: true }).click()
  await expect(page.getByText('Нужно обновить заказы', { exact: true })).toBeVisible()
  await expect(page.locator('#order-107')).toBeVisible()
  await expect(
    page.getByRole('button', { name: 'Начать готовить', exact: true }).first(),
  ).toBeDisabled()
  expect(api.patches()).toBe(0)
})

test('keyboard tabs and layout fit phone, tablet and desktop', async ({ page }) => {
  await fixture(page)
  await login(page)
  for (const width of [320, 360, 768, 1024, 1280]) {
    await page.setViewportSize({ width, height: 900 })
    expect(
      await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
      `overflow at ${width}`,
    ).toBe(true)
    if (width < 1024) {
      await expect(page.getByRole('tab', { name: /Новые/ })).toBeVisible()
      await page.getByRole('tab', { name: /Новые/ }).focus()
      await page.keyboard.press('ArrowRight')
      await expect(page.getByRole('tab', { name: /Готовятся/ })).toBeFocused()
      await expect(page.locator('#order-105')).toBeVisible()
    } else {
      await expect(page.locator('#order-107')).toBeVisible()
      await expect(page.locator('#order-105')).toBeVisible()
      await expect(page.locator('#order-104')).toBeVisible()
    }
  }
})

test('card size and one-column layout persist and can reset', async ({ page }) => {
  await fixture(page)
  await page.setViewportSize({ width: 1280, height: 900 })
  await login(page)

  const settings = page.getByRole('button', { name: 'Настройки карточек' })
  const dialog = page.getByRole('dialog', { name: 'Настройки карточек' })
  const slider = dialog.getByRole('slider', { name: 'Размер карточек' })
  const itemName = page.locator('.order-card:visible .item-name').first()
  await expect(itemName).toHaveCSS('font-size', '16px')

  await settings.click()
  await expect(slider).toHaveValue('100')
  await slider.press('End')
  await dialog.getByRole('checkbox', { name: 'Одна колонка' }).check()
  await dialog.getByRole('button', { name: 'Готово' }).click()
  await expect(page.locator('.order-column:visible')).toHaveCount(1)
  await expect(itemName).toHaveCSS('font-size', '28.8px')
  await page.setViewportSize({ width: 320, height: 900 })
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  await page.setViewportSize({ width: 1280, height: 900 })

  await page.reload()
  await expect(page.locator('.order-column:visible')).toHaveCount(1)
  await settings.click()
  await expect(slider).toHaveValue('180')
  await slider.press('Home')
  await expect(slider).toHaveValue('60')
  await dialog.getByRole('button', { name: 'Готово' }).click()
  await expect(itemName).toHaveCSS('font-size', '16px')
  await settings.click()
  await dialog.getByRole('button', { name: 'Сбросить' }).click()
  await expect(slider).toHaveValue('100')
  await dialog.getByRole('button', { name: 'Готово' }).click()
  await expect(page.locator('.order-column:visible')).toHaveCount(3)
})

test('restores session via refresh, recovers from 401 on queue, and logs out', async ({ page }) => {
  const api = await fixture(page)
  await login(page)

  // Simulate opening in a fresh tab (empty sessionStorage, active refresh cookie)
  await page.evaluate(() => sessionStorage.clear())
  await page.goto('/kitchen')
  await expect(page.locator('#order-107')).toBeVisible()
  expect(api.refreshCalls()).toEqual(['1'])

  // The old card stays visible while the queue recovers from a 401.
  const waitForQueue = (status: number) =>
    page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === '/api/v1/kitchen/orders' &&
        response.status() === status,
    )
  api.forceQueue401Once()
  await Promise.all([
    waitForQueue(401),
    waitForQueue(200),
    page.getByRole('button', { name: 'Обновить', exact: true }).click(),
  ])
  await expect(page.locator('#order-107')).toBeVisible()
  expect(api.refreshCalls()).toEqual(['1', '1'])

  // Explicit logout revokes server session with X-Auth-Request: 1
  const [logout] = await Promise.all([
    page.waitForResponse('/api/v1/business/auth/logout'),
    page.getByRole('button', { name: 'Выйти из аккаунта' }).click(),
  ])
  expect(logout.status()).toBe(204)
  await expect(page).toHaveURL(/\/login/)
  expect(api.logoutCalls()).toEqual(['1'])
})
