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
    name: place.name,
    opening_time: place.opening_time,
    closing_time: place.closing_time,
    status: place.status,
    paused_until: place.paused_until ?? null,
  })
  const issued = Math.floor(Date.now() / 1000)
  const token = `${btoa('{}')}.${Buffer.from(
    JSON.stringify({
      employee_id: actor.id,
      place_id: 1,
      role: actor.role,
      full_name: actor.full_name,
      sub: actor.username,
      iat: issued,
      exp: issued + 3600,
    }),
  ).toString('base64url')}.test`
  const writes: { path: string; body: Record<string, unknown> }[] = []
  let failProfile = false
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
    if (path.endsWith('/auth/login'))
      return json({ access_token: token, token_type: 'Bearer', expires_in: 3600 })
    if (path.endsWith('/places/1')) return json(place)
    if (request.headers().authorization !== `Bearer ${token}`)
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
