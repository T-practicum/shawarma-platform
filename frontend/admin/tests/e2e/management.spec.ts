import { test, expect, type Page } from '@playwright/test'
import { createDemoOrders, demoPlaces } from '../../src/mocks/fixtures'
import type { components } from '../../src/shared/api/generated/business'

type Employee = components['schemas']['EmployeeDTO']
async function fixture(
  page: Page,
  options: { loseCreate?: boolean; role?: Employee['role'] } = {},
) {
  const actor: Employee = {
    id: 2,
    place_id: 1,
    username: 'manager',
    full_name: 'Мария Волкова',
    role: options.role ?? 'MANAGER',
    is_active: true,
    created_at: '2026-11-11T08:00:00Z',
  }
  const employees: Employee[] = [
    { ...actor, id: 1, username: 'cook', role: 'COOK', full_name: 'Александр Соколов' },
    actor,
  ]
  const place = { ...demoPlaces[0]! }
  const managed = () => ({
    place_id: place.id,
    photo: place.photo,
    coordinates: place.coordinates,
    name: place.name,
    opening_time: place.opening_time,
    closing_time: place.closing_time,
    status: place.status,
    paused_until: place.paused_until ?? null,
  })
  let hasRefreshSession = false
  let refreshSerial = 0
  const makeToken = (jti: string) =>
    `${btoa('{}')}.${Buffer.from(
      JSON.stringify({
        employee_id: actor.id,
        place_id: 1,
        role: actor.role,
        full_name: actor.full_name,
        sub: actor.username,
        iat: Math.floor(Date.now() / 1000),
        exp: Math.floor(Date.now() / 1000) + 900,
        jti,
      }),
    ).toString('base64url')}.test`
  let activeToken = makeToken('mgr-0')
  const writes: { path: string; body: Record<string, unknown> }[] = []
  let failProfile = false
  let conflictNextCoordinates = false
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
      return json({ access_token: activeToken, token_type: 'Bearer', expires_in: 900 })
    }
    if (path.endsWith('/auth/refresh')) {
      if (request.headers()['x-auth-request'] !== '1') return error(403, 'ACCESS_DENIED')
      if (!hasRefreshSession) return error(401, 'AUTHENTICATION_FAILED')
      activeToken = makeToken(`mgr-${++refreshSerial}`)
      return json({ access_token: activeToken, token_type: 'Bearer', expires_in: 900 })
    }
    if (path.endsWith('/auth/logout')) {
      if (request.headers()['x-auth-request'] !== '1') return error(403, 'ACCESS_DENIED')
      hasRefreshSession = false
      return route.fulfill({ status: 204 })
    }
    if (path.endsWith('/places/1')) return json(place)
    if (request.headers().authorization !== `Bearer ${activeToken}`)
      return error(401, 'AUTHENTICATION_FAILED')
    if (path.endsWith('/auth/me'))
      return failProfile
        ? error(503, 'INTERNAL_ERROR')
        : actor.is_active
          ? json(actor)
          : error(401, 'AUTHENTICATION_FAILED')
    if (path.endsWith('/kitchen/orders'))
      return json(createDemoOrders(Date.now()).filter((order) => order.place_id === 1))
    if (actor.role !== 'MANAGER') return error(403, 'ACCESS_DENIED')
    if (path.endsWith('/status')) return json(managed())
    if (method === 'GET' && path.endsWith('/employees')) return json(employees)
    const body = (request.postDataJSON() ?? {}) as Record<string, unknown>
    writes.push({ path, body })
    if (path.endsWith('/schedule')) {
      if (body.opening_time) place.opening_time = String(body.opening_time)
      if (body.closing_time) place.closing_time = String(body.closing_time)
      return json(managed())
    }
    if (path.endsWith('/coordinates')) {
      if (conflictNextCoordinates) {
        conflictNextCoordinates = false
        place.coordinates = { latitude: 54.7, longitude: 55.9 }
        return error(409, 'PLACE_COORDINATES_CONFLICT')
      }
      place.coordinates = body.coordinates as typeof place.coordinates
      return json(managed())
    }
    if (path.endsWith('/pause') || path.endsWith('/resume')) {
      place.status = path.endsWith('/pause') ? 'PAUSED' : 'OPEN'
      place.paused_until =
        place.status === 'PAUSED' && body.pause_minutes
          ? new Date(Date.now() + Number(body.pause_minutes) * 60_000).toISOString()
          : null
      return json({ place_id: place.id, status: place.status, paused_until: place.paused_until })
    }
    if (path.endsWith('/employees') && method === 'POST') {
      if (employees.some((employee) => employee.username === body.username))
        return error(409, 'EMPLOYEE_USERNAME_ALREADY_REGISTERED')
      const employee: Employee = {
        id: 10,
        place_id: 1,
        username: String(body.username),
        full_name: String(body.full_name),
        role: body.role as Employee['role'],
        is_active: true,
        created_at: new Date().toISOString(),
      }
      employees.push(employee)
      if (options.loseCreate) return route.abort('failed')
      return json(employee, 201)
    }
    const employee = employees.find(
      (entry) => entry.id === Number(path.match(/employees\/(\d+)$/)?.[1]),
    )
    if (employee && method === 'PATCH') {
      for (const key of ['full_name', 'role', 'is_active'] as const)
        if (key in body) Object.assign(employee, { [key]: body[key] })
      return json(employee)
    }
    return error(404, 'RESOURCE_NOT_FOUND')
  })
  return {
    actor,
    employees,
    writes,
    conflictCoordinatesOnce: () => {
      conflictNextCoordinates = true
    },
    failProfile: () => {
      failProfile = true
    },
  }
}
async function login(page: Page) {
  await page.goto('/login')
  await page.getByLabel('Логин', { exact: true }).fill('manager')
  await page.getByLabel('Пароль', { exact: true }).fill('demo1234')
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
  await expect(page.getByRole('heading', { name: /^Кухня/ })).toBeVisible()
}
async function createForm(page: Page, username = 'new_cook') {
  await page.getByRole('link', { name: 'Сотрудники', exact: true }).click()
  await page.getByRole('link', { name: 'Добавить сотрудника', exact: true }).click()
  await page.getByLabel('Имя сотрудника', { exact: true }).fill('Новый повар 🌯')
  await page.getByLabel('Логин', { exact: true }).fill(username)
  await page.getByLabel('Пароль', { exact: true }).fill('Only-in-memory-123')
  await page.getByRole('button', { name: 'Добавить сотрудника', exact: true }).click()
}

