import { expect, test, type Page } from '@playwright/test'
import { createDemoMenu, demoPlaces } from '../../src/mocks/fixtures'
import { employeeFixture, tokenFixture } from '../../src/shared/api/fixtures.test-support'
import type { StopListUpdate } from '../../src/shared/api/models'

const dishName = 'Шаурма классическая'
const dishLabel = `Блюдо «${dishName}»`
const cheeseLabel = `Добавка «Сыр» к блюду «${dishName}»`

function createPoint() {
  return {
    menu: createDemoMenu().filter((item) => item.place_id === 1),
    posts: [] as StopListUpdate[],
    reads: 0,
    managementReads: 0,
    failRead: false,
    reply: 'ok' as 'ok' | 'refused' | 'lost' | 'unknown',
  }
}

async function openList(
  page: Page,
  point: ReturnType<typeof createPoint>,
  role: 'COOK' | 'MANAGER' = 'COOK',
) {
  const username = role.toLowerCase()
  const actor = employeeFixture({ username, role })
  const token = tokenFixture({ sub: username, role })
  let loggedIn = false
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const json = (body: unknown, status = 200) => route.fulfill({ json: body, status })
    const refuse = (status: number, code: string) =>
      json(
        {
          status,
          code,
          error: 'Error',
          message: 'Refused',
          path,
          timestamp: new Date().toISOString(),
        },
        status,
      )
    if (path.endsWith('/auth/login')) {
      loggedIn = true
      return json(token)
    }
    if (path.endsWith('/auth/refresh'))
      return loggedIn ? json(token) : refuse(401, 'AUTHENTICATION_FAILED')
    if (path.endsWith('/places/1')) return json(demoPlaces[0])
    if (request.headers().authorization !== `Bearer ${token.access_token}`)
      return refuse(401, 'AUTHENTICATION_FAILED')
    if (path.endsWith('/auth/me')) return json(actor)
    if (path.endsWith('/kitchen/orders')) return json([])
    if (path.endsWith('/places/1/status'))
      return json({ ...demoPlaces[0], place_id: 1, paused_until: null })
    if (path.endsWith('/places/1/menu')) {
      point.managementReads++
      return role === 'MANAGER' ? json(point.menu) : refuse(403, 'ACCESS_DENIED')
    }
    if (path !== '/api/v1/business/places/1/stop-list') return refuse(404, 'RESOURCE_NOT_FOUND')
    if (request.method() === 'GET') {
      point.reads++
      if (point.failRead) return refuse(503, 'INTERNAL_ERROR')
      return json(point.menu.filter((dish) => !dish.is_archived))
    }
    expect(request.method()).toBe('POST')
    const body = request.postDataJSON() as StopListUpdate
    point.posts.push(body)
    if (point.reply === 'refused') return refuse(404, 'RESOURCE_NOT_FOUND')
    if (point.reply === 'unknown') return route.abort('failed')
    for (const change of body.items) {
      const positions =
        change.type === 'MENU_ITEM' ? point.menu : point.menu.flatMap((dish) => dish.modifiers)
      const position = positions.find((item) => item.id === change.id)
      if (!position) return refuse(404, 'RESOURCE_NOT_FOUND')
      position.is_available = change.is_available
    }
    if (point.reply === 'lost') return route.abort('failed')
    return json({ place_id: 1, items: body.items, updated_at: new Date().toISOString() })
  })

  await page.goto('/stop-list')
  await page.getByLabel('Логин', { exact: true }).fill(username)
  await page.getByLabel('Пароль', { exact: true }).fill('demo1234')
  await page.getByRole('button', { name: 'Войти', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Стоп-лист', exact: true })).toBeVisible()
  return {
    dish: page.getByRole('switch', { name: dishLabel }),
    cheese: page.getByRole('switch', { name: cheeseLabel }),
    unavailable: page.getByRole('button', { name: /^Недоступные/ }),
    refresh: page.getByRole('button', { name: 'Обновить', exact: true }),
  }
}

test('cook filters options, changes availability by keyboard and keeps focus on mobile', async ({
  page,
}) => {
  await page.setViewportSize({ width: 360, height: 740 })
  const point = createPoint()
  const { dish, cheese, unavailable } = await openList(page, point)
  await expect(cheese).toBeChecked()
  await expect(page.getByRole('link', { name: 'Меню', exact: true })).toHaveCount(0)
  await expect(unavailable).toHaveAccessibleName('Недоступные 1')
  const search = page.getByRole('searchbox', { name: 'Поиск по стоп-листу' })
  await search.fill('ЧЕСНОЧНОГО')
  await expect(dish).toBeVisible()
  await expect(page.getByRole('switch')).toHaveCount(2)
  await expect(
    page.getByRole('switch', { name: /Исключение «Без чесночного соуса»/ }),
  ).toBeChecked()
  await search.fill('неизвестный')
  await expect(page.getByRole('heading', { name: 'Ничего не найдено' })).toBeVisible()
  await page.getByRole('button', { name: 'Сбросить поиск' }).click()
  await expect(search).toBeFocused()

  await cheese.press('Space')
  await expect(cheese).not.toBeChecked()
  await expect(dish).toBeChecked()
  await expect(unavailable).toHaveAccessibleName('Недоступные 2')
  await unavailable.click()
  await expect(page.getByRole('article', { name: dishName }).getByRole('switch')).toHaveCount(2)
  await cheese.press('Enter')
  await expect(cheese).toHaveCount(0)
  const potato = page.getByRole('switch', { name: /Блюдо «Картофель/ })
  await expect(potato).toBeFocused()
  await potato.press('Space')
  await expect(page.getByText('Недоступных позиций нет')).toBeVisible()
  await expect(unavailable).toBeFocused()
  expect(point.posts).toEqual([
    { items: [{ type: 'MODIFIER', id: 101, is_available: false }] },
    { items: [{ type: 'MODIFIER', id: 101, is_available: true }] },
    { items: [{ type: 'MENU_ITEM', id: 7, is_available: true }] },
  ])
  expect(point.managementReads).toBe(0)
})

test('manager sees changes from a cook without losing an unfinished menu edit', async ({
  page,
  browser,
}) => {
  // Two independent browser sessions run the complete login and profile flow.
  test.slow()
  const point = createPoint()
  await page.clock.install()
  const { dish } = await openList(page, point, 'MANAGER')
  await expect(dish).toBeChecked()
  await page.getByRole('link', { name: 'Меню', exact: true }).click()
  await page.getByRole('link', { name: `Редактировать: ${dishName}`, exact: true }).click()
  const name = page.getByLabel('Название блюда')
  await name.fill('Несохранённое название')
  const cook = await browser.newPage()
  try {
    const kitchen = await openList(cook, point)
    await kitchen.dish.click()
    await expect(kitchen.dish).not.toBeChecked()
    await expect(kitchen.cheese).toBeChecked()
    await kitchen.cheese.click()
    await expect(kitchen.cheese).not.toBeChecked()
    await page.clock.fastForward(31_000)
    await expect(page.getByText('В стоп-листе', { exact: true })).toHaveCount(2)
    await expect(name).toHaveValue('Несохранённое название')
  } finally {
    await cook.close()
  }
})

test('lost reply confirms current availability by reading without a second POST', async ({
  page,
}) => {
  const point = createPoint()
  point.reply = 'lost'
  const { dish, cheese } = await openList(page, point)
  await dish.click()
  await expect(dish).not.toBeChecked()
  await expect(cheese).toBeChecked()
  await expect(page.getByText(/Доступность .* проверена/)).toBeVisible()
  await expect(dish).toBeEnabled()
  expect(point.posts).toHaveLength(1)
})

test('uncertain result blocks changes until the employee reviews fresh data', async ({ page }) => {
  const point = createPoint()
  point.reply = 'unknown'
  const { dish, cheese } = await openList(page, point)
  await dish.click()
  await expect(page.getByText('Результат изменения требует проверки')).toBeVisible()
  await expect(cheese).toBeDisabled()
  await expect(dish).toBeChecked()
  const proceed = page.getByRole('button', { name: 'Продолжить с текущими данными' })
  await expect(proceed).toBeEnabled({ timeout: 10_000 })
  await proceed.click()
  await expect(dish).toBeEnabled()
  await expect(dish).toBeChecked()
  expect(point.posts).toHaveLength(1)
})

test('failed reads and offline mode block changes, documented refusal keeps the old flag', async ({
  page,
}) => {
  const point = createPoint()
  point.failRead = true
  const { dish, refresh } = await openList(page, point)
  await expect(page.getByRole('alert')).toContainText('Сервер временно недоступен')
  await expect(page.getByText('В меню пока нет активных блюд')).toHaveCount(0)
  point.failRead = false
  await refresh.click()
  await expect(dish).toBeChecked()
  await page.context().setOffline(true)
  await expect(dish).toBeDisabled()
  await page.context().setOffline(false)
  await expect(dish).toBeEnabled()
  point.reply = 'refused'
  await dish.click()
  await expect(page.getByRole('article', { name: dishName }).getByRole('alert')).toContainText(
    'не найдена',
  )
  await expect(dish).toBeChecked()
  await refresh.click()
  await expect(page.getByRole('article', { name: dishName }).getByRole('alert')).toHaveCount(0)
  expect(point.posts).toHaveLength(1)
})

test('manager polls only the open list and mobile navigation fits narrow screens', async ({
  page,
}) => {
  await page.clock.install()
  const point = createPoint()
  const { dish } = await openList(page, point, 'MANAGER')
  await expect(dish).toBeChecked()
  point.menu[0]!.is_available = false
  await page.clock.fastForward(16_000)
  await expect(dish).not.toBeChecked()
  expect(point.posts).toHaveLength(0)
  for (const width of [1280, 1024, 768, 390, 360, 320]) {
    await page.setViewportSize({ width, height: 800 })
    await expect(page.getByRole('link', { name: 'Стоп-лист', exact: true })).toBeVisible()
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
      width,
    )
  }
  await page.getByRole('link', { name: 'Кухня', exact: true }).click()
  await expect(page.getByRole('heading', { name: /^Кухня/ })).toBeVisible()
  const readCount = point.reads
  await page.clock.fastForward(16_000)
  expect(point.reads).toBe(readCount)
})
