// @vitest-environment node
import { afterAll, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { setupServer } from 'msw/node'
import * as fixtures from '../../src/mocks/fixtures'
import { createMockApi } from '../../src/mocks/handlers'
import type { components } from '../../src/shared/api/generated/business'

type KitchenOrder = components['schemas']['KitchenOrder']
type TokenResponse = components['schemas']['TokenResponse']
type Employee = components['schemas']['EmployeeDTO']
type ManagedPlace = components['schemas']['ManagedPlaceResponse']
type MenuItem = components['schemas']['MenuItem']

const initialTime = Date.UTC(2026, 10, 11, 9, 0)
let serverTime = initialTime
const api = createMockApi({ now: () => serverTime, latency: 0 })
const server = setupServer(...api.handlers)
const baseUrl = 'http://localhost/api/v1'

async function request(path: string, token?: string, body?: unknown, method?: string) {
  const headers: Record<string, string> = {}
  if (token) headers.Authorization = `Bearer ${token}`
  if (body !== undefined) headers['Content-Type'] = 'application/json'
  return fetch(`${baseUrl}${path}`, {
    method: method ?? (body === undefined ? 'GET' : 'PATCH'),
    headers,
    ...(body === undefined ? {} : { body: JSON.stringify(body) }),
  })
}

async function login(username = 'cook', password = 'demo1234') {
  return fetch(`${baseUrl}/business/auth/login`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ username, password }),
  })
}

async function token(username = 'cook') {
  const response = await login(username)
  const body = (await response.json()) as TokenResponse
  return body.access_token
}

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterAll(() => server.close())
beforeEach(() => {
  serverTime = initialTime
  api.reset()
  server.resetHandlers()
})