test('manager saves schedule, pauses and resumes with the same status in the header', async ({
  page,
}) => {
  const api = await fixture(page)
  await login(page)
  await page.getByRole('link', { name: 'Точка', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'График работы' })).toBeVisible()
  await page.getByLabel('Открытие', { exact: true }).fill('09:30')
  await page.getByRole('button', { name: 'Сохранить график' }).click()
  await expect(page.getByText('График сохранён. Изменения уже действуют.')).toBeVisible()
  expect(api.writes.find((write) => write.path.endsWith('/schedule'))?.body).toEqual({
    opening_time: '09:30',
  })
  await page.getByRole('button', { name: 'Приостановить приём', exact: true }).click()
  await page
    .getByRole('dialog')
    .getByRole('button', { name: 'Приостановить приём', exact: true })
    .click()
  await expect(page.locator('.topbar .place-badge')).toHaveText('Приём на паузе')
  await page.getByRole('button', { name: 'Возобновить приём', exact: true }).click()
  await expect(page.locator('.topbar .place-badge')).toHaveText('Приём открыт')
  await expect(page.getByText('Уфа, ул. Заки Валиди, 32', { exact: true }).last()).toBeVisible()
})

test('manager creates, edits, sets a separate password and disables staff', async ({ page }) => {
  const api = await fixture(page)
  await login(page)
  await createForm(page)
  await expect(page.getByRole('heading', { name: 'Карточка сотрудника' })).toBeVisible()
  await page.getByLabel('Имя сотрудника', { exact: true }).fill('Повар после обновления')
  await page.getByRole('button', { name: 'Сохранить данные' }).click()
  await expect(page.getByText('Данные сотрудника сохранены.', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Задать новый пароль' }).click()
  await page.getByLabel('Новый пароль', { exact: true }).fill('New-memory-secret-123')
  await page.getByRole('button', { name: 'Сохранить новый пароль' }).click()
  await expect(page.getByText(/Новый пароль сохранён/)).toBeVisible()
  expect(api.writes.filter((write) => 'password' in write.body).at(-1)?.body).toEqual({
    password: 'New-memory-secret-123',
  })
  await page.getByRole('button', { name: 'Отключить сотрудника' }).click()
  await page.getByRole('dialog').getByRole('button', { name: 'Отключить', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Восстановить доступ' })).toBeVisible()
  expect(api.employees.find((employee) => employee.id === 10)?.is_active).toBe(false)
  expect(
    await page.evaluate(() => JSON.stringify({ ...sessionStorage, ...localStorage })),
  ).not.toMatch(/Only-in-memory|New-memory-secret/)
})

test('lost create response is verified without a duplicate POST', async ({ page }) => {
  const api = await fixture(page, { loseCreate: true })
  await login(page)
  await createForm(page, 'lost_reply')
  await expect(page.getByRole('link', { name: 'Открыть найденного сотрудника' })).toBeVisible()
  expect(api.writes.filter((write) => write.path.endsWith('/employees'))).toHaveLength(1)
  await page.reload()
  await expect(page.getByRole('button', { name: 'Проверить состояние', exact: true })).toBeVisible()
  expect(api.writes.filter((write) => write.path.endsWith('/employees'))).toHaveLength(1)
  expect(
    await page.evaluate(() => JSON.stringify({ ...sessionStorage, ...localStorage })),
  ).not.toContain('Only-in-memory')
})

test('role revocation removes manager data and a cook cannot open a manager route', async ({
  page,
}) => {
  const api = await fixture(page)
  await page.clock.install()
  await login(page)
  await page.getByRole('link', { name: 'Сотрудники', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Сотрудники', exact: true })).toBeVisible()
  api.actor.role = 'COOK'
  await page.clock.fastForward(31_000)
  await expect(page.getByRole('heading', { name: /^Кухня/ })).toBeVisible()
  await expect(page.getByRole('link', { name: 'Сотрудники', exact: true })).toHaveCount(0)
  await expect(
    page.getByText('Роль изменилась. Войдите снова, чтобы обновить доступ.'),
  ).toBeVisible()
  await page.goto('/employees')
  await expect(page.getByRole('heading', { name: /^Кухня/ })).toBeVisible()
  expect(api.writes).toHaveLength(0)
})

test('manager pages retain the layout at phone and desktop sizes', async ({ page }) => {
  await fixture(page)
  await login(page)
  for (const path of ['/place', '/employees', '/employees/new']) {
    await page.goto(path)
    await expect(page.locator('h1')).toBeVisible()
    for (const width of [320, 360, 768, 1024, 1280]) {
      await page.setViewportSize({ width, height: 900 })
      expect(
        await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth),
        `${path} overflow at ${width}`,
      ).toBe(true)
    }
  }
  await page.screenshot({ path: 'test-results/employees-desktop.png', fullPage: true })
  await page.setViewportSize({ width: 360, height: 900 })
  await page.screenshot({ path: 'test-results/employees-mobile.png', fullPage: true })
})

test('manager updates, resolves conflict, and clears place coordinates', async ({ page }) => {
  const api = await fixture(page)
  await login(page)
  await page.getByRole('link', { name: 'Точка', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Координаты точки' })).toBeVisible()

  await page.getByLabel('Широта', { exact: true }).fill('54.735147')
  await page.getByLabel('Долгота', { exact: true }).fill('55.958727')
  await page.getByRole('button', { name: 'Сохранить координаты' }).click()
  await expect(page.getByText('Координаты точки сохранены.')).toBeVisible()
  expect(api.writes.find((write) => write.path.endsWith('/coordinates'))?.body).toEqual({
    coordinates: { latitude: 54.735147, longitude: 55.958727 },
    expected_coordinates: { latitude: 54.72614, longitude: 55.94726 },
  })

  // Simulate concurrent coordinate change on server before save
  api.conflictCoordinatesOnce()
  await page.getByLabel('Широта', { exact: true }).fill('54.740000')
  await page.getByRole('button', { name: 'Сохранить координаты' }).click()
  await expect(page.getByText(/Сейчас на сервере: 54\.700000, 55\.900000/)).toBeVisible()
  await page.getByRole('button', { name: 'Оставить мои значения' }).click()
  await page.getByRole('button', { name: 'Сохранить координаты' }).click()
  await expect(page.getByText('Координаты точки сохранены.')).toBeVisible()

  // Clear coordinates with conflict, then confirm reset
  api.conflictCoordinatesOnce()
  await page.getByRole('button', { name: 'Сбросить координаты' }).click()
  await expect(page.getByText(/Сейчас на сервере: 54\.700000, 55\.900000/)).toBeVisible()
  await page.getByRole('button', { name: 'Оставить мои значения' }).click()
  await page.getByRole('button', { name: 'Сохранить координаты' }).click()
  await expect(page.getByText('Координаты точки сброшены.')).toBeVisible()
  await expect(page.getByText('Координаты не указаны')).toBeVisible()
})

test('manager can choose coordinates on the map and save them separately', async ({ page }) => {
  const api = await fixture(page)
  const tile = Buffer.from('R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7', 'base64')
  const yandexTiles = 'https://tiles.api-maps.yandex.ru/v1/tiles/**'
  await page.route(yandexTiles, (route) => route.fulfill({ contentType: 'image/gif', body: tile }))
  await page.setViewportSize({ width: 360, height: 840 })
  await login(page)
  await page.getByRole('link', { name: 'Точка', exact: true }).click()

  const openMap = page.getByRole('button', { name: 'Выбрать на карте' })
  const dialog = page.getByRole('dialog', { name: 'Выбор координат на карте' })
  const map = dialog.getByRole('region', { name: 'Карта для выбора координат' })
  const status = dialog.getByRole('status')
  const latitude = page.getByLabel('Широта', { exact: true })
  const longitude = page.getByLabel('Долгота', { exact: true })
  const saved = '54.726140, 55.947260'

  const tileRequest = page.waitForRequest(yandexTiles)
  await openMap.click()
  const tileParams = new URL((await tileRequest).url()).searchParams
  expect(tileParams.get('projection')).toBe('web_mercator')
  expect(tileParams.get('apikey')).toBe('playwright-tiles-key')
  await expect(dialog.getByAltText('Выбранная точка')).toBeVisible()
  await expect(dialog.getByRole('link', { name: 'Яндекс Карты' })).toBeVisible()
  await expect(dialog.getByRole('button', { name: 'Выбрать центр' })).toBeEnabled()
  await expect(status).toHaveText(saved)
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)

  await map.click({ position: { x: 90, y: 120 } })
  await expect(status).not.toHaveText(saved)
  await dialog.getByRole('button', { name: 'Отмена', exact: true }).click()
  await expect(latitude).toHaveValue('54.726140')

  await openMap.click()
  await expect(dialog.getByRole('button', { name: 'Выбрать центр' })).toBeEnabled()
  await map.click({ position: { x: 90, y: 120 } })
  await expect(status).not.toHaveText(saved)
  const [pickedLatitude, pickedLongitude] = (await status.innerText()).split(', ')
  await dialog.getByRole('button', { name: 'Подставить координаты' }).click()
  await expect(latitude).toHaveValue(pickedLatitude!)
  await expect(longitude).toHaveValue(pickedLongitude!)
  expect(api.writes).toHaveLength(0)

  await page.getByRole('button', { name: 'Сохранить координаты' }).click()
  await expect(page.getByText('Координаты точки сохранены.')).toBeVisible()
  expect(api.writes.find(({ path }) => path.endsWith('/coordinates'))?.body).toEqual({
    coordinates: { latitude: Number(pickedLatitude), longitude: Number(pickedLongitude) },
    expected_coordinates: demoPlaces[0]!.coordinates,
  })
})

test('manager can switch to OpenStreetMap when Yandex is unavailable', async ({ page }) => {
  const api = await fixture(page)
  const tile = Buffer.from('R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7', 'base64')
  await page.route('https://tiles.api-maps.yandex.ru/v1/tiles/**', (route) =>
    route.fulfill({ status: 403, body: 'Invalid api key' }),
  )
  await page.route('https://tile.openstreetmap.org/**', (route) =>
    route.fulfill({ contentType: 'image/gif', body: tile }),
  )
  await page.setViewportSize({ width: 360, height: 840 })
  await login(page)
  await page.getByRole('link', { name: 'Точка', exact: true }).click()

  const openMap = page.getByRole('button', { name: 'Выбрать на карте' })
  const dialog = page.getByRole('dialog', { name: 'Выбор координат на карте' })
  const switchToOsm = dialog.getByRole('button', { name: 'Включить OpenStreetMap' })
  const switchToYandex = dialog.getByRole('button', { name: 'Включить Яндекс Карты' })
  const unavailable = dialog.getByText('Яндекс Карты недоступны.', { exact: false })
  const selectCenter = dialog.getByRole('button', { name: 'Выбрать центр' })
  const summary = dialog.locator('.map-selection').getByRole('status')

  await openMap.click()
  await expect(unavailable).toBeVisible()
  const zoomedYandex = page.waitForRequest((request) => {
    const url = new URL(request.url())
    return url.hostname === 'tiles.api-maps.yandex.ru' && url.searchParams.get('z') === '17'
  })
  await dialog.getByRole('button', { name: 'Приблизить' }).click()
  await zoomedYandex
  const osmTile = page.waitForRequest('https://tile.openstreetmap.org/17/**')
  await switchToOsm.click()
  await osmTile
  await expect(selectCenter).toBeEnabled()
  await expect(dialog.getByRole('link', { name: 'OpenStreetMap' })).toBeVisible()
  await expect(dialog.getByRole('link', { name: 'Яндекс Карты' })).toHaveCount(0)
  await expect(summary).toHaveText('54.726140, 55.947260')
  await dialog.getByRole('region', { name: 'Карта для выбора координат' }).click({
    position: { x: 90, y: 120 },
  })
  await expect(summary).not.toHaveText('54.726140, 55.947260')
  const picked = await summary.innerText()

  await switchToYandex.click()
  await expect(unavailable).toBeVisible()
  await expect(summary).toHaveText(picked)
  await switchToOsm.click()
  await expect(selectCenter).toBeEnabled()
  await expect(summary).toHaveText(picked)
  expect(api.writes).toHaveLength(0)

  await dialog.getByRole('button', { name: 'Отмена', exact: true }).click()
  await page.reload()
  await openMap.click()
  await expect(switchToYandex).toBeVisible()
  await expect(selectCenter).toBeEnabled()
})
