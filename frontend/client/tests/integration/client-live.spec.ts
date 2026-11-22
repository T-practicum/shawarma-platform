import { expect, test } from '@playwright/test'
import { randomInt } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import path from 'node:path'

test.beforeAll(() => {
  const plugin = path.join(process.env.ProgramFiles || 'C:/Program Files', 'Docker/Docker/resources/cli-plugins/docker-compose.exe')
  const executable = process.env.CLIENT_INTEGRATION_COMPOSE_BIN || (process.platform === 'win32' && existsSync(plugin) ? plugin : 'docker')
  const prefix = executable === 'docker' ? ['compose'] : []
  const raw = execFileSync(executable, [...prefix, '--env-file', '.env.integration.local', '-f', 'compose.integration.yml', 'ps', '--format', 'json'], { encoding: 'utf8' }).trim()
  const containers = raw.startsWith('[') ? JSON.parse(raw) : raw.split(/\r?\n/).map(line => JSON.parse(line))
  expect(containers.some((entry: { Service: string; State: string }) => entry.Service === 'app' && entry.State === 'running')).toBe(true)
})

test('real mobile Vue flow through production proxy, reload and kitchen', async ({ page }) => {
  const publicResponse = await page.request.get('/api/v1/business/places')
  expect(publicResponse.status()).toBe(200)
  const places = await publicResponse.json() as { id: number; status: string; name: string }[]
  const place = places.find(place => place.status === 'OPEN' && [1,2].includes(place.id))
  expect(place, 'Isolated fixture must be open at real server time').toBeTruthy()
  const menuResponse = await page.request.get(`/api/v1/places/${place!.id}/menu`)
  const menu = await menuResponse.json() as { id: number; name: string; is_available: boolean }[]
  const dish = menu.find(item => item.is_available)!
  expect(dish).toBeTruthy()
  await page.goto(`/places/${place!.id}/items/${dish.id}`)
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await page.getByRole('link', { name: 'Создать аккаунт', exact: true }).click()
  await page.getByLabel('Имя', { exact: true }).fill('Проверка клиента')
  await page.getByLabel('Телефон', { exact: true }).fill('+7' + String(randomInt(1000000000, 9999999999)))
  await page.getByLabel('Пароль', { exact: true }).fill('Integration-Only-123')
  await page.getByRole('button', { name: 'Создать аккаунт', exact: true }).click()
  await expect(page).toHaveURL(new RegExp(`/places/${place!.id}/items/${dish.id}`))
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  await page.goto('/cart')
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page).toHaveURL(/\/orders\/\d+$/)
  const orderId = Number(new URL(page.url()).pathname.split('/').at(-1))
  await page.reload()
  await expect(page.getByRole('heading', { name: `Заказ №${orderId}`, exact: true })).toBeVisible()
  const staff = await page.request.post('/api/v1/business/auth/login', { data: { username: place!.id === 1 ? 'dev_vuz_cook' : 'dev_hub_cook', password: 'shawarma-dev' } })
  expect(staff.status()).toBe(200)
  const credentials = await staff.json() as { access_token: string }
  for (const status of ['COOKING', 'READY']) {
    const updated = await page.request.patch(`/api/v1/kitchen/orders/${orderId}/status`, { headers: { Authorization: `Bearer ${credentials.access_token}` }, data: { status } })
    expect(updated.status()).toBe(200)
  }
  await page.getByRole('button', { name: 'Обновить состояние заказа' }).click()
  await expect(page.getByRole('heading', { name: 'Можно забирать', exact: true })).toBeVisible()
  await expect(page.getByText('К оплате на кассе', { exact: true })).toBeVisible()
  await page.screenshot({ path: test.info().outputPath('real-ready-mobile.png'), fullPage: true })
  const completed = await page.request.patch(`/api/v1/kitchen/orders/${orderId}/status`, { headers: { Authorization: `Bearer ${credentials.access_token}` }, data: { status: 'COMPLETED' } })
  expect(completed.status()).toBe(200)
  await page.getByRole('button', { name: 'Обновить состояние заказа' }).click()
  await expect(page.getByRole('heading', { name: 'Заказ выдан', exact: true })).toBeVisible()

  // Accept a second real order, then verify the kitchen's cancellation details in the client.
  await page.goto(`/places/${place!.id}/items/${dish.id}`)
  await page.getByRole('button', { name: /Добавить ·/ }).click()
  await expect(page.getByText('Блюдо добавлено в корзину', { exact: true })).toBeVisible()
  await page.goto('/cart')
  await page.getByRole('button', { name: /Заказать ·/ }).click()
  await expect(page).toHaveURL(/\/orders\/\d+$/)
  const cancelledId = Number(new URL(page.url()).pathname.split('/').at(-1))
  expect(cancelledId).not.toBe(orderId)
  const cancelled = await page.request.patch(`/api/v1/kitchen/orders/${cancelledId}/status`, {
    headers: { Authorization: `Bearer ${credentials.access_token}` },
    data: { status: 'CANCELLED', cancellation_reason: 'TECHNICAL_FAILURE', cancellation_comment: 'Проверка отображения причины' },
  })
  expect(cancelled.status()).toBe(200)
  await page.getByRole('button', { name: 'Обновить состояние заказа' }).click()
  await expect(page.getByRole('heading', { name: 'Заказ отменён', exact: true })).toBeVisible()
  await expect(page.getByText('На точке возникла техническая проблема', { exact: true })).toBeVisible()
  await expect(page.getByText('Проверка отображения причины', { exact: true })).toBeVisible()
  await expect(page.getByText(/^Отменён \d/)).toBeVisible()
  await page.reload()
  await expect(page.getByRole('heading', { name: 'Заказ отменён', exact: true })).toBeVisible()
  await expect(page.getByText('К оплате на кассе', { exact: true })).toHaveCount(0)
  await page.goto('/orders')
  await expect(page.getByRole('heading', { name: `Заказ №${cancelledId}`, exact: true })).toHaveCount(1)
})