describe('updated business demo contract', () => {
  it('creates staff with 201, no secrets and globally reserved usernames', async () => {
    const manager = await token('manager')
    const body = {
      username: 'new_cook',
      full_name: 'Новый повар 🌯',
      password: ' пароль ',
      role: 'COOK',
    }
    const created = await request('/business/places/1/employees', manager, body, 'POST')
    expect(created.status).toBe(201)
    const employee = (await created.json()) as Employee
    expect(employee).toMatchObject({ username: body.username, is_active: true, place_id: 1 })
    expect(employee).not.toHaveProperty('password')
    expect(employee).not.toHaveProperty('password_hash')
    expect(created.headers.get('Location')).toBe(
      `/api/v1/business/places/1/employees/${employee.id}`,
    )
    expect((await login(body.username, body.password)).status).toBe(200)
    expect(
      (
        await request(
          '/business/places/1/employees',
          manager,
          { ...body, username: 'manager_2' },
          'POST',
        )
      ).status,
    ).toBe(409)
    expect(
      (await request(`/business/places/1/employees/${employee.id}`, manager, { is_active: false }))
        .status,
    ).toBe(200)
    expect((await login(body.username, body.password)).status).toBe(401)
    expect((await request('/business/places/1/employees', manager, body, 'POST')).status).toBe(409)
  })

  it('uses current roles for staff while preserving already issued JWT claims', async () => {
    const manager = await token('manager')
    await request('/business/places/1/employees/1', manager, { role: 'MANAGER' })
    const promoted = await token('cook')
    await request('/business/places/1/employees/1', manager, { role: 'COOK' })
    expect(await (await request('/business/auth/me', promoted)).json()).toMatchObject({
      role: 'COOK',
    })
    expect((await request('/business/places/1/employees', promoted)).status).toBe(403)
    expect((await request('/business/places/1/status', promoted)).status).toBe(403)
    await request('/business/places/1/employees/1', manager, { is_active: false })
    expect((await request('/business/auth/me', promoted)).status).toBe(401)
    expect((await request('/business/places/1/employees', promoted)).status).toBe(401)
  })

  it('rejects self lockout atomically and validates partial staff changes', async () => {
    const manager = await token('manager')
    const denied = await request('/business/places/1/employees/2', manager, {
      full_name: 'Не сохранить',
      role: 'COOK',
    })
    expect(denied.status).toBe(409)
    expect(await denied.json()).toMatchObject({ code: 'EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED' })
    expect(await (await request('/business/auth/me', manager)).json()).toMatchObject({
      full_name: 'Мария Волкова',
    })
    for (const body of [
      {},
      { full_name: null },
      { username: 'rename' },
      { full_name: '\ud800' },
      { full_name: 'A\0B' },
      { password: '🌯'.repeat(65) },
    ])
      expect((await request('/business/places/1/employees/1', manager, body)).status).toBe(400)
    expect((await request('/business/places/2/employees', manager)).status).toBe(403)
    expect((await request('/business/places/1/employees', await token('cook'))).status).toBe(403)
  })

  it('reconciles a lost create response using the reserved username', async () => {
    const manager = await token('manager')
    api.failNext('lost-response')
    await expect(
      request(
        '/business/places/1/employees',
        manager,
        {
          username: 'lost_reply',
          full_name: 'Повар',
          password: 'demo1234',
          role: 'COOK',
        },
        'POST',
      ),
    ).rejects.toThrow()
    const staff = (await (
      await request('/business/places/1/employees', manager)
    ).json()) as Employee[]
    expect(staff.filter((employee) => employee.username === 'lost_reply')).toHaveLength(1)
  })

  it('recalculates pauses and schedules on its server clock without changing orders', async () => {
    const manager = await token('manager')
    const getPlace = async () =>
      (await (await request('/business/places/1/status', manager)).json()) as ManagedPlace
    const before = await (await request('/kitchen/orders/107', manager)).json()
    expect((await getPlace()).status).toBe('OPEN')
    expect((await request('/business/places/1/pause', manager, {}, 'POST')).status).toBe(200)
    expect((await getPlace()).status).toBe('PAUSED')
    const changed = await request('/business/places/1/schedule', manager, { closing_time: '13:00' })
    expect(await changed.json()).toMatchObject({
      status: 'CLOSED',
      paused_until: null,
      closing_time: '13:00',
    })
    await request('/business/places/1/schedule', manager, { closing_time: '22:00' })
    expect((await getPlace()).status).toBe('OPEN')
    expect(
      (await request('/business/places/1/schedule', manager, { opening_time: '22:00' })).status,
    ).toBe(400)
    expect((await getPlace()).opening_time).toBe('10:00')
    await request('/business/places/1/pause', manager, { pause_minutes: 1 }, 'POST')
    serverTime += 60_000
    expect((await getPlace()).status).toBe('OPEN')
    expect(await (await request('/kitchen/orders/107', manager)).json()).toEqual(before)
  })
})

