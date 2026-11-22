import { http, HttpResponse } from 'msw'
import type { components } from '../shared/api/generated/business'
import { demoAccounts, demoPlaces } from './fixtures'

type Employee = components['schemas']['EmployeeDTO']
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
  const { now, authenticate, beforeResponse, error, complete } = deps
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
  const pausedOn = new Map<number, string>()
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
      name: place.name,
      opening_time: place.opening_time,
      closing_time: place.closing_time,
      status: place.status,
      paused_until: place.paused_until ?? null,
    }
  }
  function guard(request: Request, raw: unknown, staff = false) {
    const session = authenticate(request)
    if (session instanceof Response) return session
    const placeId = Number(raw)
    if (!Number.isSafeInteger(placeId) || placeId < 1) return invalid(request)
    if (session.account.role !== 'MANAGER' || session.account.place_id !== placeId)
      return error(request, 403, 'ACCESS_DENIED', 'Нет доступа к управлению этой точкой.')
    if (staff) {
      const actor = employees.find((entry) => entry.id === session.account.employee_id)
      if (!actor?.is_active)
        return error(request, 401, 'AUTHENTICATION_FAILED', 'Учётная запись недоступна.')
      if (actor.role !== 'MANAGER' || actor.place_id !== placeId)
        return error(request, 403, 'ACCESS_DENIED', 'Права сотрудника изменились.')
    }
    const place = places.find((entry) => entry.id === placeId)
    if (!place) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Точка не найдена.')
    return { session, place: currentPlace(place) }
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
      const scope = guard(request, params.placeId)
      return scope instanceof Response ? scope : HttpResponse.json(managed(scope.place))
    }),
    http.patch('*/api/v1/business/places/:placeId/schedule', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId)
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
    http.post('*/api/v1/business/places/:placeId/pause', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const scope = guard(request, params.placeId)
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
      const scope = guard(request, params.placeId)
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
      if (employees.some((entry) => entry.username === body.username))
        return error(request, 409, 'EMPLOYEE_USERNAME_ALREADY_REGISTERED', 'Логин уже занят.')
      const employee: StoredEmployee = {
        id: Math.max(...employees.map((entry) => entry.id)) + 1,
        place_id: scope.place.id,
        username: body.username,
        full_name: body.full_name,
        password: body.password,
        role: body.role as Employee['role'],
        is_active: true,
        created_at: new Date(now()).toISOString(),
      }
      employees.push(employee)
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
        Object.assign(employee, body)
        return complete(view(employee))
      },
    ),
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
    publicPlace(id: number) {
      const place = places.find((entry) => entry.id === id)
      return place ? currentPlace(place) : undefined
    },
    reset() {
      employees = makeEmployees()
      places = structuredClone(demoPlaces)
      pausedOn.clear()
    },
  }
}
