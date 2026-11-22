import { test, expect, type Page } from '@playwright/test'
import { createDemoOrders, demoPlaces } from '../../src/mocks/fixtures'

async function fixture(page: Page, options: { loseReply?: boolean } = {}) {
  const orders = createDemoOrders(Date.now()).filter((order) => order.place_id === 1)
  let patches = 0
  let queueFails = false
  const token = `${btoa('{}')}.${Buffer.from(JSON.stringify({ employee_id: 1, place_id: 1, role: 'COOK', full_name: 'Александр Соколов', sub: 'cook', iat: Math.floor(Date.now() / 1000), exp: Math.floor(Date.now() / 1000) + 3600 })).toString('base64url')}.test`
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body })
    if (path.endsWith('/auth/login')) {
      const body = request.postDataJSON() as { password: string }
      if (body.password !== 'demo1234')
        return json({ code: 'AUTHENTICATION_FAILED', message: 'Wrong credentials' }, 401)
      return json({ access_token: token, token_type: 'Bearer', expires_in: 3600 })
    }
    if (path.endsWith('/places/1')) return json(demoPlaces[0])
    if (request.headers().authorization !== `Bearer ${token}`)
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

test('login, snapshot, reload and complete the order', async ({ page }) => {
  const api = await fixture(page)
  await login(page)
  await expect(page.getByRole('link', { name: 'Меню', exact: true })).toHaveCount(0)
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