describe('demo stop list', () => {
  const path = '/business/places/1/stop-list'
  const menuPath = '/business/places/1/menu'
  const dish = { type: 'MENU_ITEM', id: 1, is_available: false }
  const modifier = { type: 'MODIFIER', id: 101, is_available: false }
  const read = async (access: string, url = path) => {
    const response = await request(url, access)
    expect(response.status).toBe(200)
    return (await response.json()) as MenuItem[]
  }

  it('shares the menu across roles and updates dish and modifier flags independently', async () => {
    const cook = await token()
    const manager = await token('manager')
    const before = await read(cook)
    expect(before.map((item) => item.id)).toEqual([1, 2, 3, 6, 7])
    expect(before.at(-1)).toMatchObject({
      is_available: false,
      modifiers: [{ is_available: true }],
    })
    const order = await (await request('/kitchen/orders/107', cook)).json()
    const body = { items: [modifier, dish] }
    const saved = await request(path, cook, body, 'POST')
    expect(saved.status).toBe(200)
    expect(await saved.json()).toEqual({
      place_id: 1,
      updated_at: new Date(serverTime).toISOString(),
      ...body,
    })
    const menu = await read(manager, menuPath)
    expect(menu).toEqual(await read(cook))
    expect(menu[0]).toMatchObject({
      is_available: false,
      modifiers: [{ is_available: false }, { is_available: true }, { is_available: true }],
    })
    const restoreDish = { items: [{ ...dish, is_available: true }] }
    const restored = await request(path, manager, restoreDish, 'POST')
    expect(restored.status).toBe(200)
    const [item] = await read(cook)
    expect(item?.is_available).toBe(true)
    expect(item?.modifiers[0]?.is_available).toBe(false)
    expect(await (await request('/kitchen/orders/107', cook)).json()).toEqual(order)
  })

  it('sorts both levels and distinguishes a dish and modifier with the same id', async () => {
    const menu = fixtures.createDemoMenu()
    const item = menu[0]!
    item.modifiers[0]!.id = item.id
    item.modifiers.reverse()
    vi.spyOn(fixtures, 'createDemoMenu').mockReturnValueOnce(menu.reverse())
    api.reset()
    const cook = await token()
    const items = [dish, { ...modifier, id: dish.id, is_available: true }]
    expect((await request(path, cook, { items }, 'POST')).status).toBe(200)
    const result = await read(cook)
    expect(result.map((entry) => entry.id)).toEqual([1, 2, 3, 6, 7])
    expect(result[0]?.is_available).toBe(false)
    expect(result[0]?.modifiers.map((entry) => entry.id)).toEqual([1, 102, 103])
    expect(result[0]?.modifiers[0]?.is_available).toBe(true)
  })

  it('hides archived dishes and keeps their availability independent of archiving', async () => {
    const manager = await token('manager_2')
    const cook = await token('cook_2')
    const stopList = '/business/places/2/stop-list'
    const menu = '/business/places/2/menu'
    await request(`${menu}/11`, manager, { is_archived: true })
    expect(await read(cook, stopList)).toEqual([])
    const items = [{ ...dish, id: 11 }, { ...modifier, id: 201 }]
    expect((await request(stopList, cook, { items }, 'POST')).status).toBe(200)
    expect(await read(cook, stopList)).toEqual([])
    expect(await read(manager, menu)).toMatchObject([
      { is_archived: true, is_available: false, modifiers: [{ is_available: false }] },
    ])
    await request(`${menu}/11`, manager, { is_archived: false })
    expect(await read(cook, stopList)).toMatchObject([
      { is_archived: false, is_available: false, modifiers: [{ is_available: false }] },
    ])
  })

  it('checks active staff and place access and restricts menu management to managers', async () => {
    const cook = await token()
    const manager = await token('manager')
    expect((await request(menuPath, cook)).status).toBe(403)
    expect((await request('/business/places/1e0/stop-list', cook)).status).toBe(400)
    for (const body of [undefined, { items: [dish] }]) {
      const method = body ? 'POST' : 'GET'
      expect((await request(path, undefined, body, method)).status).toBe(401)
      for (const access of [cook, manager]) {
        const foreign = await request('/business/places/999/stop-list', access, body, method)
        expect(foreign.status).toBe(403)
      }
    }
    await request('/business/places/1/employees/1', manager, { is_active: false })
    expect((await request(path, cook)).status).toBe(401)
    expect((await request(path, cook, { items: [dish] }, 'POST')).status).toBe(401)
  })

  it('rejects invalid batches and never saves only part of a change', async () => {
    const cook = await token()
    const initial = await read(cook)
    for (const items of [
      [],
      [dish, null],
      [dish, { ...dish, is_available: true }],
      [dish, { ...modifier, id: 0 }],
      [dish, { ...modifier, id: 1.5 }],
      [dish, { ...modifier, id: '101' }],
      [dish, { ...modifier, type: 'ADDON' }],
      [dish, { ...modifier, is_available: 'false' }],
    ]) {
      const response = await request(path, cook, { items }, 'POST')
      expect(response.status).toBe(400)
      expect(await response.json()).toMatchObject({ code: 'VALIDATION_ERROR' })
    }
    for (const [invalidItem, status, code] of [
      [{ ...dish, id: 11 }, 403, 'ACCESS_DENIED'],
      [{ ...modifier, id: 201 }, 403, 'ACCESS_DENIED'],
      [{ ...dish, id: 999 }, 404, 'RESOURCE_NOT_FOUND'],
      [{ ...modifier, id: 999 }, 404, 'RESOURCE_NOT_FOUND'],
    ] as const) {
      const response = await request(path, cook, { items: [dish, modifier, invalidItem] }, 'POST')
      expect(response.status).toBe(status)
      expect(await response.json()).toMatchObject({ code })
    }
    expect(await read(cook)).toEqual(initial)
  })

  it('preserves a committed change when the response is lost', async () => {
    const cook = await token()
    api.failNext('lost-response')
    await expect(request(path, cook, { items: [dish] }, 'POST')).rejects.toThrow()
    expect((await read(cook))[0]?.is_available).toBe(false)
  })
})

