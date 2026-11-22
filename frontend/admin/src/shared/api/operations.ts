import { decodeEmployeeToken, useSessionStore } from '../../modules/auth/session'
import { buildOrderStatusBody } from '../lib/orders'
import { apiClient, apiRequest } from './client'
import { ApiError } from './errors'
import type { z } from 'zod'
import {
  employeeSchema,
  employeesSchema,
  employeeCreateSchema,
  employeeUpdateSchema,
  employeeUsernameSchema,
  isWellFormedUnicode,
  managedPlaceSchema,
  placeScheduleUpdateSchema,
  placePauseSchema,
  placeStatusResponseSchema,
  kitchenOrderSchema,
  placeSchema,
  queueSchema,
  safeIdSchema,
  tokenResponseSchema,
  type KitchenOrder,
  type OrderStatusCommand,
  type Place,
  type TokenResponse,
  type Employee,
  type EmployeeCreate,
  type EmployeeUpdate,
  type ManagedPlace,
  type PlaceScheduleUpdate,
  type PlacePause,
  type PlaceStatusResponse,
} from './models'

function requireId(value: number) {
  if (!safeIdSchema.safeParse(value).success)
    throw new ApiError('Некорректный идентификатор. Вернитесь к списку и обновите данные.', {
      kind: 'validation',
    })
}

function requirePlace(placeId: number) {
  requireId(placeId)
  const session = useSessionStore()
  if (!session.ensureCurrent())
    throw new ApiError('Authentication required', { kind: 'http', status: 401 })
  if (session.employee?.place_id !== placeId)
    throw new ApiError('Нет доступа к этой точке.', {
      kind: 'http',
      status: 403,
      code: 'ACCESS_DENIED',
    })
}

export async function login(
  credentials: { username: string; password: string },
  signal?: AbortSignal,
): Promise<TokenResponse> {
  if (
    !employeeUsernameSchema.safeParse(credentials.username).success ||
    !credentials.password.length ||
    !isWellFormedUnicode(credentials.password)
  )
    throw new ApiError('Введите логин (до 50 символов) и пароль.', { kind: 'validation' })
  const response = await apiRequest<TokenResponse>(
    (context) => apiClient.POST('/business/auth/login', { ...context, body: credentials }),
    tokenResponseSchema,
    { public: true, signal },
  )
  try {
    decodeEmployeeToken(response.access_token)
  } catch (cause) {
    throw new ApiError('Invalid session token', { kind: 'invalid-response', status: 200, cause })
  }
  return response
}

function requestBody<T>(schema: z.ZodTypeAny, value: unknown): T {
  const parsed = schema.safeParse(value)
  if (!parsed.success)
    throw new ApiError(parsed.error.issues[0]?.message || 'Проверьте введённые данные.', {
      kind: 'validation',
    })
  return parsed.data as T
}

export async function getCurrentEmployee(signal?: AbortSignal): Promise<Employee> {
  const session = useSessionStore()
  const employee = await apiRequest<Employee>(
    (context) => apiClient.GET('/business/auth/me', context),
    employeeSchema,
    { signal },
  )
  const claims = session.employee
  if (
    !claims ||
    employee.id !== claims.employee_id ||
    employee.place_id !== claims.place_id ||
    employee.username !== claims.sub ||
    !employee.is_active
  ) {
    session.logout('invalid-session')
    throw new ApiError('Профиль не соответствует сессии. Войдите снова.', {
      kind: 'session-changed',
    })
  }
  return employee
}

export async function getManagedPlace(
  placeId: number,
  signal?: AbortSignal,
): Promise<ManagedPlace> {
  requirePlace(placeId)
  return apiRequest<ManagedPlace>(
    (context) =>
      apiClient.GET('/business/places/{placeId}/status', {
        ...context,
        params: { path: { placeId } },
      }),
    managedPlaceSchema.refine((place) => place.place_id === placeId),
    { manager: true, signal },
  )
}

export async function updatePlaceSchedule(
  placeId: number,
  changes: PlaceScheduleUpdate,
  signal?: AbortSignal,
): Promise<ManagedPlace> {
  requirePlace(placeId)
  const body = requestBody<PlaceScheduleUpdate>(placeScheduleUpdateSchema, changes)
  return apiRequest<ManagedPlace>(
    (context) =>
      apiClient.PATCH('/business/places/{placeId}/schedule', {
        ...context,
        params: { path: { placeId } },
        body,
      }),
    managedPlaceSchema.refine(
      (place) =>
        place.place_id === placeId &&
        (body.opening_time === undefined || body.opening_time === place.opening_time) &&
        (body.closing_time === undefined || body.closing_time === place.closing_time),
    ),
    { mutation: true, manager: true, signal },
  )
}

export async function pausePlace(
  placeId: number,
  request: PlacePause,
  signal?: AbortSignal,
): Promise<PlaceStatusResponse> {
  requirePlace(placeId)
  const body = requestBody<PlacePause>(placePauseSchema, request)
  return apiRequest<PlaceStatusResponse>(
    (context) =>
      apiClient.POST('/business/places/{placeId}/pause', {
        ...context,
        params: { path: { placeId } },
        body,
      }),
    placeStatusResponseSchema.refine((place) => place.place_id === placeId),
    { mutation: true, manager: true, signal },
  )
}

