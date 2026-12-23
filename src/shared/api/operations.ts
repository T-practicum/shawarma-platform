import { z } from 'zod'
import { decodeEmployeeToken, useSessionStore } from '../../modules/auth/session'
import { buildOrderStatusBody } from '../lib/orders'
import { validatePhotoFile } from '../lib/media'
import { apiClient, apiRequest } from './client'
import { ApiError } from './errors'
import {
  employeeSchema,
  employeesSchema,
  employeeCreateSchema,
  employeeUpdateSchema,
  employeeUsernameSchema,
  adminPlaceCreateSchema,
  adminManagerCreateSchema,
  isWellFormedUnicode,
  managedPlaceSchema,
  menuItemCreateSchema,
  menuItemSchema,
  menuItemsSchema,
  menuItemUpdateSchema,
  menuModifierCreateSchema,
  menuModifierSchema,
  menuModifierUpdateSchema,
  placeScheduleUpdateSchema,
  placeCoordinatesUpdateSchema,
  placePauseSchema,
  placeStatusResponseSchema,
  placePromoCodesPageSchema,
  placesSchema,
  promoCodeCreateSchema,
  promoCodeCreatedSchema,
  kitchenOrderSchema,
  placeSchema,
  queueSchema,
  safeIdSchema,
  stopListItemKey,
  stopListResponseSchema,
  stopListSchema,
  stopListUpdateSchema,
  tokenResponseSchema,
  uploadedPhotoSchema,
  type KitchenOrder,
  type MenuItem,
  type MenuItemCreate,
  type MenuItemUpdate,
  type MenuModifier,
  type MenuModifierCreate,
  type MenuModifierUpdate,
  type OrderStatusCommand,
  type Place,
  type TokenResponse,
  type Employee,
  type EmployeeCreate,
  type EmployeeUpdate,
  type AdminPlaceCreate,
  type AdminManagerCreate,
  type ManagedPlace,
  type PlaceCoordinatesUpdate,
  type PlaceScheduleUpdate,
  type PlacePause,
  type PlaceStatusResponse,
  type PlacePromoCodesPage,
  type PromoCodeCreate,
  type PromoCodeCreated,
  type StopListItem,
  type StopListResponse,
  type StopListUpdate,
  type UploadedPhoto,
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
  await useSessionStore().waitForPendingLogout()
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

export async function refreshSession(signal?: AbortSignal): Promise<TokenResponse> {
  const response = await apiRequest<TokenResponse>(
    (context) =>
      apiClient.POST('/business/auth/refresh', {
        ...context,
        params: { header: { 'X-Auth-Request': '1' } },
      }),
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

export async function logoutSession(signal?: AbortSignal): Promise<void> {
  await apiRequest<undefined>(
    (context) =>
      apiClient.POST('/business/auth/logout', {
        ...context,
        params: { header: { 'X-Auth-Request': '1' } },
        keepalive: true,
      }),
    z.undefined(),
    { public: true, expectedStatus: 204, signal },
  )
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

export async function updatePlaceCoordinates(
  placeId: number,
  changes: PlaceCoordinatesUpdate,
  signal?: AbortSignal,
): Promise<ManagedPlace> {
  requirePlace(placeId)
  const body = requestBody<PlaceCoordinatesUpdate>(placeCoordinatesUpdateSchema, changes)
  return apiRequest<ManagedPlace>(
    (context) =>
      apiClient.PATCH('/business/places/{placeId}/coordinates', {
        ...context,
        params: { path: { placeId } },
        body,
      }),
    managedPlaceSchema.refine((place) => place.place_id === placeId),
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

export async function getStopList(placeId: number, signal?: AbortSignal): Promise<MenuItem[]> {
  requirePlace(placeId)
  return apiRequest<MenuItem[]>(
    (context) =>
      apiClient.GET('/business/places/{placeId}/stop-list', {
        ...context,
        params: { path: { placeId } },
      }),
    stopListSchema.refine((items) => items.every((item) => item.place_id === placeId)),
    { signal },
  )
}

export async function updateStopList(
  placeId: number,
  items: StopListItem[],
  signal?: AbortSignal,
): Promise<StopListResponse> {
  requirePlace(placeId)
  const body = requestBody<StopListUpdate>(stopListUpdateSchema, { items })
  const expected = new Map(body.items.map((item) => [stopListItemKey(item), item.is_available]))
  return apiRequest<StopListResponse>(
    (context) =>
      apiClient.POST('/business/places/{placeId}/stop-list', {
        ...context,
        params: { path: { placeId } },
        body,
      }),
    stopListResponseSchema.refine(
      (result) =>
        result.place_id === placeId &&
        result.items.length === expected.size &&
        result.items.every((item) => expected.get(stopListItemKey(item)) === item.is_available),
    ),
    { mutation: true, signal },
  )
}

export async function getManagedMenu(placeId: number, signal?: AbortSignal): Promise<MenuItem[]> {
  requirePlace(placeId)
  return apiRequest<MenuItem[]>(
    (context) =>
      apiClient.GET('/business/places/{placeId}/menu', {
        ...context,
        params: { path: { placeId } },
      }),
    menuItemsSchema.refine((items) => items.every((item) => item.place_id === placeId)),
    { manager: true, signal },
  )
}

export async function createMenuItem(
  placeId: number,
  request: MenuItemCreate,
  signal?: AbortSignal,
): Promise<MenuItem> {
  requirePlace(placeId)
  const body = requestBody<MenuItemCreate>(menuItemCreateSchema, request)
  return apiRequest<MenuItem>(
    (context) =>
      apiClient.POST('/business/places/{placeId}/menu', {
        ...context,
        params: { path: { placeId } },
        body,
      }),
    menuItemSchema.refine(
      (item) =>
        item.place_id === placeId &&
        item.name === body.name &&
        item.category === body.category &&
        item.base_price === body.base_price &&
        item.cooking_time === body.cooking_time,
    ),
    { mutation: true, manager: true, expectedStatus: 201, signal },
  )
}

export async function updateMenuItem(
  placeId: number,
  itemId: number,
  request: MenuItemUpdate,
  signal?: AbortSignal,
): Promise<MenuItem> {
  requirePlace(placeId)
  requireId(itemId)
  const body = requestBody<MenuItemUpdate>(menuItemUpdateSchema, request)
  return apiRequest<MenuItem>(
    (context) =>
      apiClient.PATCH('/business/places/{placeId}/menu/{itemId}', {
        ...context,
        params: { path: { placeId, itemId } },
        body,
      }),
    menuItemSchema.refine(
      (item) =>
        item.id === itemId &&
        item.place_id === placeId &&
        (body.name === undefined || item.name === body.name) &&
        (body.category === undefined || item.category === body.category) &&
        (body.base_price === undefined || item.base_price === body.base_price) &&
        (body.cooking_time === undefined || item.cooking_time === body.cooking_time) &&
        (body.is_archived === undefined || item.is_archived === body.is_archived),
    ),
    { mutation: true, manager: true, signal },
  )
}

export async function createMenuModifier(
  placeId: number,
  itemId: number,
  request: MenuModifierCreate,
  signal?: AbortSignal,
): Promise<MenuModifier> {
  requirePlace(placeId)
  requireId(itemId)
  const body = requestBody<MenuModifierCreate>(menuModifierCreateSchema, request)
  return apiRequest<MenuModifier>(
    (context) =>
      apiClient.POST('/business/places/{placeId}/menu/{itemId}/modifiers', {
        ...context,
        params: { path: { placeId, itemId } },
        body,
      }),
    menuModifierSchema.refine(
      (modifier) =>
        modifier.name === body.name &&
        modifier.type === body.type &&
        modifier.price === body.price,
    ),
    { mutation: true, manager: true, expectedStatus: 201, signal },
  )
}

export async function updateMenuModifier(
  placeId: number,
  itemId: number,
  modifierId: number,
  request: MenuModifierUpdate,
  signal?: AbortSignal,
): Promise<MenuModifier> {
  requirePlace(placeId)
  requireId(itemId)
  requireId(modifierId)
  const body = requestBody<{
    name?: string
    price?: number
    type?: 'ADDON' | 'EXCLUSION'
  }>(menuModifierUpdateSchema, request)
  return apiRequest<MenuModifier>(
    (context) =>
      apiClient.PATCH('/business/places/{placeId}/menu/{itemId}/modifiers/{modifierId}', {
        ...context,
        params: { path: { placeId, itemId, modifierId } },
        body: body as MenuModifierUpdate,
      }),
    menuModifierSchema.refine(
      (modifier) =>
        modifier.id === modifierId &&
        (body.name === undefined || modifier.name === body.name) &&
        (body.type === undefined || modifier.type === body.type) &&
        (body.price === undefined || modifier.price === body.price),
    ),
    { mutation: true, manager: true, signal },
  )
}

function buildPhotoFormData(file: File): FormData {
  const issue = validatePhotoFile(file)
  if (issue) throw new ApiError(issue, { kind: 'validation' })
  const form = new FormData()
  form.append('file', file)
  return form
}

export async function uploadPlacePhoto(
  placeId: number,
  file: File,
  signal?: AbortSignal,
): Promise<UploadedPhoto> {
  requirePlace(placeId)
  const form = buildPhotoFormData(file)
  return apiRequest<UploadedPhoto>(
    (context) =>
      apiClient.PUT('/business/places/{placeId}/photo', {
        ...context,
        params: { path: { placeId } },
        body: form as unknown as { file: string },
      }),
    uploadedPhotoSchema,
    { mutation: true, manager: true, signal },
  )
}

export async function removePlacePhoto(placeId: number, signal?: AbortSignal): Promise<void> {
  requirePlace(placeId)
  await apiRequest<undefined>(
    (context) =>
      apiClient.DELETE('/business/places/{placeId}/photo', {
        ...context,
        params: { path: { placeId } },
      }),
    z.undefined(),
    { mutation: true, manager: true, expectedStatus: 204, signal },
  )
}

export async function uploadMenuItemPhoto(
  placeId: number,
  itemId: number,
  file: File,
  signal?: AbortSignal,
): Promise<UploadedPhoto> {
  requirePlace(placeId)
  requireId(itemId)
  const form = buildPhotoFormData(file)
  return apiRequest<UploadedPhoto>(
    (context) =>
      apiClient.PUT('/business/places/{placeId}/menu/{itemId}/photo', {
        ...context,
        params: { path: { placeId, itemId } },
        body: form as unknown as { file: string },
      }),
    uploadedPhotoSchema,
    { mutation: true, manager: true, signal },
  )
}

export async function removeMenuItemPhoto(
  placeId: number,
  itemId: number,
  signal?: AbortSignal,
): Promise<void> {
  requirePlace(placeId)
  requireId(itemId)
  await apiRequest<undefined>(
    (context) =>
      apiClient.DELETE('/business/places/{placeId}/menu/{itemId}/photo', {
        ...context,
        params: { path: { placeId, itemId } },
      }),
    z.undefined(),
    { mutation: true, manager: true, expectedStatus: 204, signal },
  )
}

export async function getPlacePromoCodes(
  placeId: number,
  options: { limit?: number; cursor?: string } = {},
  signal?: AbortSignal,
): Promise<PlacePromoCodesPage> {
  requirePlace(placeId)
  if (
    options.limit !== undefined &&
    (!Number.isInteger(options.limit) || options.limit < 1 || options.limit > 100)
  ) {
    throw new ApiError('Некорректный размер страницы промокодов.', { kind: 'validation' })
  }
  if (options.cursor !== undefined && !options.cursor.trim()) {
    throw new ApiError('Некорректный курсор списка промокодов.', { kind: 'validation' })
  }
  const query: { limit?: number; cursor?: string } = {}
  if (options.limit !== undefined) query.limit = options.limit
  if (options.cursor !== undefined) query.cursor = options.cursor
  return apiRequest<PlacePromoCodesPage>(
    (context) =>
      apiClient.GET('/business/places/{placeId}/promo-codes', {
        ...context,
        params: { path: { placeId }, query },
      }),
    placePromoCodesPageSchema,
    { manager: true, signal },
  )
}

export async function createPlacePromoCode(
  placeId: number,
  request: PromoCodeCreate,
  signal?: AbortSignal,
): Promise<PromoCodeCreated> {
  requirePlace(placeId)
  const body = requestBody<PromoCodeCreate>(promoCodeCreateSchema, request)
  return apiRequest<PromoCodeCreated>(
    (context) =>
      apiClient.POST('/business/places/{placeId}/promo-codes', {
        ...context,
        params: { path: { placeId } },
        body,
      }),
    promoCodeCreatedSchema.refine((created) => created.code === body.code),
    { mutation: true, manager: true, expectedStatus: 201, signal },
  )
}

export async function disablePlacePromoCode(
  placeId: number,
  promoId: number,
  signal?: AbortSignal,
): Promise<void> {
  requirePlace(placeId)
  requireId(promoId)
  await apiRequest<undefined>(
    (context) =>
      apiClient.DELETE('/business/places/{placeId}/promo-codes/{promoId}', {
        ...context,
        params: { path: { placeId, promoId } },
      }),
    z.undefined(),
    { mutation: true, manager: true, expectedStatus: 204, signal },
  )
}

function adminHeaders(headers: Record<string, string>, adminPassword: string) {
  if (!adminPassword.trim()) {
    throw new ApiError('Введите пароль администратора.', { kind: 'validation' })
  }
  if (Array.from(adminPassword).some((character) => (character.codePointAt(0) ?? 0) > 0xff)) {
    throw new ApiError('Пароль администратора содержит недопустимые для HTTP-заголовка символы.', {
      kind: 'validation',
    })
  }
  return { ...headers, 'X-Admin-Password': adminPassword }
}

export async function listPlaces(signal?: AbortSignal): Promise<Place[]> {
  return apiRequest<Place[]>(
    (context) => apiClient.GET('/business/places', context),
    placesSchema,
    { public: true, signal },
  )
}

export async function createAdminPlace(
  adminPassword: string,
  request: AdminPlaceCreate,
  signal?: AbortSignal,
): Promise<Place> {
  const body = requestBody<AdminPlaceCreate>(adminPlaceCreateSchema, request)
  return apiRequest<Place>(
    (context) =>
      apiClient.POST('/admin/places', {
        ...context,
        headers: adminHeaders(context.headers, adminPassword),
        body,
      }),
    placeSchema,
    { public: true, mutation: true, expectedStatus: 201, signal },
  )
}

export async function createAdminManager(
  adminPassword: string,
  placeId: number,
  request: AdminManagerCreate,
  signal?: AbortSignal,
): Promise<Employee> {
  requireId(placeId)
  const body = requestBody<AdminManagerCreate>(adminManagerCreateSchema, request)
  return apiRequest<Employee>(
    (context) =>
      apiClient.POST('/admin/places/{placeId}/managers', {
        ...context,
        headers: adminHeaders(context.headers, adminPassword),
        params: { path: { placeId } },
        body,
      }),
    employeeSchema.refine(
      (employee) => employee.place_id === placeId && employee.role === 'MANAGER',
    ),
    { public: true, mutation: true, expectedStatus: 201, signal },
  )
}

export async function listAdminPromoCodes(
  adminPassword: string,
  options: { limit?: number; cursor?: string } = {},
  signal?: AbortSignal,
): Promise<PlacePromoCodesPage> {
  if (
    options.limit !== undefined &&
    (!Number.isInteger(options.limit) || options.limit < 1 || options.limit > 100)
  ) {
    throw new ApiError('Некорректный размер страницы промокодов.', { kind: 'validation' })
  }
  if (options.cursor !== undefined && !options.cursor.trim()) {
    throw new ApiError('Некорректный курсор списка промокодов.', { kind: 'validation' })
  }
  const query: { limit?: number; cursor?: string } = {}
  if (options.limit !== undefined) query.limit = options.limit
  if (options.cursor !== undefined) query.cursor = options.cursor
  return apiRequest<PlacePromoCodesPage>(
    (context) =>
      apiClient.GET('/admin/promo-codes', {
        ...context,
        headers: adminHeaders(context.headers, adminPassword),
        params: { query },
      }),
    placePromoCodesPageSchema,
    { public: true, signal },
  )
}

export async function createAdminPromoCode(
  adminPassword: string,
  request: PromoCodeCreate,
  signal?: AbortSignal,
): Promise<PromoCodeCreated> {
  const body = requestBody<PromoCodeCreate>(promoCodeCreateSchema, request)
  return apiRequest<PromoCodeCreated>(
    (context) =>
      apiClient.POST('/admin/promo-codes', {
        ...context,
        headers: adminHeaders(context.headers, adminPassword),
        body,
      }),
    promoCodeCreatedSchema.refine((created) => created.code === body.code),
    { public: true, mutation: true, expectedStatus: 201, signal },
  )
}

export async function disableAdminPromoCode(
  adminPassword: string,
  promoId: number,
  signal?: AbortSignal,
): Promise<void> {
  requireId(promoId)
  await apiRequest<undefined>(
    (context) =>
      apiClient.DELETE('/admin/promo-codes/{promoId}', {
        ...context,
        headers: adminHeaders(context.headers, adminPassword),
        params: { path: { promoId } },
      }),
    z.undefined(),
    { public: true, mutation: true, expectedStatus: 204, signal },
  )
}
