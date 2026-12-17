import createClient from 'openapi-fetch'
import { z } from 'zod'
import type { paths } from './generated/client'
import { useSessionStore, type SessionContext } from '../../modules/auth/session'
import { ApiError, documentedRefusal, orderLimitMessage } from './errors'
import { recordDiagnostic } from './diagnostics'
import { cartSchema, completedOrdersSchema, errorResponseSchema, menuItemSchema, orderReviewSchema, orderSchema, placeReviewsSchema, placeSchema, promoPreviewResponseSchema, registerResponseSchema, tokenResponseSchema, type AddCartItemRequest, type CreateOrderRequest, type LoginRequest, type OrderReviewRequest, type PromoPreviewRequest, type RegisterRequest } from './schemas'
export { ApiError, errorMessage } from './errors'

const origin = typeof location === 'undefined' ? 'http://localhost' : location.origin
const configuredBase = import.meta.env.VITE_API_BASE_URL || '/api/v1'
export const apiBaseUrl = new URL(configuredBase.replace(/\/$/, ''), origin).toString().replace(/\/$/, '')
const configuredTimeout = Number(import.meta.env.VITE_API_TIMEOUT_MS || 10000)
const timeoutMs = Number.isFinite(configuredTimeout) && configuredTimeout > 0 ? configuredTimeout : 10000
type Context = { signal: AbortSignal; headers: Record<string, string>; fetch: typeof globalThis.fetch }
type Result = { data?: unknown; error?: unknown; response: Response }
const client = createClient<paths>({
  baseUrl: apiBaseUrl,
  credentials: 'same-origin',
  fetch: (request) => globalThis.fetch(request),
})

type RequestOptions = {
  operation: string
  public?: boolean
  mutation?: boolean
  expected: number[]
  signal?: AbortSignal
  captured?: SessionContext
  acceptLate?: boolean
}

async function request<T>(execute: (context: Context) => Promise<Result>, schema: z.ZodType<T> | null, options: RequestOptions): Promise<T> {
  const session = useSessionStore()
  if (!options.public) {
    const minValidity = options.mutation ? 30_000 : 5_000
    if (!session.initialized || !session.hasRemainingValidity(minValidity)) {
      await session.ensureFreshToken(minValidity)
    }
  }
  const captured = options.public ? null : options.captured ?? session.capture()
  if (!options.public && !captured) throw new ApiError('Войдите, чтобы продолжить', { status: 401, code: 'AUTHENTICATION_FAILED', kind: 'http', operation: options.operation })
  if (captured && !session.matches(captured)) throw new ApiError('Сессия изменилась', { kind: 'session-changed' })

  const controller = new AbortController()
  let timedOut = false, dispatched = false
  const abort = () => controller.abort(options.signal?.reason)
  if (options.signal?.aborted) abort()
  options.signal?.addEventListener('abort', abort, { once: true })
  const timer = setTimeout(() => { timedOut = true; controller.abort() }, timeoutMs)

  async function sendOnce(bearerToken: string | null, allowRefresh: boolean): Promise<T> {
    if (controller.signal.aborted) throw new ApiError('Запрос прерван', { kind: 'cancelled' })
    const result = await execute({
      signal: controller.signal,
      headers: bearerToken ? { Authorization: `Bearer ${bearerToken}` } : {},
      fetch: (input, init) => { dispatched = true; return globalThis.fetch(input, init) },
    })
    const { response } = result
    if (captured && !session.matches(captured) && !options.acceptLate) {
      throw new ApiError('Сессия изменилась', { kind: 'session-changed', dispatched, outcomeUnknown: options.mutation === true })
    }
    if (response.status === 204 && options.expected.includes(204)) return null as T
    if (!response.headers.get('content-type')?.toLowerCase().includes('application/json')) {
      throw new ApiError('Ожидался JSON', { status: response.status, kind: 'invalid-response', dispatched, outcomeUnknown: options.mutation === true })
    }
    let payload: unknown
    try {
      const raw = response.ok ? result.data : result.error
      payload = typeof raw === 'string' ? JSON.parse(raw) : raw
    } catch (cause) {
      throw new ApiError('Повреждённый JSON', { status: response.status, kind: 'invalid-response', dispatched, outcomeUnknown: options.mutation === true, cause })
    }
    if (!response.ok) {
      const parsed = errorResponseSchema.safeParse(payload)
      const code = parsed.success ? parsed.data.code : null
      const refused = parsed.success && (parsed.data.status === undefined || parsed.data.status === response.status) && documentedRefusal(options.operation, response.status, code)

      if (
        allowRefresh &&
        response.status === 401 &&
        !options.public &&
        captured &&
        session.matches(captured)
      ) {
        let refreshed = false
        try {
          refreshed = await session.refresh({ failedToken: bearerToken })
        } catch (refreshError) {
          if (refreshError instanceof ApiError && refreshError.kind === 'session-changed') throw refreshError
          if (refreshError instanceof ApiError && (refreshError.status === 401 || refreshError.status === 403)) {
            if (session.matches(captured)) session.logout('unauthorized')
            throw new ApiError('Сервер отклонил запрос', { status: response.status, code, kind: parsed.success ? 'http' : 'invalid-response', dispatched, outcomeUnknown: options.mutation === true && !refused, operation: options.operation })
          }
          throw refreshError
        }
        if (!refreshed) {
          if (session.matches(captured)) session.logout('unauthorized')
          throw new ApiError('Сервер отклонил запрос', { status: response.status, code, kind: parsed.success ? 'http' : 'invalid-response', dispatched, outcomeUnknown: options.mutation === true && !refused, operation: options.operation })
        }
        if (!session.matches(captured)) throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
        if (options.mutation) {
          throw new ApiError('Сессия обновлена. Проверьте данные и повторите действие', { status: 401, kind: 'local', dispatched, outcomeUnknown: false, operation: options.operation })
        }
        return sendOnce(session.token, false)
      }

      if (response.status === 401 && captured && session.matches(captured)) session.logout('unauthorized')
      const limitMessage = refused ? orderLimitMessage(options.operation, response.status, code, parsed.data.message) : undefined
      throw new ApiError(limitMessage ?? 'Сервер отклонил запрос', { status: response.status, code, kind: parsed.success ? 'http' : 'invalid-response', dispatched, outcomeUnknown: options.mutation === true && !refused, operation: options.operation })
    }
    if (!options.expected.includes(response.status)) throw new ApiError('Неожиданный статус ответа', { status: response.status, kind: 'invalid-response', dispatched, outcomeUnknown: options.mutation === true })
    if (!schema) throw new ApiError('Ожидался ответ без тела', { status: response.status, kind: 'invalid-response', dispatched, outcomeUnknown: options.mutation === true })
    const parsed = schema.safeParse(payload)
    if (!parsed.success) throw new ApiError('Некорректные данные ответа', { status: response.status, kind: 'invalid-response', dispatched, outcomeUnknown: options.mutation === true, cause: parsed.error })
    return parsed.data
  }

  try {
    return await sendOnce(captured ? session.token : null, true)
  } catch (error) {
    const classified = error instanceof ApiError ? error : new ApiError('Ошибка запроса', { kind: timedOut ? 'timeout' : controller.signal.aborted ? 'cancelled' : 'network', dispatched, outcomeUnknown: options.mutation === true && dispatched, cause: error })
    recordDiagnostic({ operation: options.operation, kind: classified.kind, status: classified.status, unknown: classified.outcomeUnknown })
    throw classified
  } finally { clearTimeout(timer); options.signal?.removeEventListener('abort', abort) }
}

