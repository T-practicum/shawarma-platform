import { test, expect, type Page } from '@playwright/test'
import { createDemoMenu, createDemoOrders, demoPlaces } from '../../src/mocks/fixtures'
import type { components } from '../../src/shared/api/generated/business'

type Employee = components['schemas']['EmployeeDTO']
type MenuItem = components['schemas']['MenuItem']

async function fixture(page: Page, options: { loseCreate?: boolean } = {}) {
  const actor: Employee = {
    id: 2,
    place_id: 1,
    username: 'manager',
    full_name: 'Мария Волкова',
    role: 'MANAGER',
    is_active: true,
    created_at: '2026-11-11T08:00:00Z',
  }
  const place = { ...demoPlaces[0]! }
  const menu: MenuItem[] = createDemoMenu().filter((item) => item.place_id === 1)
  const issued = Math.floor(Date.now() / 1000)
  const token = `${btoa('{}')}.${Buffer.from(
    JSON.stringify({
      employee_id: actor.id,
      place_id: 1,
      role: actor.role,
      full_name: actor.full_name,
      sub: actor.username,
      iat: issued,
      exp: issued + 900,
      jti: 'menu-jti',
    }),
  ).toString('base64url')}.test`

  let createPosts = 0
  let hasRefreshSession = false
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const method = request.method()
    const json = (body: unknown, status = 200) => route.fulfill({ status, json: body })
    const error = (status: number, code: string) =>
      json(
        {
          timestamp: new Date().toISOString(),
          status,
          error: 'Error',
          code,
          message: 'Request refused',
          path,
        },
        status,
      )

    if (path.endsWith('/auth/login')) {
      hasRefreshSession = true
      return json({ access_token: token, token_type: 'Bearer', expires_in: 900 })
    }
    if (path.endsWith('/auth/refresh')) {
      if (request.headers()['x-auth-request'] !== '1') return error(403, 'ACCESS_DENIED')
      if (!hasRefreshSession) return error(401, 'AUTHENTICATION_FAILED')
      return json({ access_token: token, token_type: 'Bearer', expires_in: 900 })
    }
    if (path.endsWith('/auth/logout')) {
      if (request.headers()['x-auth-request'] !== '1') return error(403, 'ACCESS_DENIED')
      hasRefreshSession = false
      return route.fulfill({ status: 204 })
    }
    if (path.endsWith('/places/1')) return json(place)
    if (request.headers().authorization !== `Bearer ${token}`)
      return error(401, 'AUTHENTICATION_FAILED')
    if (path.endsWith('/auth/me')) return json(actor)
    if (path.endsWith('/kitchen/orders'))
      return json(createDemoOrders(Date.now()).filter((order) => order.place_id === 1))
    if (path.endsWith('/status'))
      return json({
        place_id: place.id,
        photo: place.photo,
        coordinates: place.coordinates,
        name: place.name,
        opening_time: place.opening_time,
        closing_time: place.closing_time,
        status: place.status,
        paused_until: null,
      })

    if (path.endsWith('/menu') && method === 'GET') return json(menu)
    const body = (request.postDataJSON() ?? {}) as Record<string, unknown>

    if (path.endsWith('/menu') && method === 'POST') {
      createPosts += 1
      const item: MenuItem = {
        id: 50 + createPosts,
        place_id: 1,
        photo: null,
        name: String(body.name),
        description: (body.description as string | null) ?? null,
        base_price: Number(body.base_price),
        category: body.category as MenuItem['category'],
        is_available: true,
        is_archived: false,
        cooking_time: Number(body.cooking_time),
        modifiers: [],
      }
      menu.push(item)
      if (options.loseCreate) return route.abort('failed')
      return json(item, 201)
    }

    const itemMatch = path.match(/\/menu\/(\d+)$/)
    if (itemMatch && method === 'PATCH') {
      const item = menu.find((entry) => entry.id === Number(itemMatch[1]))
      if (!item) return error(404, 'RESOURCE_NOT_FOUND')
      if (typeof body.is_archived === 'boolean') item.is_archived = body.is_archived
      return json(item)
    }

    const modifierMatch = path.match(/\/menu\/(\d+)\/modifiers$/)
    if (modifierMatch && method === 'POST') {
      const parent = menu.find((entry) => entry.id === Number(modifierMatch[1]))
      if (!parent) return error(404, 'RESOURCE_NOT_FOUND')
      const modifier: components['schemas']['MenuModifier'] =
        body.type === 'EXCLUSION'
          ? {
              id: 500 + parent.modifiers.length + 1,
              name: String(body.name),
              price: 0,
              type: 'EXCLUSION',
              is_available: true,
            }
          : {
              id: 500 + parent.modifiers.length + 1,
              name: String(body.name),
              price: Number(body.price),
              type: 'ADDON',
              is_available: true,
            }
      parent.modifiers.push(modifier)
      return json(modifier, 201)
    }

    return error(404, 'RESOURCE_NOT_FOUND')
  })

  return { getCreatePosts: () => createPosts }
}