describe('demo server contract', () => {
  it('uses real login validation and expires sessions on its clock', async () => {
    expect((await login('cook', '')).status).toBe(400)
    expect((await login('cook', '\ud800')).status).toBe(400)
    expect((await login('cook', '🌯'.repeat(65))).status).toBe(401)
    expect((await login('cook', 'wrong')).status).toBe(401)
    expect((await request('/kitchen/orders?place_id=1')).status).toBe(401)
    const accessToken = await token()
    expect((await request('/kitchen/orders?place_id=1', accessToken)).status).toBe(200)
    serverTime += 900_000
    expect((await request('/kitchen/orders?place_id=1', accessToken)).status).toBe(401)
  })

  it('isolates queues and details for both employee roles', async () => {
    const cookToken = await token()
    const managerToken = await token('manager_2')
    expect((await request('/kitchen/orders?place_id=2', cookToken)).status).toBe(403)
    expect((await request('/kitchen/orders/201', cookToken)).status).toBe(403)
    const response = await request('/kitchen/orders?place_id=2', managerToken)
    const orders = (await response.json()) as KitchenOrder[]
    expect(orders.length).toBeGreaterThan(0)
    expect(orders.every((order) => order.place_id === 2)).toBe(true)
    expect((await request('/kitchen/orders/9999', cookToken)).status).toBe(404)
    expect((await request('/business/places/1')).status).toBe(200)
  })

  it('keeps snapshot lines distinct and orders sorted by creation time', async () => {
    const accessToken = await token()
    const response = await request('/kitchen/orders?place_id=1', accessToken)
    const orders = (await response.json()) as KitchenOrder[]
    expect(orders.map((order) => order.order_id)).toEqual([104, 105, 106, 107, 108, 109, 110, 111])
    const order = orders.find((entry) => entry.order_id === 107)!
    expect(order.items).toHaveLength(2)
    expect(order.items[0]?.menu_item_id).toBe(order.items[1]?.menu_item_id)
    expect(order.items[0]?.modifiers_snapshot).not.toEqual(order.items[1]?.modifiers_snapshot)
    expect(orders.some((entry) => entry.items.some((item) => item.menu_item_id === null))).toBe(
      true,
    )
    expect(
      orders.some((entry) => entry.items.some((item) => item.modifiers_snapshot === null)),
    ).toBe(true)
  })

  it('only advances one step, then removes completed orders from the queue but retains details', async () => {
    const accessToken = await token()
    expect(
      (await request('/kitchen/orders/107/status', accessToken, { status: 'READY' })).status,
    ).toBe(409)
    const before = (await (
      await request('/kitchen/orders/107', accessToken)
    ).json()) as KitchenOrder
    for (const status of ['COOKING', 'READY', 'COMPLETED']) {
      serverTime += 1000
      expect((await request('/kitchen/orders/107/status', accessToken, { status })).status).toBe(
        200,
      )
    }
    const queue = (await (
      await request('/kitchen/orders?place_id=1', accessToken)
    ).json()) as KitchenOrder[]
    expect(queue.some((order) => order.order_id === 107)).toBe(false)
    const completed = (await (
      await request('/kitchen/orders/107', accessToken)
    ).json()) as KitchenOrder
    expect(completed.status).toBe('COMPLETED')
    expect(completed.completed_at).not.toBeNull()
    expect(completed.items).toEqual(before.items)
    expect(
      (await request('/kitchen/orders/107/status', accessToken, { status: 'COMPLETED' })).status,
    ).toBe(409)
  })

  it('validates cancellation fields and counts Unicode code points', async () => {
    const accessToken = await token()
    expect(
      (
        await request('/kitchen/orders/107/status', accessToken, {
          status: 'COOKING',
          cancellation_comment: null,
        })
      ).status,
    ).toBe(400)
    expect(
      (await request('/kitchen/orders/107/status', accessToken, { status: 'CANCELLED' })).status,
    ).toBe(400)
    expect(
      (
        await request('/kitchen/orders/105/status', accessToken, {
          status: 'CANCELLED',
          cancellation_reason: 'CLIENT_CANCELLED',
        })
      ).status,
    ).toBe(409)
    expect(
      (
        await request('/kitchen/orders/107/status', accessToken, {
          status: 'CANCELLED',
          cancellation_reason: 'CLIENT_CANCELLED',
          cancellation_comment: '🌯'.repeat(501),
        })
      ).status,
    ).toBe(400)
    const response = await request('/kitchen/orders/107/status', accessToken, {
      status: 'CANCELLED',
      cancellation_reason: 'CLIENT_CANCELLED',
      cancellation_comment: '🌯'.repeat(500),
    })
    expect(response.status).toBe(200)
    const cancelled = (await response.json()) as KitchenOrder
    expect(cancelled.cancellation_comment).toBe('🌯'.repeat(500))
    expect(cancelled.cancelled_at).not.toBeNull()
    const queue = (await (
      await request('/kitchen/orders?place_id=1', accessToken)
    ).json()) as KitchenOrder[]
    expect(queue.some((order) => order.order_id === 107)).toBe(false)
  })

  it('allows no-show cancellation exactly 30 minutes after ready_at', async () => {
    const accessToken = await token()
    const order = (await (await request('/kitchen/orders/106', accessToken)).json()) as KitchenOrder
    serverTime = Date.parse(order.ready_at!) + 30 * 60_000 - 1
    const freshToken = await token()
    const body = { status: 'CANCELLED', cancellation_reason: 'CLIENT_NO_SHOW' }
    expect((await request('/kitchen/orders/106/status', freshToken, body)).status).toBe(409)
    serverTime += 1
    expect((await request('/kitchen/orders/106/status', freshToken, body)).status).toBe(200)
  })

  it('lets a read reconcile a saved command after its response was lost', async () => {
    const accessToken = await token()
    api.failNext('lost-response')
    await expect(
      request('/kitchen/orders/107/status', accessToken, { status: 'COOKING' }),
    ).rejects.toThrow()
    const order = (await (await request('/kitchen/orders/107', accessToken)).json()) as KitchenOrder
    expect(order.status).toBe('COOKING')
    expect(
      (await request('/kitchen/orders/107/status', accessToken, { status: 'COOKING' })).status,
    ).toBe(409)
  })

  it('creates menu items and modifiers with contract validation and role isolation', async () => {
    const cook = await token('cook')
    const manager = await token('manager')
    expect((await request('/business/places/1/menu', cook)).status).toBe(403)
    expect((await request('/business/places/2/menu', manager)).status).toBe(403)

    const listResponse = await request('/business/places/1/menu', manager)
    expect(listResponse.status).toBe(200)

    const createResponse = await request(
      '/business/places/1/menu',
      manager,
      {
        name: 'Шаурма Тест',
        description: null,
        base_price: 340,
        category: 'SHAWARMA',
        cooking_time: 6,
      },
      'POST',
    )
    expect(createResponse.status).toBe(201)
    const created = (await createResponse.json()) as components['schemas']['MenuItem']
    expect(createResponse.headers.get('Location')).toBe(`/api/v1/business/places/1/menu/${created.id}`)
    expect(created).toMatchObject({ is_available: true, is_archived: false, modifiers: [] })

    expect(
      (
        await request(
          `/business/places/1/menu/${created.id}/modifiers`,
          manager,
          { name: 'Без лука', type: 'EXCLUSION', price: 10 },
          'POST',
        )
      ).status,
    ).toBe(400)

    const modResponse = await request(
      `/business/places/1/menu/${created.id}/modifiers`,
      manager,
      { name: 'Без лука', type: 'EXCLUSION', price: 0 },
      'POST',
    )
    expect(modResponse.status).toBe(201)
  })

  it('uploads, serves, replaces, and deletes place and menu item photos', async () => {
    const cook = await token('cook')
    const manager = await token('manager')
    const jpegBytes = [0xff, 0xd8, 0xff, 0xe0, 0x00, 0x10]

    const buildForm = (bytes: number[], name: string, type: string) => {
      const form = new FormData()
      form.append('file', new File([new Uint8Array(bytes)], name, { type }))
      return form
    }

    const cookAttempt = await fetch(`${baseUrl}/business/places/1/photo`, {
      method: 'PUT',
      headers: { Authorization: `Bearer ${cook}` },
      body: buildForm(jpegBytes, 'place.jpg', 'image/jpeg'),
    })
    expect(cookAttempt.status).toBe(403)

    const badFormat = await fetch(`${baseUrl}/business/places/1/photo`, {
      method: 'PUT',
      headers: { Authorization: `Bearer ${manager}` },
      body: buildForm([1, 2, 3, 4], 'bad.txt', 'text/plain'),
    })
    expect(badFormat.status).toBe(415)

    const placeUpload = await fetch(`${baseUrl}/business/places/1/photo`, {
      method: 'PUT',
      headers: { Authorization: `Bearer ${manager}` },
      body: buildForm(jpegBytes, 'place.jpg', 'image/jpeg'),
    })
    expect(placeUpload.status).toBe(200)
    const uploadedPlacePhoto = (await placeUpload.json()) as components['schemas']['UploadedPhoto']
    expect(uploadedPlacePhoto.content_type).toBe('image/jpeg')

    const statusRes = (await (
      await request('/business/places/1/status', manager)
    ).json()) as ManagedPlace
    expect(statusRes.photo?.url).toBe(`/api/v1/media/${uploadedPlacePhoto.photo_id}`)

    const mediaRes = await fetch(`http://localhost${statusRes.photo!.url}`)
    expect(mediaRes.status).toBe(200)
    expect(mediaRes.headers.get('Content-Type')).toBe('image/jpeg')

    const dishUpload = await fetch(`${baseUrl}/business/places/1/menu/1/photo`, {
      method: 'PUT',
      headers: { Authorization: `Bearer ${manager}` },
      body: buildForm(jpegBytes, 'dish.jpg', 'image/jpeg'),
    })
    expect(dishUpload.status).toBe(200)
    const uploadedDishPhoto = (await dishUpload.json()) as components['schemas']['UploadedPhoto']

    const dishDelete = await request('/business/places/1/menu/1/photo', manager, undefined, 'DELETE')
    expect(dishDelete.status).toBe(204)
    expect(
      (await fetch(`${baseUrl}/media/${uploadedDishPhoto.photo_id}`)).status,
    ).toBe(404)

    // Idempotent second DELETE returns 204
    expect(
      (await request('/business/places/1/menu/1/photo', manager, undefined, 'DELETE')).status,
    ).toBe(204)
  })

  it('lists with cursor, creates, validates, and disables promo codes with role isolation', async () => {
    const cook = await token('cook')
    const manager = await token('manager')
    const manager2 = await token('manager_2')

    expect((await request('/business/places/1/promo-codes', cook)).status).toBe(403)
    expect((await request('/business/places/1/promo-codes', manager2)).status).toBe(403)

    const page1Res = await request('/business/places/1/promo-codes?limit=2', manager)
    expect(page1Res.status).toBe(200)
    const page1 = (await page1Res.json()) as components['schemas']['PlacePromoCodesResponse']
    expect(page1.items).toHaveLength(2)
    expect(page1.next_cursor).toBeTruthy()

    const page2Res = await request(
      `/business/places/1/promo-codes?limit=2&cursor=${encodeURIComponent(page1.next_cursor!)}`,
      manager,
    )
    expect(page2Res.status).toBe(200)
    const page2 = (await page2Res.json()) as components['schemas']['PlacePromoCodesResponse']
    expect(page2.items.length).toBeGreaterThan(0)
    const ids = [...page1.items, ...page2.items].map((item) => item.promo_code_id)
    expect(new Set(ids).size).toBe(ids.length)

    expect((await request('/business/places/1/promo-codes?limit=0', manager)).status).toBe(400)
    expect((await request('/business/places/1/promo-codes?cursor=bad', manager)).status).toBe(400)

    const createdRes = await request(
      '/business/places/1/promo-codes',
      manager,
      {
        code: '  fresh_15 ',
        discount_type: 'PERCENT',
        discount_value: 15,
        max_uses: 1,
      },
      'POST',
    )
    expect(createdRes.status).toBe(201)
    const created = (await createdRes.json()) as { promo_code_id: number; code: string }
    expect(created.code).toBe('FRESH_15')

    // Duplicate across same place, other place, or global code returns 409
    expect(
      (
        await request(
          '/business/places/1/promo-codes',
          manager,
          { code: 'fresh_15', discount_type: 'FIXED', discount_value: 50 },
          'POST',
        )
      ).status,
    ).toBe(409)
    expect(
      (
        await request(
          '/business/places/1/promo-codes',
          manager,
          { code: 'GLOBAL10', discount_type: 'PERCENT', discount_value: 10 },
          'POST',
        )
      ).status,
    ).toBe(409)
    expect(
      (
        await request(
          '/business/places/1/promo-codes',
          manager,
          { code: 'OVER100', discount_type: 'PERCENT', discount_value: 101 },
          'POST',
        )
      ).status,
    ).toBe(400)

    expect(
      (
        await request(
          `/business/places/1/promo-codes/${created.promo_code_id}`,
          cook,
          undefined,
          'DELETE',
        )
      ).status,
    ).toBe(403)
    expect(
      (
        await request(
          `/business/places/2/promo-codes/${created.promo_code_id}`,
          manager2,
          undefined,
          'DELETE',
        )
      ).status,
    ).toBe(404)
    expect(
      (
        await request(
          `/business/places/1/promo-codes/${created.promo_code_id}`,
          manager,
          undefined,
          'DELETE',
        )
      ).status,
    ).toBe(204)
    // Idempotent second DELETE returns 204
    expect(
      (
        await request(
          `/business/places/1/promo-codes/${created.promo_code_id}`,
          manager,
          undefined,
          'DELETE',
        )
      ).status,
    ).toBe(204)
  })

  it('fails closed for unimplemented API requests', async () => {
    expect((await request('/business/places/1/stoplist', await token())).status).toBe(501)
  })

  it('restores an issued demo session after a browser reload', async () => {
    const values = new Map<string, string>()
    const storage = {
      getItem: (key: string) => values.get(key) ?? null,
      setItem: (key: string, value: string) => {
        values.set(key, value)
      },
      removeItem: (key: string) => {
        values.delete(key)
      },
    }
    server.use(...createMockApi({ now: () => serverTime, latency: 0, storage }).handlers)
    const accessToken = await token()
    server.resetHandlers(...createMockApi({ now: () => serverTime, latency: 0, storage }).handlers)
    expect((await request('/kitchen/orders?place_id=1', accessToken)).status).toBe(200)
  })

  it('rotates refresh tokens, revokes on replay/security change, and supports logout', async () => {
    const loginRes = await login('cook')
    expect(loginRes.status).toBe(200)
    const loginBody = (await loginRes.json()) as TokenResponse
    expect(loginBody.expires_in).toBe(900)
    const firstCookie = loginRes.headers.get('set-cookie')!.split(';')[0]!

    // Missing X-Auth-Request returns 403
    expect(
      (
        await fetch(`${baseUrl}/business/auth/refresh`, {
          method: 'POST',
          headers: { Cookie: firstCookie },
        })
      ).status,
    ).toBe(403)

    // Valid refresh rotates cookie
    const refreshRes = await fetch(`${baseUrl}/business/auth/refresh`, {
      method: 'POST',
      headers: { Cookie: firstCookie, 'X-Auth-Request': '1' },
    })
    expect(refreshRes.status).toBe(200)
    const secondCookie = refreshRes.headers.get('set-cookie')!.split(';')[0]!
    expect(secondCookie).not.toBe(firstCookie)

    // Replaying firstCookie revokes the entire session (including secondCookie)
    expect(
      (
        await fetch(`${baseUrl}/business/auth/refresh`, {
          method: 'POST',
          headers: { Cookie: firstCookie, 'X-Auth-Request': '1' },
        })
      ).status,
    ).toBe(401)
    expect(
      (
        await fetch(`${baseUrl}/business/auth/refresh`, {
          method: 'POST',
          headers: { Cookie: secondCookie, 'X-Auth-Request': '1' },
        })
      ).status,
    ).toBe(401)

    // Logout revokes session and is idempotent
    const freshLogin = await login('manager')
    const managerCookie = freshLogin.headers.get('set-cookie')!.split(';')[0]!
    const logoutRes = await fetch(`${baseUrl}/business/auth/logout`, {
      method: 'POST',
      headers: { Cookie: managerCookie, 'X-Auth-Request': '1' },
    })
    expect(logoutRes.status).toBe(204)
    expect(
      (
        await fetch(`${baseUrl}/business/auth/refresh`, {
          method: 'POST',
          headers: { Cookie: managerCookie, 'X-Auth-Request': '1' },
        })
      ).status,
    ).toBe(401)
  })

  it('updates, validates, clears, and conflicts place coordinates', async () => {
    const manager = await token('manager')
    const initial = (await (await request('/business/places/1/status', manager)).json()) as ManagedPlace
    expect(initial.coordinates).toEqual({ latitude: 54.72614, longitude: 55.94726 })

    // Stale expected_coordinates triggers 409
    expect(
      (
        await request('/business/places/1/coordinates', manager, {
          coordinates: { latitude: 54.735147, longitude: 55.958727 },
          expected_coordinates: null,
        })
      ).status,
    ).toBe(409)

    // Valid update with matching expected_coordinates succeeds
    const updated = await request('/business/places/1/coordinates', manager, {
      coordinates: { latitude: 54.735147, longitude: 55.958727 },
      expected_coordinates: initial.coordinates,
    })
    expect(updated.status).toBe(200)
    expect(((await updated.json()) as ManagedPlace).coordinates).toEqual({
      latitude: 54.735147,
      longitude: 55.958727,
    })

    // Clear coordinates to null
    const cleared = await request('/business/places/1/coordinates', manager, {
      coordinates: null,
      expected_coordinates: { latitude: 54.735147, longitude: 55.958727 },
    })
    expect(cleared.status).toBe(200)
    expect(((await cleared.json()) as ManagedPlace).coordinates).toBeNull()
  })
})
