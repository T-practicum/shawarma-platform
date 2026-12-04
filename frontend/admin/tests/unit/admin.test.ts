// @vitest-environment node
import { createPinia, setActivePinia } from 'pinia'
import { setupServer } from 'msw/node'
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import { createMockApi } from '../../src/mocks/handlers'
import { ApiError, errorMessage } from '../../src/shared/api/errors'
import {
  createAdminManager,
  createAdminPlace,
  createAdminPromoCode,
  disableAdminPromoCode,
  listAdminPromoCodes,
  listPlaces,
} from '../../src/shared/api/operations'

const initialTime = Date.UTC(2026, 10, 11, 9, 0)
const api = createMockApi({ now: () => initialTime, latency: 0 })
const server = setupServer(...api.handlers)
const baseUrl = 'http://localhost/api/v1'

beforeAll(() => server.listen({ onUnhandledRequest: 'error' }))
afterAll(() => server.close())
beforeEach(() => {
  setActivePinia(createPinia())
  api.reset()
  server.resetHandlers()
})

describe('platform admin operations and mocks', () => {
  it('lists places, creates a place and manager without employee JWT, and lets manager log in', async () => {
    const initial = await listPlaces()
    expect(initial).toHaveLength(2)

    await expect(
      createAdminPlace('wrong-secret', {
        name: 'Новая точка',
        address: 'Уфа, Проспект Октября, 10',
        opening_time: '10:00',
        closing_time: '22:00',
      }),
    ).rejects.toMatchObject({ status: 401, code: 'AUTHENTICATION_FAILED' })

    const createdPlace = await createAdminPlace('demo-admin', {
      name: 'Шаурма на Проспекте',
      address: 'Уфа, Проспект Октября, 10',
      opening_time: '10:00',
      closing_time: '22:00',
    })
    expect(createdPlace.id).toBe(3)
    expect((await listPlaces()).map((place) => place.id)).toContain(3)

    const manager = await createAdminManager('demo-admin', createdPlace.id, {
      username: 'manager_3',
      full_name: 'Тимур Амиров',
      password: 'StrongPassword123',
    })
    expect(manager).toMatchObject({
      place_id: 3,
      username: 'manager_3',
      role: 'MANAGER',
      is_active: true,
    })

    const loginResponse = await fetch(`${baseUrl}/business/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'manager_3', password: 'StrongPassword123' }),
    })
    expect(loginResponse.status).toBe(200)

    await expect(
      createAdminManager('demo-admin', createdPlace.id, {
        username: 'manager_3',
        full_name: 'Дубликат',
        password: 'StrongPassword123',
      }),
    ).rejects.toMatchObject({ status: 409, code: 'EMPLOYEE_USERNAME_ALREADY_REGISTERED' })

    await expect(
      createAdminManager('demo-admin', 999, {
        username: 'manager_missing',
        full_name: 'Несуществующая точка',
        password: 'StrongPassword123',
      }),
    ).rejects.toMatchObject({ status: 404, code: 'RESOURCE_NOT_FOUND' })
  })

  it('rejects unsupported admin routes with 403 ACCESS_DENIED', async () => {
    const response = await fetch(`${baseUrl}/admin/places`, {
      method: 'GET',
      headers: { 'X-Admin-Password': 'demo-admin' },
    })
    expect(response.status).toBe(403)
    expect(await response.json()).toMatchObject({ code: 'ACCESS_DENIED' })
  })

  it('creates, lists, and disables global promo codes and formats admin errors clearly', async () => {
    const before = await listAdminPromoCodes('demo-admin')
    expect(before.items.map((item) => item.code)).toContain('GLOBAL10')

    const created = await createAdminPromoCode('demo-admin', {
      code: 'all_places_20',
      discount_type: 'PERCENT',
      discount_value: 20,
      max_uses: 50,
    })
    expect(created.code).toBe('ALL_PLACES_20')

    const after = await listAdminPromoCodes('demo-admin')
    expect(after.items.some((item) => item.code === 'ALL_PLACES_20' && item.disabled_at === null)).toBe(
      true,
    )

    await expect(
      createAdminPromoCode('demo-admin', {
        code: 'GLOBAL10',
        discount_type: 'FIXED',
        discount_value: 50,
      }),
    ).rejects.toMatchObject({ status: 409, code: 'PROMO_CODE_ALREADY_EXISTS' })

    await disableAdminPromoCode('demo-admin', created.promo_code_id)
    const disabled = await listAdminPromoCodes('demo-admin')
    expect(
      disabled.items.find((item) => item.promo_code_id === created.promo_code_id)?.disabled_at,
    ).not.toBeNull()

    expect(
      errorMessage(new ApiError('Denied', { kind: 'http', status: 403, code: 'ACCESS_DENIED' }), 'admin'),
    ).toBe('Эта операция пока не разрешена на сервере.')
    expect(
      errorMessage(
        new ApiError('Unauthorized', { kind: 'http', status: 401, code: 'AUTHENTICATION_FAILED' }),
        'admin',
      ),
    ).toBe('Неверный пароль администратора или доступ отключён на сервере.')
  })
})