export async function resumePlace(
  placeId: number,
  signal?: AbortSignal,
): Promise<PlaceStatusResponse> {
  requirePlace(placeId)
  return apiRequest<PlaceStatusResponse>(
    (context) =>
      apiClient.POST('/business/places/{placeId}/resume', {
        ...context,
        params: { path: { placeId } },
      }),
    placeStatusResponseSchema.refine((place) => place.place_id === placeId),
    { mutation: true, manager: true, signal },
  )
}

export async function getEmployees(placeId: number, signal?: AbortSignal): Promise<Employee[]> {
  requirePlace(placeId)
  return apiRequest<Employee[]>(
    (context) =>
      apiClient.GET('/business/places/{placeId}/employees', {
        ...context,
        params: { path: { placeId } },
      }),
    employeesSchema.refine((employees) =>
      employees.every((employee) => employee.place_id === placeId),
    ),
    { manager: true, signal },
  )
}

export async function createEmployee(
  placeId: number,
  request: EmployeeCreate,
  signal?: AbortSignal,
): Promise<Employee> {
  requirePlace(placeId)
  const body = requestBody<EmployeeCreate>(employeeCreateSchema, request)
  return apiRequest<Employee>(
    (context) =>
      apiClient.POST('/business/places/{placeId}/employees', {
        ...context,
        params: { path: { placeId } },
        body,
      }),
    employeeSchema.refine(
      (employee) =>
        employee.place_id === placeId && employee.username === body.username && employee.is_active,
    ),
    { mutation: true, manager: true, expectedStatus: 201, signal },
  )
}

export async function updateEmployee(
  placeId: number,
  employeeId: number,
  request: EmployeeUpdate,
  signal?: AbortSignal,
): Promise<Employee> {
  requirePlace(placeId)
  requireId(employeeId)
  const body = requestBody<EmployeeUpdate>(employeeUpdateSchema, request)
  if (
    useSessionStore().employee?.employee_id === employeeId &&
    (body.is_active === false || body.role === 'COOK')
  )
    throw new ApiError('Нельзя отключить себя или понизить собственную роль.', {
      kind: 'http',
      status: 409,
      code: 'EMPLOYEE_SELF_LOCKOUT_NOT_ALLOWED',
    })
  return apiRequest<Employee>(
    (context) =>
      apiClient.PATCH('/business/places/{placeId}/employees/{employeeId}', {
        ...context,
        params: { path: { placeId, employeeId } },
        body,
      }),
    employeeSchema.refine(
      (employee) =>
        employee.id === employeeId &&
        employee.place_id === placeId &&
        (body.full_name === undefined || body.full_name === employee.full_name) &&
        (body.role === undefined || body.role === employee.role) &&
        (body.is_active === undefined || body.is_active === employee.is_active),
    ),
    { mutation: true, manager: true, signal },
  )
}

export async function getOrders(placeId: number, signal?: AbortSignal): Promise<KitchenOrder[]> {
  requirePlace(placeId)
  return apiRequest<KitchenOrder[]>(
    (context) =>
      apiClient.GET('/kitchen/orders', { ...context, params: { query: { place_id: placeId } } }),
    queueSchema.refine((orders) => orders.every((order) => order.place_id === placeId)),
    { signal },
  )
}

export async function getOrder(orderId: number, signal?: AbortSignal): Promise<KitchenOrder> {
  requireId(orderId)
  const placeId = useSessionStore().employee?.place_id
  return apiRequest<KitchenOrder>(
    (context) =>
      apiClient.GET('/kitchen/orders/{orderId}', { ...context, params: { path: { orderId } } }),
    kitchenOrderSchema.refine((order) => order.order_id === orderId && order.place_id === placeId),
    { signal },
  )
}

export async function changeOrderStatus(
  order: KitchenOrder,
  command: OrderStatusCommand,
  signal?: AbortSignal,
): Promise<KitchenOrder> {
  requirePlace(order.place_id)
  requireId(order.order_id)
  const body = buildOrderStatusBody(order, command)
  return apiRequest<KitchenOrder>(
    (context) =>
      apiClient.PATCH('/kitchen/orders/{orderId}/status', {
        ...context,
        params: { path: { orderId: order.order_id } },
        body,
      }),
    kitchenOrderSchema.refine(
      (updated) =>
        updated.order_id === order.order_id &&
        updated.place_id === order.place_id &&
        updated.status === body.status &&
        (body.status !== 'CANCELLED' || updated.cancellation_reason === body.cancellation_reason),
    ),
    { mutation: true, signal },
  )
}

export async function getPlace(placeId: number, signal?: AbortSignal): Promise<Place> {
  requirePlace(placeId)
  return apiRequest<Place>(
    (context) =>
      apiClient.GET('/business/places/{placeId}', { ...context, params: { path: { placeId } } }),
    placeSchema.refine((place) => place.id === placeId),
    { public: true, signal },
  )
}