export const api = {
  listPlaces: (signal?: AbortSignal) => request((ctx) => client.GET('/business/places', { ...ctx, parseAs: 'text' }), z.array(placeSchema), { operation: 'listPlaces', public: true, expected: [200], signal }),
  getPlace: (placeId: number, signal?: AbortSignal) => request((ctx) => client.GET('/business/places/{placeId}', { ...ctx, params: { path: { placeId } }, parseAs: 'text' }), placeSchema, { operation: 'getPlace', public: true, expected: [200], signal }),
  getMenu: (placeId: number, signal?: AbortSignal) => request((ctx) => client.GET('/places/{placeId}/menu', { ...ctx, params: { path: { placeId } }, parseAs: 'text' }), z.array(menuItemSchema), { operation: 'getMenu', public: true, expected: [200], signal }),
  getPlaceReviews: (placeId: number, query: { limit?: number; cursor?: string } = {}, signal?: AbortSignal) => request(
    (ctx) => client.GET('/places/{placeId}/reviews', { ...ctx, params: { path: { placeId }, query }, parseAs: 'text' }), placeReviewsSchema,
    { operation: 'getPlaceReviews', expected: [200], signal },
  ),
  listFavorites: (signal?: AbortSignal, captured?: SessionContext) => request((ctx) => client.GET('/favorites', { ...ctx, parseAs: 'text' }), z.array(placeSchema), { operation: 'listFavorites', expected: [200], signal, captured }),
  addFavorite: (placeId: number, captured: SessionContext) => request((ctx) => client.PUT('/favorites/{placeId}', { ...ctx, params: { path: { placeId } }, parseAs: 'text' }), null, { operation: 'addFavorite', mutation: true, expected: [204], captured }),
  removeFavorite: (placeId: number, captured: SessionContext) => request((ctx) => client.DELETE('/favorites/{placeId}', { ...ctx, params: { path: { placeId } }, parseAs: 'text' }), null, { operation: 'removeFavorite', mutation: true, expected: [204], captured }),
  register: (body: RegisterRequest, signal?: AbortSignal) => request((ctx) => client.POST('/auth/register', { ...ctx, body, parseAs: 'text' }), registerResponseSchema, { operation: 'register', public: true, mutation: true, expected: [201], signal }),
  login: async (body: LoginRequest, signal?: AbortSignal) => {
    await useSessionStore().waitForPendingLogout()
    return request((ctx) => client.POST('/auth/login', { ...ctx, body, parseAs: 'text' }), tokenResponseSchema, { operation: 'login', public: true, expected: [200], signal })
  },
  refreshSession: (signal?: AbortSignal) => request(
    (ctx) => client.POST('/auth/refresh', { ...ctx, params: { header: { 'X-Auth-Request': '1' } }, parseAs: 'text' }),
    tokenResponseSchema,
    { operation: 'refreshSession', public: true, expected: [200], signal },
  ),
  logoutSession: (signal?: AbortSignal) => request(
    (ctx) => client.POST('/auth/logout', { ...ctx, params: { header: { 'X-Auth-Request': '1' } }, keepalive: true, parseAs: 'text' }),
    null,
    { operation: 'logoutSession', public: true, expected: [204], signal },
  ),
  getCart: (signal?: AbortSignal) => request((ctx) => client.GET('/cart', { ...ctx, parseAs: 'text' }), cartSchema, { operation: 'getCart', expected: [200], signal }),
  addCartItem: (body: AddCartItemRequest, signal?: AbortSignal) => request((ctx) => client.POST('/cart/items', { ...ctx, body, parseAs: 'text' }), cartSchema, { operation: 'addCartItem', mutation: true, expected: [200, 201], signal }),
  updateCartItem: (itemId: number, quantity: number, signal?: AbortSignal) => request((ctx) => client.PATCH('/cart/items/{itemId}', { ...ctx, params: { path: { itemId } }, body: { quantity }, parseAs: 'text' }), cartSchema, { operation: 'updateCartItem', mutation: true, expected: [200], signal }),
  removeCartItem: (itemId: number, signal?: AbortSignal) => request((ctx) => client.DELETE('/cart/items/{itemId}', { ...ctx, params: { path: { itemId } }, parseAs: 'text' }), cartSchema, { operation: 'removeCartItem', mutation: true, expected: [200], signal }),
  clearCart: (signal?: AbortSignal) => request((ctx) => client.DELETE('/cart', { ...ctx, parseAs: 'text' }), null, { operation: 'clearCart', mutation: true, expected: [204], signal }),
  previewPromoCode: (body: PromoPreviewRequest, signal?: AbortSignal) => request(
    (ctx) => client.POST('/cart/promo-code/preview', { ...ctx, body, parseAs: 'text' }), promoPreviewResponseSchema,
    { operation: 'previewPromoCode', expected: [200], signal },
  ),
  createOrder: (body: CreateOrderRequest = {}, signal?: AbortSignal) => request((ctx) => client.POST('/orders', { ...ctx, body, parseAs: 'text' }), orderSchema, { operation: 'createOrder', mutation: true, expected: [201], signal }),
  getActiveOrders: (signal?: AbortSignal) => request((ctx) => client.GET('/orders/active', { ...ctx, parseAs: 'text' }), z.array(orderSchema), { operation: 'getActiveOrders', expected: [200], signal }),
  getCompletedOrders: (query: { limit?: number; cursor?: string } = {}, signal?: AbortSignal) => request(
    (ctx) => client.GET('/orders/completed', { ...ctx, params: { query }, parseAs: 'text' }), completedOrdersSchema,
    { operation: 'getCompletedOrders', expected: [200], signal },
  ),
  getLatestOrder: (signal?: AbortSignal) => request((ctx) => client.GET('/orders/latest', { ...ctx, parseAs: 'text' }), orderSchema.nullable(), { operation: 'getLatestOrder', expected: [200, 204], signal }),
  getOrder: (orderId: number, signal?: AbortSignal) => request((ctx) => client.GET('/orders/{orderId}', { ...ctx, params: { path: { orderId } }, parseAs: 'text' }), orderSchema, { operation: 'getOrder', expected: [200], signal }),
  submitOrderReview: (orderId: number, body: OrderReviewRequest, signal?: AbortSignal, captured?: SessionContext) => request(
    (ctx) => client.POST('/orders/{orderId}/review', { ...ctx, params: { path: { orderId } }, body, parseAs: 'text' }), orderReviewSchema,
    { operation: 'submitOrderReview', mutation: true, expected: [200, 201], signal, captured },
  ),
}
export const createOrderCaptured = (captured: SessionContext, body: CreateOrderRequest, key: string) => request(
  (ctx) => client.POST('/orders', { ...ctx, headers: { ...ctx.headers, 'Idempotency-Key': key }, body, parseAs: 'text' }),
  orderSchema, { operation: 'createOrder', mutation: true, expected: [201], captured, acceptLate: true },
)