async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('Логин', { exact: true }).fill('manager')
  await page.getByLabel('Пароль', { exact: true }).fill('demo1234')
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
  await expect(page.getByRole('heading', { name: /^Кухня/ })).toBeVisible()
}

test('manager creates a new dish and adds addon and exclusion modifiers', async ({ page }) => {
  await fixture(page)
  await page.setViewportSize({ width: 1280, height: 800 })
  await login(page)

  await page.getByRole('link', { name: 'Меню', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Меню', exact: true })).toBeVisible()

  await page.getByRole('link', { name: 'Добавить блюдо' }).click()
  await expect(page.getByRole('heading', { name: 'Новое блюдо' })).toBeVisible()

  await page.getByLabel('Название блюда').fill('Шаурма Барбекю XL')
  await page.getByLabel('Описание').fill('Двойное мясо и соус BBQ')
  await page.getByLabel('Цена, ₽').fill('350,50')
  await page.getByLabel('Время приготовления, мин').fill('7')
  await page.getByRole('button', { name: 'Сохранить блюдо' }).click()

  await expect(page).toHaveURL(/\/menu\/51/)
  await expect(page.getByRole('heading', { name: 'Шаурма Барбекю XL' })).toBeVisible()
  await expect(page.getByText('Блюдо создано и доступно клиентам.', { exact: false })).toBeVisible()

  // Add paid addon
  await page.getByLabel('Название модификатора').fill('Халапеньо')
  await page.locator('#modifier-price').fill('35')
  await page.getByRole('button', { name: 'Добавить модификатор' }).click()
  await expect(page.getByText('Халапеньо', { exact: true })).toBeVisible()

  // Add exclusion (price locked to 0)
  await page.locator('.type-pill', { hasText: 'Исключение' }).click()
  await expect(page.locator('#modifier-price')).toBeDisabled()
  await expect(page.locator('#modifier-price')).toHaveValue('0')
  await page.getByLabel('Название модификатора').fill('Без лука')
  await page.getByRole('button', { name: 'Добавить модификатор' }).click()
  await expect(page.getByText('Без лука', { exact: true })).toBeVisible()

  // Check mobile layout overflow
  await page.setViewportSize({ width: 360, height: 740 })
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
  ).toBe(true)
})

test('lost create response checks menu without duplicating POST', async ({ page }) => {
  const { getCreatePosts } = await fixture(page, { loseCreate: true })
  await login(page)

  await page.goto('/menu/new')
  await page.getByLabel('Название блюда').fill('Шаурма Неизвестная')
  await page.getByLabel('Цена, ₽').fill('310')
  await page.getByLabel('Время приготовления, мин').fill('5')
  await page.getByRole('button', { name: 'Сохранить блюдо' }).click()

  await expect(page.getByText('Результат сохранения требует проверки')).toBeVisible()
  await expect(page.getByRole('link', { name: 'Открыть найденное блюдо' })).toBeVisible()

  await page.getByRole('link', { name: 'К меню', exact: true }).click()
  await page.getByRole('button', { name: 'Выйти без сохранения' }).click()
  await expect(page.getByRole('heading', { name: 'Меню', exact: true })).toBeVisible()
  await expect(page.getByText('В меню уже есть блюдо', { exact: false })).toHaveCount(0)
  await page.getByRole('link', { name: 'Проверить создание блюда «Шаурма Неизвестная»' }).click()
  await expect(page.getByText('Результат сохранения требует проверки')).toBeVisible()
  await expect(page.getByRole('link', { name: 'Открыть найденное блюдо' })).toBeVisible()
  expect(getCreatePosts()).toBe(1)
})

test('archive confirmation stays in the editor and does not follow menu navigation', async ({
  page,
}) => {
  await fixture(page)
  await login(page)
  await page.getByRole('link', { name: 'Меню', exact: true }).click()
  await page.getByRole('link', { name: 'Редактировать: Шаурма классическая' }).click()

  const notice = page.getByText('Блюдо перенесено в архив.', { exact: true })
  await page.getByRole('button', { name: 'Убрать в архив', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Убрать в архив', exact: true }).click()
  await expect(notice).toBeVisible()

  await page.getByRole('link', { name: 'К меню', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Меню', exact: true })).toBeVisible()
  await expect(notice).toHaveCount(0)
  await page.getByRole('link', { name: 'Редактировать: Шаурма сырная' }).click()
  await expect(page.getByRole('heading', { name: 'Шаурма сырная', exact: true })).toBeVisible()
  await expect(notice).toHaveCount(0)

  await page.getByRole('link', { name: 'К меню', exact: true }).click()
  await page.getByRole('tab', { name: /Архив/ }).click()
  await page.getByRole('link', { name: 'Редактировать: Шаурма классическая' }).click()
  await expect(page.getByRole('button', { name: 'Восстановить из архива' })).toBeVisible()
  await expect(notice).toHaveCount(0)
})
