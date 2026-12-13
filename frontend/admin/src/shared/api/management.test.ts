// @vitest-environment node
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { useSessionStore } from '../../modules/auth/session'
import { employeeFixture, orderFixture, tokenFixture } from './fixtures.test-support'
import {
  changeOrderStatus,
  createEmployee,
  createPlacePromoCode,
  disablePlacePromoCode,
  getEmployees,
  getPlacePromoCodes,
  updateEmployee,
  updatePlaceCoordinates,
  updatePlaceSchedule,
} from './operations'
import {
  employeeCreateSchema,
  employeePasswordSchema,
  employeeUpdateSchema,
  employeeUsernameSchema,
  placeCoordinatesUpdateSchema,
  placeScheduleUpdateSchema,
  type EmployeeCreate,
  type EmployeeUpdate,
} from './models'
import { errorMessage } from './errors'

function managerSession() {
  const session = useSessionStore()
  session.establish(tokenFixture({ role: 'MANAGER' }))
  session.profile = employeeFixture({ role: 'MANAGER' })
  session.profileCheckedAt = Date.now()
  return session
}
function refusal(status: number, code: string) {
  return Response.json(
    {
      timestamp: new Date().toISOString(),
      status,
      error: 'Error',
      code,
      message: 'Server message',
      path: '/api/v1/business/places/1/employees',
    },
    { status },
  )
}
const creation: EmployeeCreate = {
  username: 'new_cook',
  full_name: 'Иван',
  password: '  пароль  ',
  role: 'COOK',
}

beforeEach(() => {
  const saved = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    getItem: (key: string) => saved.get(key) ?? null,
    setItem: (key: string, value: string) => saved.set(key, value),
    removeItem: (key: string) => saved.delete(key),
  })
  setActivePinia(createPinia())
  managerSession()
})
afterEach(() => {
  useSessionStore().logout()
  vi.unstubAllGlobals()
})

describe('business request validation', () => {
  it('counts Unicode code points without trimming or normalizing credentials', () => {
    expect(employeePasswordSchema.parse('😀'.repeat(64))).toHaveLength(128)
    expect(employeePasswordSchema.safeParse('😀'.repeat(65)).success).toBe(false)
    expect(employeePasswordSchema.parse('  secret  ')).toBe('  secret  ')
    expect(employeePasswordSchema.parse('\u0000')).toBe('\u0000')
    expect(employeeUsernameSchema.safeParse('\u0000').success).toBe(false)
    expect(employeeUsernameSchema.safeParse('\ud800').success).toBe(false)
    expect(employeePasswordSchema.safeParse('\udc00').success).toBe(false)
    expect(
      employeeCreateSchema.parse({ ...creation, username: '😀'.repeat(50) }).username,
    ).toHaveLength(100)
  })
  it('accepts false, but rejects empty/unknown/null partial requests', () => {
    expect(employeeUpdateSchema.parse({ is_active: false })).toEqual({ is_active: false })
    for (const value of [{}, { full_name: undefined }, { full_name: null }, { username: 'new' }])
      expect(employeeUpdateSchema.safeParse(value).success).toBe(false)
    for (const value of [
      {},
      { opening_time: null },
      { opening_time: '24:00' },
      { opening_time: '10:00:00' },
      { opening_time: '22:00', closing_time: '10:00' },
    ])
      expect(placeScheduleUpdateSchema.safeParse(value).success).toBe(false)
    expect(placeScheduleUpdateSchema.parse({ closing_time: '22:30' })).toEqual({
      closing_time: '22:30',
    })
  })
  it('does not send invalid or self-lockout changes', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)
    await expect(
      updateEmployee(1, 2, { is_active: null } as unknown as EmployeeUpdate),
    ).rejects.toMatchObject({ kind: 'validation' })
    await expect(updateEmployee(1, 1, { is_active: false })).rejects.toMatchObject({
      code: 'EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED',
      outcomeUnknown: false,
    })
    await expect(updateEmployee(1, 1, { role: 'COOK' })).rejects.toMatchObject({
      code: 'EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED',
    })
    expect(fetchMock).not.toHaveBeenCalled()
  })
})

