import { http, HttpResponse } from 'msw'
import type { components } from '../shared/api/generated/business'
import { stopListItemKey, stopListUpdateSchema } from '../shared/api/models'
import {
  createDemoMenu,
  createDemoPromoCodes,
  demoAccounts,
  demoPlaces,
  type StoredPromoCode,
} from './fixtures'

type Employee = components['schemas']['EmployeeDTO']
type MenuItem = components['schemas']['MenuItem']
type MenuModifier = components['schemas']['MenuModifier']
type PlacePromoCode = components['schemas']['PlacePromoCodeResponse']
type Place = (typeof demoPlaces)[number]
type StoredEmployee = Employee & { password: string }
export type MockClaims = {
  employee_id: number
  place_id: number
  username: string
  full_name: string
  role: 'COOK' | 'MANAGER'
}
type Dependencies = {
  now: () => number
  authenticate: (request: Request) => { account: MockClaims } | Response
  beforeResponse: (request: Request) => Promise<Response | undefined>
  error: (request: Request, status: number, code: string, message: string) => Response
  complete: (body: unknown, status?: number) => Response
  revokeEmployeeSessions?: (employeeId: number) => void
}

function record(value: unknown): value is Record<string, unknown> {
  return !!value && typeof value === 'object' && !Array.isArray(value)
}
function text(value: unknown, max: number, password = false): value is string {
  return (
    typeof value === 'string' &&
    [...value].length > 0 &&
    [...value].length <= max &&
    ![...value].some((char) => {
      const code = char.codePointAt(0)!
      return (code >= 0xd800 && code <= 0xdfff) || (!password && code === 0)
    })
  )
}
function nonBlankText(value: unknown, max: number): value is string {
  return text(value, max) && value.trim().length > 0
}
function hhmmTime(value: unknown): value is string {
  return typeof value === 'string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(value)
}
function view(employee: StoredEmployee): Employee {
  return {
    id: employee.id,
    place_id: employee.place_id,
    username: employee.username,
    full_name: employee.full_name,
    role: employee.role,
    is_active: employee.is_active,
    created_at: employee.created_at,
  }
}
export function createManagementMock(deps: Dependencies) {
  const { now, authenticate, beforeResponse, error, complete, revokeEmployeeSessions } = deps
  const makeEmployees = (): StoredEmployee[] =>
    demoAccounts.map((account) => ({
      id: account.employee_id,
      place_id: account.place_id,
      username: account.username,
      full_name: account.full_name,
      role: account.role,
      is_active: true,
      created_at: new Date(now()).toISOString(),
      password: account.password,
    }))
  let employees = makeEmployees()
  let places = structuredClone(demoPlaces)
  let menu = createDemoMenu()
  let promoCodes = createDemoPromoCodes(now())
  const pausedOn = new Map<number, string>()
  const media = new Map<string, { bytes: Uint8Array; contentType: string; width: number; height: number }>()
  let photoSerial = 0
  const maxPhotoBytes = 8 * 1024 * 1024

  async function acceptPhotoUpload(request: Request) {
    const form = await request.formData().catch(() => null)
    const files = form?.getAll('file') ?? []
    const candidate = files[0]
    if (
      files.length !== 1 ||
      typeof candidate !== 'object' ||
      candidate === null ||
      !('arrayBuffer' in candidate) ||
      !('size' in candidate) ||
      typeof candidate.size !== 'number' ||
      candidate.size === 0
    ) {
      return invalid(request)
    }
    const file = candidate as Blob
    if (file.size > maxPhotoBytes) {
      return error(request, 413, 'PHOTO_TOO_LARGE', 'Размер файла превышает 8 МБ.')
    }
    const bytes = new Uint8Array(await file.arrayBuffer())
    const isJpeg = bytes.length >= 3 && bytes[0] === 0xff && bytes[1] === 0xd8 && bytes[2] === 0xff
    const isPng =
      bytes.length >= 4 &&
      bytes[0] === 0x89 &&
      bytes[1] === 0x50 &&
      bytes[2] === 0x4e &&
      bytes[3] === 0x47
    if (!isJpeg && !isPng) {
      return error(request, 415, 'PHOTO_UNSUPPORTED_FORMAT', 'Требуется JPEG или PNG.')
    }
    photoSerial += 1
    const photoId = `00000000-0000-4000-8000-${String(photoSerial).padStart(12, '0')}`
    const width = 1200
    const height = 800
    media.set(photoId, { bytes, contentType: isJpeg ? 'image/jpeg' : 'image/png', width, height })
    return {
      uploaded: {
        photo_id: photoId,
        content_type: 'image/jpeg' as const,
        size_bytes: bytes.length,
        width,
        height,
      },
      photo: {
        url: `/api/v1/media/${photoId}`,
        width,
        height,
      },
    }
  }
  const promoView = (promo: StoredPromoCode): PlacePromoCode => ({
    promo_code_id: promo.promo_code_id,
    code: promo.code,
    discount_type: promo.discount_type,
    discount_value: promo.discount_value,
    user_id: promo.user_id,
    starts_at: promo.starts_at,
    expires_at: promo.expires_at,
    max_uses: promo.max_uses,
    once_per_user: promo.once_per_user,
    used_count: promo.used_count,
    created_at: promo.created_at,
    disabled_at: promo.disabled_at,
  })
  const isIsoDateTime = (value: unknown): value is string =>
    typeof value === 'string' &&
    /(?:Z|[+-]\d{2}:\d{2})$/.test(value) &&
    Number.isFinite(Date.parse(value))
  const hasTwoDecimals = (value: number) =>
    Math.abs(value * 100 - Math.round(value * 100)) < 1e-8
  const invalid = (request: Request) =>
    error(request, 400, 'VALIDATION_ERROR', 'Проверьте данные запроса.')
  const minutes = (value: string) => Number(value.slice(0, 2)) * 60 + Number(value.slice(3, 5))
  function currentPlace(place: Place) {
    const local = new Date(now() + 5 * 3600_000)
    const minute = local.getUTCHours() * 60 + local.getUTCMinutes() + local.getUTCSeconds() / 60
    const within =
      minute >= minutes(place.opening_time) && minute <= minutes(place.closing_time) - 15
    if (
      pausedOn.has(place.id) &&
      (!within ||
        pausedOn.get(place.id) !== local.toISOString().slice(0, 10) ||
        (place.paused_until != null && Date.parse(place.paused_until) <= now()))
    ) {
      pausedOn.delete(place.id)
      place.paused_until = null
    }
    place.status =
      minute < minutes(place.opening_time) || minute >= minutes(place.closing_time)
        ? 'CLOSED'
        : !within
          ? 'CLOSING_SOON'
          : pausedOn.has(place.id)
            ? 'PAUSED'
            : 'OPEN'
    return place
  }
  function managed(place: Place) {
    currentPlace(place)
    return {
      place_id: place.id,
      photo: place.photo,
      coordinates: place.coordinates ?? null,
      name: place.name,
      opening_time: place.opening_time,
      closing_time: place.closing_time,
      status: place.status,
      paused_until: place.paused_until ?? null,
    }
  }
  function parseCoordinatesValue(
    value: unknown,
  ): { ok: true; value: Place['coordinates'] } | { ok: false } {
    if (value === null) return { ok: true, value: null }
    if (!record(value)) return { ok: false }
    const keys = Object.keys(value)
    if (
      keys.length !== 2 ||
      !keys.includes('latitude') ||
      !keys.includes('longitude') ||
      typeof value.latitude !== 'number' ||
      typeof value.longitude !== 'number' ||
      !Number.isFinite(value.latitude) ||
      !Number.isFinite(value.longitude) ||
      value.latitude < -90 ||
      value.latitude > 90 ||
      value.longitude < -180 ||
      value.longitude > 180 ||
      Math.abs(value.latitude * 1_000_000 - Math.round(value.latitude * 1_000_000)) >= 1e-6 ||
      Math.abs(value.longitude * 1_000_000 - Math.round(value.longitude * 1_000_000)) >= 1e-6
    ) {
      return { ok: false }
    }
    const lat = Math.round(value.latitude * 1_000_000) / 1_000_000
    const lon = Math.round(value.longitude * 1_000_000) / 1_000_000
    return {
      ok: true,
      value: {
        latitude: Object.is(lat, -0) ? 0 : lat,
        longitude: Object.is(lon, -0) ? 0 : lon,
      },
    }
  }
  function coordinatesEqual(a: Place['coordinates'], b: Place['coordinates']) {
    if (a === null && b === null) return true
    if (a === null || b === null) return false
    return (
      Math.round(a.latitude * 1_000_000) === Math.round(b.latitude * 1_000_000) &&
      Math.round(a.longitude * 1_000_000) === Math.round(b.longitude * 1_000_000)
    )
  }
  function guard(
    request: Request,
    raw: unknown,
    staff = false,
    roles: readonly Employee['role'][] = ['MANAGER'],
  ) {
    const session = authenticate(request)
    if (session instanceof Response) return session
    const placeId = typeof raw === 'string' && /^\d+$/.test(raw) ? Number(raw) : NaN
    if (!Number.isSafeInteger(placeId) || placeId < 1) return invalid(request)
    if (!roles.includes(session.account.role) || session.account.place_id !== placeId)
      return error(request, 403, 'ACCESS_DENIED', 'Нет доступа к управлению этой точкой.')
    if (staff) {
      const actor = employees.find((entry) => entry.id === session.account.employee_id)
      if (!actor?.is_active)
        return error(request, 401, 'AUTHENTICATION_FAILED', 'Учётная запись недоступна.')
      if (!roles.includes(actor.role) || actor.place_id !== placeId)
        return error(request, 403, 'ACCESS_DENIED', 'Права сотрудника изменились.')
    }
    const place = places.find((entry) => entry.id === placeId)
    if (!place) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Точка не найдена.')
    return { session, place: currentPlace(place) }
  }
  function placeMenu(placeId: number, includeArchived: boolean) {
    const items = structuredClone(
      menu.filter((item) => item.place_id === placeId && (includeArchived || !item.is_archived)),
    )
    for (const item of items) item.modifiers.sort((a, b) => a.id - b.id)
    return items.sort((a, b) => a.id - b.id)
  }
  const stopListRoles = ['COOK', 'MANAGER'] as const
  function updateStopList(request: Request, placeId: number, body: unknown) {
    const parsed = stopListUpdateSchema.safeParse(body)
    if (!parsed.success) return invalid(request)

    const targets = new Map<string, { placeId: number; entry: MenuItem | MenuModifier }>()
    for (const item of menu) {
      targets.set(stopListItemKey({ type: 'MENU_ITEM', id: item.id }), {
        placeId: item.place_id,
        entry: item,
      })
      for (const modifier of item.modifiers) {
        targets.set(stopListItemKey({ type: 'MODIFIER', id: modifier.id }), {
          placeId: item.place_id,
          entry: modifier,
        })
      }
    }

    // Validate the entire batch before touching the shared menu, including archived dishes.
    const updates = new Map<MenuItem | MenuModifier, boolean>()
    for (const change of parsed.data.items) {
      const target = targets.get(stopListItemKey(change))
      if (!target) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Позиция не найдена.')
      if (target.placeId !== placeId)
        return error(request, 403, 'ACCESS_DENIED', 'Позиция относится к другой точке.')
      updates.set(target.entry, change.is_available)
    }
    for (const [entry, available] of updates) entry.is_available = available
    return complete({
      place_id: placeId,
      updated_at: new Date(now()).toISOString(),
      items: parsed.data.items,
    } satisfies components['schemas']['StopListResponse'])
  }
  const adminSecret = 'demo-admin'
  function adminGuard(request: Request) {
    const provided = request.headers.get('X-Admin-Password')
    if (provided !== adminSecret) {
      return error(request, 401, 'AUTHENTICATION_FAILED', 'Неверный пароль администратора.')
    }
    return null
  }
  function insertEmployeeRecord(
    placeId: number,
    username: string,
    fullName: string,
    password: string,
    role: Employee['role'],
  ) {
    if (employees.some((entry) => entry.username === username)) return null
    const employee: StoredEmployee = {
      id: Math.max(...employees.map((entry) => entry.id)) + 1,
      place_id: placeId,
      username,
      full_name: fullName,
      password,
      role,
      is_active: true,
      created_at: new Date(now()).toISOString(),
    }
    employees.push(employee)
    return employee
  }
  function listPromoPage(request: Request, placeId: number | null) {
    const url = new URL(request.url)
    const rawLimit = url.searchParams.get('limit')
    const limit = rawLimit === null ? 20 : Number(rawLimit)
    if (rawLimit !== null && (!/^\d+$/.test(rawLimit) || limit < 1 || limit > 100)) {
      return invalid(request)
    }
    const rawCursor = url.searchParams.get('cursor')
    let cursorTime: number | null = null
    let cursorId: number | null = null
    if (rawCursor !== null) {
      const slash = rawCursor.lastIndexOf('/')
      if (slash <= 0 || slash === rawCursor.length - 1) return invalid(request)
      const timeText = rawCursor.slice(0, slash)
      const idText = rawCursor.slice(slash + 1)
      const parsedTime = Date.parse(timeText)
      const parsedId = Number(idText)
      if (!Number.isFinite(parsedTime) || !/^\d+$/.test(idText) || parsedId < 1) {
        return invalid(request)
      }
      cursorTime = parsedTime
      cursorId = parsedId
    }
    const sorted = promoCodes
      .filter((entry) => entry.place_id === placeId)
      .sort(
        (a, b) =>
          Date.parse(b.created_at) - Date.parse(a.created_at) ||
          b.promo_code_id - a.promo_code_id,
      )
      .filter((entry) => {
        if (cursorTime === null || cursorId === null) return true
        const created = Date.parse(entry.created_at)
        return created < cursorTime || (created === cursorTime && entry.promo_code_id < cursorId)
      })
    const items = sorted.slice(0, limit).map(promoView)
    const last = sorted.length > limit ? items[items.length - 1] : undefined
    return HttpResponse.json({
      items,
      next_cursor: last ? `${last.created_at}/${last.promo_code_id}` : null,
    })
  }
  async function createPromoRecord(request: Request, placeId: number | null) {
    const body: unknown = await request.json().catch(() => null)
    const allowedKeys = [
      'code',
      'discount_type',
      'discount_value',
      'user_id',
      'starts_at',
      'expires_at',
      'max_uses',
      'once_per_user',
    ]
    if (
      !record(body) ||
      Object.keys(body).some((key) => !allowedKeys.includes(key)) ||
      typeof body.code !== 'string'
    ) {
      return invalid(request)
    }
    const normalizedCode = body.code.trim().toUpperCase()
    if (!/^[A-Za-z0-9_-]{3,32}$/.test(normalizedCode)) return invalid(request)
    if (!['FIXED', 'PERCENT'].includes(String(body.discount_type))) return invalid(request)
    if (
      typeof body.discount_value !== 'number' ||
      !Number.isFinite(body.discount_value) ||
      body.discount_value < 0.01 ||
      body.discount_value > 99999999.99 ||
      !hasTwoDecimals(body.discount_value) ||
      (body.discount_type === 'PERCENT' && body.discount_value > 100)
    ) {
      return invalid(request)
    }
    if (
      'user_id' in body &&
      body.user_id !== null &&
      (typeof body.user_id !== 'number' || !Number.isSafeInteger(body.user_id) || body.user_id < 1)
    ) {
      return invalid(request)
    }
    if ('once_per_user' in body && typeof body.once_per_user !== 'boolean') {
      return invalid(request)
    }
    if (
      'max_uses' in body &&
      body.max_uses !== null &&
      (typeof body.max_uses !== 'number' ||
        !Number.isSafeInteger(body.max_uses) ||
        body.max_uses < 1)
    ) {
      return invalid(request)
    }
    if ('starts_at' in body && body.starts_at !== null && !isIsoDateTime(body.starts_at)) {
      return invalid(request)
    }
    if ('expires_at' in body && body.expires_at !== null && !isIsoDateTime(body.expires_at)) {
      return invalid(request)
    }
    const startsAt =
      typeof body.starts_at === 'string' ? new Date(body.starts_at).toISOString() : null
    const expiresAt =
      typeof body.expires_at === 'string' ? new Date(body.expires_at).toISOString() : null
    if (startsAt && expiresAt && Date.parse(startsAt) >= Date.parse(expiresAt)) {
      return invalid(request)
    }
    if (promoCodes.some((entry) => entry.code === normalizedCode)) {
      return error(request, 409, 'PROMO_CODE_ALREADY_EXISTS', 'Такой промокод уже существует.')
    }
    const nextId = promoCodes.length
      ? Math.max(...promoCodes.map((entry) => entry.promo_code_id)) + 1
      : 1
    const created: StoredPromoCode = {
      promo_code_id: nextId,
      place_id: placeId,
      code: normalizedCode,
      discount_type: body.discount_type as PlacePromoCode['discount_type'],
      discount_value: body.discount_value,
      user_id: typeof body.user_id === 'number' ? body.user_id : null,
      starts_at: startsAt,
      expires_at: expiresAt,
      max_uses: typeof body.max_uses === 'number' ? body.max_uses : null,
      once_per_user: body.once_per_user === true,
      used_count: 0,
      created_at: new Date(now()).toISOString(),
      disabled_at: null,
    }
    promoCodes.push(created)
    return complete({ promo_code_id: created.promo_code_id, code: created.code }, 201)
  }
  function disablePromoRecord(request: Request, rawPromoId: unknown, placeId: number | null) {
    const promoId = Number(rawPromoId)
    if (!Number.isSafeInteger(promoId) || promoId < 1) return invalid(request)
    const promo = promoCodes.find(
      (entry) => entry.promo_code_id === promoId && entry.place_id === placeId,
    )
    if (!promo) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Промокод не найден.')
    if (promo.disabled_at === null) promo.disabled_at = new Date(now()).toISOString()
    return new HttpResponse(null, { status: 204 })
  }
  const handlers = [
    http.get('*/api/v1/business/auth/me', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const session = authenticate(request)
      if (session instanceof Response) return session
      const employee = employees.find((entry) => entry.id === session.account.employee_id)
      return employee?.is_active
        ? HttpResponse.json(view(employee))
        : error(request, 401, 'AUTHENTICATION_FAILED', 'Учётная запись недоступна.')
    }),
    http.get('*/api/v1/business/places/:placeId/status', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      return scope instanceof Response ? scope : HttpResponse.json(managed(scope.place))
    }),
    http.patch('*/api/v1/business/places/:placeId/schedule', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const body: unknown = await request.json().catch(() => null)
      if (
        !record(body) ||
        !Object.keys(body).length ||
        Object.entries(body).some(
          ([key, value]) =>
            !['opening_time', 'closing_time'].includes(key) ||
            typeof value !== 'string' ||
            !/^([01]\d|2[0-3]):[0-5]\d$/.test(value),
        )
      )
        return invalid(request)
      const opening = (body.opening_time as string | undefined) ?? scope.place.opening_time
      const closing = (body.closing_time as string | undefined) ?? scope.place.closing_time
      if (opening >= closing) return invalid(request)
      scope.place.opening_time = opening
      scope.place.closing_time = closing
      return complete(managed(scope.place))
    }),
    http.patch('*/api/v1/business/places/:placeId/coordinates', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const body: unknown = await request.json().catch(() => null)
      if (
        !record(body) ||
        Object.keys(body).length !== 2 ||
        !('coordinates' in body) ||
        !('expected_coordinates' in body)
      ) {
        return invalid(request)
      }
      const next = parseCoordinatesValue(body.coordinates)
      const expected = parseCoordinatesValue(body.expected_coordinates)
      if (!next.ok || !expected.ok) return invalid(request)
      const current = scope.place.coordinates ?? null
      if (!coordinatesEqual(next.value, current)) {
        if (!coordinatesEqual(current, expected.value)) {
          return error(request, 409, 'PLACE_COORDINATES_CONFLICT', 'Координаты точки уже изменились.')
        }
        scope.place.coordinates = next.value
      }
      return complete(managed(scope.place))
    }),
    http.post('*/api/v1/business/places/:placeId/pause', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const body: unknown = await request.json().catch(() => null)
      if (
        !record(body) ||
        Object.keys(body).some((key) => key !== 'pause_minutes') ||
        (body.pause_minutes != null &&
          (typeof body.pause_minutes !== 'number' ||
            !Number.isInteger(body.pause_minutes) ||
            body.pause_minutes < 1 ||
            body.pause_minutes > 2147483647))
      )
        return invalid(request)
      if (scope.place.status !== 'OPEN')
        return error(request, 409, 'PLACE_PAUSE_NOT_ALLOWED', 'Сейчас приостановить приём нельзя.')
      pausedOn.set(scope.place.id, new Date(now() + 5 * 3600_000).toISOString().slice(0, 10))
      scope.place.paused_until =
        body.pause_minutes == null
          ? null
          : new Date(now() + Number(body.pause_minutes) * 60_000).toISOString()
      scope.place.status = 'PAUSED'
      return complete({
        place_id: scope.place.id,
        status: scope.place.status,
        paused_until: scope.place.paused_until,
      })
    }),
    http.post('*/api/v1/business/places/:placeId/resume', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      pausedOn.delete(scope.place.id)
      scope.place.paused_until = null
      currentPlace(scope.place)
      return complete({ place_id: scope.place.id, status: scope.place.status, paused_until: null })
    }),
    http.get('*/api/v1/business/places/:placeId/employees', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      return scope instanceof Response
        ? scope
        : HttpResponse.json(
            employees
              .filter((entry) => entry.place_id === scope.place.id)
              .map(view)
              .sort((a, b) => a.id - b.id),
          )
    }),
    http.post('*/api/v1/business/places/:placeId/employees', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const body: unknown = await request.json().catch(() => null)
      if (
        !record(body) ||
        Object.keys(body).some(
          (key) => !['username', 'full_name', 'password', 'role'].includes(key),
        ) ||
        !text(body.username, 50) ||
        !text(body.full_name, 100) ||
        !text(body.password, 64, true) ||
        !['COOK', 'MANAGER'].includes(String(body.role))
      )
        return invalid(request)
      const employee = insertEmployeeRecord(
        scope.place.id,
        body.username,
        body.full_name,
        body.password,
        body.role as Employee['role'],
      )
      if (!employee)
        return error(request, 409, 'EMPLOYEE_USERNAME_ALREADY_REGISTERED', 'Логин уже занят.')
      const response = complete(view(employee), 201)
      if (response.type !== 'error')
        response.headers.set(
          'Location',
          `/api/v1/business/places/${scope.place.id}/employees/${employee.id}`,
        )
      return response
    }),
    http.patch(
      '*/api/v1/business/places/:placeId/employees/:employeeId',
      async ({ request, params }) => {
        const failure = await beforeResponse(request)
        if (failure) return failure
        const scope = guard(request, params.placeId, true)
        if (scope instanceof Response) return scope
        const employeeId = Number(params.employeeId)
        if (!Number.isSafeInteger(employeeId) || employeeId < 1) return invalid(request)
        const employee = employees.find((entry) => entry.id === employeeId)
        if (!employee) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Сотрудник не найден.')
        if (employee.place_id !== scope.place.id)
          return error(request, 403, 'ACCESS_DENIED', 'Сотрудник другой точки.')
        const body: unknown = await request.json().catch(() => null)
        if (
          !record(body) ||
          !Object.keys(body).length ||
          Object.keys(body).some(
            (key) => !['full_name', 'role', 'is_active', 'password'].includes(key),
          ) ||
          ('full_name' in body && !text(body.full_name, 100)) ||
          ('password' in body && !text(body.password, 64, true)) ||
          ('role' in body && !['COOK', 'MANAGER'].includes(String(body.role))) ||
          ('is_active' in body && typeof body.is_active !== 'boolean')
        )
          return invalid(request)
        if (
          employee.id === scope.session.account.employee_id &&
          (body.is_active === false || body.role === 'COOK')
        )
          return error(
            request,
            409,
            'EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED',
            'Нельзя отключить себя или понизить свою роль.',
          )
        const shouldRevoke =
          'password' in body ||
          ('role' in body && body.role !== employee.role) ||
          ('is_active' in body && body.is_active !== employee.is_active)
        Object.assign(employee, body)
        if (shouldRevoke) revokeEmployeeSessions?.(employee.id)
        return complete(view(employee))
      },
    ),
    http.get('*/api/v1/business/places/:placeId/stop-list', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true, stopListRoles)
      return scope instanceof Response ? scope : HttpResponse.json(placeMenu(scope.place.id, false))
    }),
    http.post('*/api/v1/business/places/:placeId/stop-list', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true, stopListRoles)
      if (scope instanceof Response) return scope
      const body: unknown = await request.json().catch(() => null)
      return updateStopList(request, scope.place.id, body)
    }),
    http.get('*/api/v1/business/places/:placeId/menu', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      return scope instanceof Response ? scope : HttpResponse.json(placeMenu(scope.place.id, true))
    }),
    http.post('*/api/v1/business/places/:placeId/menu', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const body: unknown = await request.json().catch(() => null)
      const validMoney = (v: unknown, min: number) =>
        typeof v === 'number' &&
        Number.isFinite(v) &&
        v >= min &&
        v <= 99999999.99 &&
        Math.abs(v * 100 - Math.round(v * 100)) < 1e-8
      if (
        !record(body) ||
        Object.keys(body).some(
          (key) => !['name', 'description', 'base_price', 'category', 'cooking_time'].includes(key),
        ) ||
        !text(body.name, 150) ||
        body.name.trim().length === 0 ||
        ('description' in body &&
          body.description !== null &&
          body.description !== undefined &&
          (typeof body.description !== 'string' ||
            [...body.description].some((c) => {
              const code = c.codePointAt(0)!
              return (code >= 0xd800 && code <= 0xdfff) || code === 0
            }))) ||
        !validMoney(body.base_price, 1) ||
        !['SHAWARMA', 'DRINKS', 'SNACKS'].includes(String(body.category)) ||
        typeof body.cooking_time !== 'number' ||
        !Number.isInteger(body.cooking_time) ||
        body.cooking_time < 1 ||
        body.cooking_time > 2147483647
      )
        return invalid(request)
      const nextId = menu.length ? Math.max(...menu.map((entry) => entry.id)) + 1 : 1
      const created: MenuItem = {
        id: nextId,
        place_id: scope.place.id,
        photo: null,
        name: body.name,
        description: (body.description as string | null | undefined) ?? null,
        base_price: body.base_price as number,
        category: body.category as MenuItem['category'],
        is_available: true,
        is_archived: false,
        cooking_time: body.cooking_time,
        modifiers: [],
      }
      menu.push(created)
      const response = complete(structuredClone(created), 201)
      if (response.type !== 'error') {
        response.headers.set(
          'Location',
          `/api/v1/business/places/${scope.place.id}/menu/${created.id}`,
        )
      }
      return response
    }),
    http.patch('*/api/v1/business/places/:placeId/menu/:itemId', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const itemId = Number(params.itemId)
      if (!Number.isSafeInteger(itemId) || itemId < 1) return invalid(request)
      const item = menu.find((entry) => entry.id === itemId)
      if (!item) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Блюдо не найдено.')
      if (item.place_id !== scope.place.id)
        return error(request, 403, 'ACCESS_DENIED', 'Блюдо другой точки.')
      const body: unknown = await request.json().catch(() => null)
      if (
        !record(body) ||
        !Object.keys(body).length ||
        Object.keys(body).some(
          (key) =>
            !['name', 'description', 'base_price', 'category', 'cooking_time', 'is_archived'].includes(
              key,
            ),
        )
      )
        return invalid(request)
      if ('name' in body && (!text(body.name, 150) || body.name.trim().length === 0))
        return invalid(request)
      if (
        'base_price' in body &&
        (typeof body.base_price !== 'number' ||
          !Number.isFinite(body.base_price) ||
          body.base_price < 1 ||
          body.base_price > 99999999.99)
      )
        return invalid(request)
      if (
        'category' in body &&
        !['SHAWARMA', 'DRINKS', 'SNACKS'].includes(String(body.category))
      )
        return invalid(request)
      if (
        'cooking_time' in body &&
        (typeof body.cooking_time !== 'number' ||
          !Number.isInteger(body.cooking_time) ||
          body.cooking_time < 1 ||
          body.cooking_time > 2147483647)
      )
        return invalid(request)
      if ('is_archived' in body && typeof body.is_archived !== 'boolean') return invalid(request)
      Object.assign(item, body)
      return complete(structuredClone(item))
    }),
    http.post(
      '*/api/v1/business/places/:placeId/menu/:itemId/modifiers',
      async ({ request, params }) => {
        const failure = await beforeResponse(request)
        if (failure) return failure
        const scope = guard(request, params.placeId, true)
        if (scope instanceof Response) return scope
        const itemId = Number(params.itemId)
        if (!Number.isSafeInteger(itemId) || itemId < 1) return invalid(request)
        const item = menu.find((entry) => entry.id === itemId)
        if (!item) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Блюдо не найдено.')
        if (item.place_id !== scope.place.id)
          return error(request, 403, 'ACCESS_DENIED', 'Блюдо другой точки.')
        const body: unknown = await request.json().catch(() => null)
        if (
          !record(body) ||
          Object.keys(body).some(
            (key) => !['name', 'price', 'type', 'is_available'].includes(key),
          ) ||
          !text(body.name, 100) ||
          body.name.trim().length === 0 ||
          !['ADDON', 'EXCLUSION'].includes(String(body.type)) ||
          typeof body.price !== 'number' ||
          !Number.isFinite(body.price) ||
          body.price < 0 ||
          body.price > 99999999.99 ||
          (body.type === 'EXCLUSION' && body.price !== 0) ||
          ('is_available' in body && typeof body.is_available !== 'boolean')
        )
          return invalid(request)
        const allModifiers = menu.flatMap((entry) => entry.modifiers)
        const nextId = allModifiers.length
          ? Math.max(...allModifiers.map((entry) => entry.id)) + 1
          : 1
        const isAvailable = typeof body.is_available === 'boolean' ? body.is_available : true
        const modifier: MenuModifier =
          body.type === 'EXCLUSION'
            ? {
                id: nextId,
                name: body.name,
                price: 0,
                type: 'EXCLUSION',
                is_available: isAvailable,
              }
            : {
                id: nextId,
                name: body.name,
                price: body.price,
                type: 'ADDON',
                is_available: isAvailable,
              }
        item.modifiers.push(modifier)
        return complete(structuredClone(modifier), 201)
      },
    ),
    http.patch(
      '*/api/v1/business/places/:placeId/menu/:itemId/modifiers/:modifierId',
      async ({ request, params }) => {
        const failure = await beforeResponse(request)
        if (failure) return failure
        const scope = guard(request, params.placeId, true)
        if (scope instanceof Response) return scope
        const itemId = Number(params.itemId)
        const modifierId = Number(params.modifierId)
        if (!Number.isSafeInteger(itemId) || itemId < 1 || !Number.isSafeInteger(modifierId) || modifierId < 1)
          return invalid(request)
        const item = menu.find((entry) => entry.id === itemId)
        if (!item) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Блюдо не найдено.')
        if (item.place_id !== scope.place.id)
          return error(request, 403, 'ACCESS_DENIED', 'Блюдо другой точки.')
        const modifier = item.modifiers.find((entry) => entry.id === modifierId)
        if (!modifier) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Модификатор не найден.')
        const body: unknown = await request.json().catch(() => null)
        if (
          !record(body) ||
          !Object.keys(body).length ||
          Object.keys(body).some((key) => !['name', 'price', 'type'].includes(key))
        )
          return invalid(request)
        if ('name' in body && (!text(body.name, 100) || body.name.trim().length === 0))
          return invalid(request)
        if ('type' in body && !['ADDON', 'EXCLUSION'].includes(String(body.type)))
          return invalid(request)
        if (
          'price' in body &&
          (typeof body.price !== 'number' ||
            !Number.isFinite(body.price) ||
            body.price < 0 ||
            body.price > 99999999.99)
        )
          return invalid(request)
        const nextType = (body.type as MenuModifier['type'] | undefined) ?? modifier.type
        const nextPrice = (body.price as number | undefined) ?? modifier.price
        if (nextType === 'EXCLUSION' && nextPrice !== 0) return invalid(request)
        Object.assign(modifier, body)
        return complete(structuredClone(modifier))
      },
    ),
    http.put('*/api/v1/business/places/:placeId/photo', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const accepted = await acceptPhotoUpload(request)
      if (accepted instanceof Response) return accepted
      const oldId = scope.place.photo?.url.split('/').pop()
      if (oldId) media.delete(oldId)
      scope.place.photo = accepted.photo
      return complete(accepted.uploaded)
    }),
    http.delete('*/api/v1/business/places/:placeId/photo', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      const oldId = scope.place.photo?.url.split('/').pop()
      if (oldId) media.delete(oldId)
      scope.place.photo = null
      return new HttpResponse(null, { status: 204 })
    }),
    http.put(
      '*/api/v1/business/places/:placeId/menu/:itemId/photo',
      async ({ request, params }) => {
        const failure = await beforeResponse(request)
        if (failure) return failure
        const scope = guard(request, params.placeId, true)
        if (scope instanceof Response) return scope
        const itemId = Number(params.itemId)
        if (!Number.isSafeInteger(itemId) || itemId < 1) return invalid(request)
        const item = menu.find((entry) => entry.id === itemId)
        if (!item) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Блюдо не найдено.')
        if (item.place_id !== scope.place.id)
          return error(request, 403, 'ACCESS_DENIED', 'Блюдо другой точки.')
        const accepted = await acceptPhotoUpload(request)
        if (accepted instanceof Response) return accepted
        const oldId = item.photo?.url.split('/').pop()
        if (oldId) media.delete(oldId)
        item.photo = accepted.photo
        return complete(accepted.uploaded)
      },
    ),
    http.delete(
      '*/api/v1/business/places/:placeId/menu/:itemId/photo',
      async ({ request, params }) => {
        const failure = await beforeResponse(request)
        if (failure) return failure
        const scope = guard(request, params.placeId, true)
        if (scope instanceof Response) return scope
        const itemId = Number(params.itemId)
        if (!Number.isSafeInteger(itemId) || itemId < 1) return invalid(request)
        const item = menu.find((entry) => entry.id === itemId)
        if (!item) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Блюдо не найдено.')
        if (item.place_id !== scope.place.id)
          return error(request, 403, 'ACCESS_DENIED', 'Блюдо другой точки.')
        const oldId = item.photo?.url.split('/').pop()
        if (oldId) media.delete(oldId)
        item.photo = null
        return new HttpResponse(null, { status: 204 })
      },
    ),
    http.get('*/api/v1/media/:id', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const id = String(params.id ?? '')
      if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id)) {
        return invalid(request)
      }
      const asset = media.get(id)
      const url = `/api/v1/media/${id}`
      const published =
        places.some((place) => place.photo?.url === url) ||
        menu.some((item) => !item.is_archived && item.photo?.url === url)
      if (!asset || !published) {
        return error(request, 404, 'RESOURCE_NOT_FOUND', 'Фотография не найдена.')
      }
      return new HttpResponse(new Uint8Array(asset.bytes), {
        status: 200,
        headers: {
          'Content-Type': asset.contentType,
          'Cache-Control': 'public, max-age=300',
          ETag: `"${id}"`,
        },
      })
    }),
    http.get('*/api/v1/business/places/:placeId/promo-codes', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId)
      if (scope instanceof Response) return scope
      return listPromoPage(request, scope.place.id)
    }),
    http.post('*/api/v1/business/places/:placeId/promo-codes', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId, true)
      if (scope instanceof Response) return scope
      return createPromoRecord(request, scope.place.id)
    }),
    http.delete(
      '*/api/v1/business/places/:placeId/promo-codes/:promoId',
      async ({ request, params }) => {
        const failure = await beforeResponse(request)
        if (failure) return failure
        const scope = guard(request, params.placeId, true)
        if (scope instanceof Response) return scope
        return disablePromoRecord(request, params.promoId, scope.place.id)
      },
    ),
    http.post('*/api/v1/admin/places', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const denied = adminGuard(request)
      if (denied) return denied
      const body: unknown = await request.json().catch(() => null)
      if (
        !record(body) ||
        Object.keys(body).some(
          (key) => !['name', 'address', 'opening_time', 'closing_time'].includes(key),
        ) ||
        !nonBlankText(body.name, 150) ||
        !nonBlankText(body.address, 255) ||
        !hhmmTime(body.opening_time) ||
        !hhmmTime(body.closing_time) ||
        body.opening_time >= body.closing_time
      ) {
        return invalid(request)
      }
      const nextId = places.length ? Math.max(...places.map((entry) => entry.id)) + 1 : 1
      const created: Place = {
        id: nextId,
        photo: null,
        coordinates: null,
        name: body.name,
        address: body.address,
        status: 'OPEN',
        paused_until: null,
        opening_time: body.opening_time,
        closing_time: body.closing_time,
      }
      places.push(created)
      const response = complete(currentPlace(created), 201)
      if (response.type !== 'error') {
        response.headers.set('Location', `/api/v1/business/places/${created.id}`)
      }
      return response
    }),
    http.post('*/api/v1/admin/places/:placeId/managers', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const denied = adminGuard(request)
      if (denied) return denied
      const placeId = Number(params.placeId)
      if (!Number.isSafeInteger(placeId) || placeId < 1) return invalid(request)
      if (!places.some((entry) => entry.id === placeId)) {
        return error(request, 404, 'RESOURCE_NOT_FOUND', 'Точка не найдена.')
      }
      const body: unknown = await request.json().catch(() => null)
      if (
        !record(body) ||
        Object.keys(body).some((key) => !['username', 'full_name', 'password'].includes(key)) ||
        !nonBlankText(body.username, 50) ||
        !nonBlankText(body.full_name, 100) ||
        !text(body.password, 64, true)
      ) {
        return invalid(request)
      }
      const employee = insertEmployeeRecord(
        placeId,
        body.username,
        body.full_name,
        body.password,
        'MANAGER',
      )
      if (!employee) {
        return error(request, 409, 'EMPLOYEE_USERNAME_ALREADY_REGISTERED', 'Логин уже занят.')
      }
      return complete(view(employee), 201)
    }),
    http.get('*/api/v1/admin/promo-codes', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const denied = adminGuard(request)
      if (denied) return denied
      return listPromoPage(request, null)
    }),
    http.post('*/api/v1/admin/promo-codes', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const denied = adminGuard(request)
      if (denied) return denied
      return createPromoRecord(request, null)
    }),
    http.delete('*/api/v1/admin/promo-codes/:promoId', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const denied = adminGuard(request)
      if (denied) return denied
      return disablePromoRecord(request, params.promoId, null)
    }),
    http.all('*/api/v1/admin/*', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const denied = adminGuard(request)
      if (denied) return denied
      return error(request, 403, 'ACCESS_DENIED', 'Операция запрещена.')
    }),
  ]
  return {
    handlers,
    findLogin(username: string, password: string): MockClaims | undefined {
      const employee = employees.find(
        (entry) => entry.username === username && entry.password === password && entry.is_active,
      )
      return employee
        ? {
            employee_id: employee.id,
            place_id: employee.place_id,
            username: employee.username,
            full_name: employee.full_name,
            role: employee.role,
          }
        : undefined
    },
    activeAccount(employeeId: number): MockClaims | undefined {
      const employee = employees.find((entry) => entry.id === employeeId && entry.is_active)
      return employee
        ? {
            employee_id: employee.id,
            place_id: employee.place_id,
            username: employee.username,
            full_name: employee.full_name,
            role: employee.role,
          }
        : undefined
    },
    publicPlaces() {
      return places.map((place) => currentPlace(place))
    },
    publicPlace(id: number) {
      const place = places.find((entry) => entry.id === id)
      return place ? currentPlace(place) : undefined
    },
    reset() {
      employees = makeEmployees()
      places = structuredClone(demoPlaces)
      menu = createDemoMenu()
      promoCodes = createDemoPromoCodes(now())
      pausedOn.clear()
      media.clear()
      photoSerial = 0
    },
  }
}