describe('manager API', () => {
  it('blocks commands when the browser explicitly reports being offline', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('navigator', { onLine: false })
    vi.stubGlobal('fetch', fetchMock)
    await expect(createEmployee(1, creation)).rejects.toMatchObject({
      kind: 'validation',
      outcomeUnknown: false,
    })
    expect(fetchMock).not.toHaveBeenCalled()
  })
  it('accepts creation with 201 and a relative Location without following it', async () => {
    const fetchMock = vi.fn(async (request: Request) => {
      expect(await request.json()).toEqual(creation)
      return Response.json(employeeFixture({ ...creation, id: 2 }), {
        status: 201,
        headers: { Location: '/api/v1/business/places/1/employees/2' },
      })
    })
    vi.stubGlobal('fetch', fetchMock)
    expect((await createEmployee(1, creation)).id).toBe(2)
    expect(fetchMock).toHaveBeenCalledOnce()
  })
  it('sends only changed fields and preserves false', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        expect(await request.json()).toEqual({ is_active: false })
        return Response.json(employeeFixture({ id: 2, is_active: false }))
      }),
    )
    expect((await updateEmployee(1, 2, { is_active: false })).is_active).toBe(false)
  })
  it('accepts partial schedule changes and does not manufacture an address', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        expect(await request.json()).toEqual({ closing_time: '23:00' })
        return Response.json({
          place_id: 1,
          photo: null,
          coordinates: null,
          name: 'Точка',
          status: 'OPEN',
          paused_until: null,
          opening_time: '10:00',
          closing_time: '23:00',
        })
      }),
    )
    const result = await updatePlaceSchedule(1, { closing_time: '23:00' })
    expect(result.closing_time).toBe('23:00')
    expect(result).not.toHaveProperty('address')
  })
  it('validates coordinates updates and treats PLACE_COORDINATES_CONFLICT as a known refusal', async () => {
    expect(
      placeCoordinatesUpdateSchema.safeParse({
        coordinates: { latitude: 54.735147, longitude: 55.958727 },
        expected_coordinates: null,
      }).success,
    ).toBe(true)
    expect(
      placeCoordinatesUpdateSchema.safeParse({
        coordinates: { latitude: 54.7351471, longitude: 55.958727 },
        expected_coordinates: null,
      }).success,
    ).toBe(false)

    vi.stubGlobal(
      'fetch',
      vi.fn(async () => refusal(409, 'PLACE_COORDINATES_CONFLICT')),
    )
    const error = await updatePlaceCoordinates(1, {
      coordinates: { latitude: 54.735147, longitude: 55.958727 },
      expected_coordinates: null,
    }).catch((cause: unknown) => cause)
    expect(error).toMatchObject({
      status: 409,
      code: 'PLACE_COORDINATES_CONFLICT',
      outcomeUnknown: false,
    })
    expect(errorMessage(error, 'place')).toContain('Координаты')
  })
  it.each(['EMPLOYEE_USERNAME_ALREADY_REGISTERED', 'EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED'])(
    'recognizes %s as a known refusal, without a retry',
    async (code) => {
      const fetchMock = vi.fn(async () => refusal(409, code))
      vi.stubGlobal('fetch', fetchMock)
      const error = await createEmployee(1, creation).catch((cause: unknown) => cause)
      expect(error).toMatchObject({ code, outcomeUnknown: false })
      expect(errorMessage(error, 'employee')).not.toContain('подтвердить')
      expect(fetchMock).toHaveBeenCalledOnce()
    },
  )
  it('checks profile before a command and never sends it if verification fails', async () => {
    useSessionStore().profile = null
    const paths: string[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        paths.push(new URL(request.url).pathname)
        throw new TypeError('offline')
      }),
    )
    await expect(changeOrderStatus(orderFixture(), { status: 'COOKING' })).rejects.toMatchObject({
      kind: 'network',
      outcomeUnknown: false,
    })
    expect(paths).toEqual(['/api/v1/business/auth/me'])
  })
  it('does not send a command begun before a change of manager access was discovered', async () => {
    const session = useSessionStore()
    session.profile = employeeFixture()
    session.profileCheckedAt = 0
    const paths: string[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        paths.push(new URL(request.url).pathname)
        return Response.json(employeeFixture({ role: 'MANAGER' }))
      }),
    )
    await expect(createEmployee(1, creation)).rejects.toMatchObject({
      kind: 'access-changed',
      outcomeUnknown: false,
    })
    expect(paths).toEqual(['/api/v1/business/auth/me'])
    expect(session.canManage).toBe(true)
  })
  it('does not classify a command cancelled before dispatch as an unknown outcome', async () => {
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)
    const controller = new AbortController()
    controller.abort()
    await expect(createEmployee(1, creation, controller.signal)).rejects.toMatchObject({
      kind: 'cancelled',
      outcomeUnknown: false,
    })
    expect(fetchMock).not.toHaveBeenCalled()
  })
  it('rejects duplicate and foreign employees from the server', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => Response.json([employeeFixture(), employeeFixture()])),
    )
    await expect(getEmployees(1)).rejects.toMatchObject({ kind: 'invalid-response' })
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => Response.json([employeeFixture({ place_id: 2 })])),
    )
    await expect(getEmployees(1)).rejects.toMatchObject({ kind: 'invalid-response' })
  })
  it('discards a manager response arriving after a rights change', async () => {
    let finish: (response: Response) => void = () => undefined
    const fetchMock = vi.fn(
      () =>
        new Promise<Response>((resolve) => {
          finish = resolve
        }),
    )
    vi.stubGlobal('fetch', fetchMock)
    const result = getEmployees(1).catch((cause: unknown) => cause)
    await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledOnce())
    useSessionStore().denyManagement()
    finish(Response.json([employeeFixture()]))
    expect(await result).toMatchObject({ kind: 'access-changed' })
  })
  it('rechecks /me once after manager 403 without automatically restoring access', async () => {
    const paths: string[] = []
    vi.stubGlobal(
      'fetch',
      vi.fn(async (request: Request) => {
        paths.push(new URL(request.url).pathname)
        return request.url.endsWith('/auth/me')
          ? Response.json(employeeFixture({ role: 'MANAGER' }))
          : refusal(403, 'ACCESS_DENIED')
      }),
    )
    await expect(getEmployees(1)).rejects.toMatchObject({ status: 403 })
    await vi.waitFor(() => expect(paths).toHaveLength(2))
    await useSessionStore().ensureProfile()
    expect(useSessionStore().canManage).toBe(false)
    await expect(getEmployees(1)).rejects.toMatchObject({ status: 403 })
    expect(paths).toHaveLength(2)
  })
  it('recognizes PROMO_CODE_ALREADY_EXISTS as a known refusal and validates promo operations', async () => {
    const fetchMock = vi.fn(async () => refusal(409, 'PROMO_CODE_ALREADY_EXISTS'))
    vi.stubGlobal('fetch', fetchMock)
    const error = await createPlacePromoCode(1, {
      code: 'shawarma10',
      discount_type: 'PERCENT',
      discount_value: 10,
    }).catch((cause: unknown) => cause)
    expect(error).toMatchObject({ code: 'PROMO_CODE_ALREADY_EXISTS', outcomeUnknown: false })
    expect(errorMessage(error, 'promo')).not.toContain('подтвердить')
    expect(fetchMock).toHaveBeenCalledOnce()

    await expect(getPlacePromoCodes(1, { limit: 0 })).rejects.toMatchObject({ kind: 'validation' })
    await expect(disablePlacePromoCode(1, 0)).rejects.toMatchObject({ kind: 'validation' })
  })
})
