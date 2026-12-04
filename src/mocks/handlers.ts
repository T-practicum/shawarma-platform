import { delay, http, HttpResponse } from 'msw'
import type { components } from '../shared/api/generated/business'
import { createDemoOrders, demoAccounts } from './fixtures'
import { createManagementMock, type MockClaims } from './management'

type KitchenOrder = components['schemas']['KitchenOrder']
type StatusUpdate = components['schemas']['OrderStatusUpdateRequest']
type TokenResponse = components['schemas']['TokenResponse']
type Session = { account: MockClaims; expiresAt: number }
type Failure = 'server-error' | 'network-error' | 'html-response' | 'lost-response'
type SessionStorage = Pick<Storage, 'getItem' | 'setItem' | 'removeItem'>
const sessionsKey = 'shawarma.demo.issued-sessions'

const activeStatuses = ['ACCEPTED', 'COOKING', 'READY'] as const
const reasons = [
  'OUT_OF_STOCK',
  'KITCHEN_OVERLOADED',
  'TECHNICAL_FAILURE',
  'CLIENT_CANCELLED',
  'CLIENT_NO_SHOW',
] as const

function jsonRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

function hasUnpairedSurrogate(value: string): boolean {
  for (let index = 0; index < value.length; index += 1) {
    const code = value.charCodeAt(index)
    if (code >= 0xdc00 && code <= 0xdfff) return true
    if (code >= 0xd800 && code <= 0xdbff) {
      const next = value.charCodeAt(++index)
      if (!(next >= 0xdc00 && next <= 0xdfff)) return true
    }
  }
  return false
}

function base64Url(value: unknown): string {
  const bytes = new TextEncoder().encode(JSON.stringify(value))
  return btoa(Array.from(bytes, (byte) => String.fromCharCode(byte)).join(''))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replace(/=+$/, '')
}

export function createMockApi(
  options: { now?: () => number; latency?: number; storage?: SessionStorage } = {},
) {
  const now = options.now ?? Date.now
  let orders = createDemoOrders(now())
  const sessions = new Map<string, Session>()
  let serial = 0
  let nextFailure: Failure | null = null

  // Only the explicitly enabled browser mock passes storage. It lets a valid
  // demo login survive reload, just like the real session handled by the app.
  try {
    const saved: unknown = JSON.parse(options.storage?.getItem(sessionsKey) ?? 'null')
    if (Array.isArray(saved)) {
      for (const entry of saved) {
        if (
          !jsonRecord(entry) ||
          typeof entry.token !== 'string' ||
          typeof entry.expiresAt !== 'number' ||
          entry.expiresAt <= now()
        )
          continue
        const account =
          entry.account ?? demoAccounts.find((value) => value.username === entry.username)
        if (
          jsonRecord(account) &&
          Number.isSafeInteger(account.employee_id) &&
          Number.isSafeInteger(account.place_id) &&
          typeof account.username === 'string' &&
          typeof account.full_name === 'string' &&
          ['COOK', 'MANAGER'].includes(String(account.role))
        )
          sessions.set(entry.token, {
            account: {
              employee_id: Number(account.employee_id),
              place_id: Number(account.place_id),
              username: account.username,
              full_name: account.full_name,
              role: account.role as MockClaims['role'],
            },
            expiresAt: entry.expiresAt,
          })
      }
    }
  } catch {
    /* Storage may be disabled; in-memory demo login still works. */
  }

  function persistSessions() {
    try {
      const entries = Array.from(sessions, ([token, session]) => ({
        token,
        account: session.account,
        expiresAt: session.expiresAt,
      })).filter((entry) => entry.expiresAt > now())
      options.storage?.setItem(sessionsKey, JSON.stringify(entries))
    } catch {
      /* Storage is optional for the demo. */
    }
  }

  function error(request: Request, status: number, code: string, message: string) {
    const names: Record<number, string> = {
      400: 'Bad Request',
      401: 'Unauthorized',
      403: 'Forbidden',
      404: 'Not Found',
      409: 'Conflict',
      500: 'Internal Server Error',
      501: 'Not Implemented',
    }
    return HttpResponse.json(
      {
        timestamp: new Date(now()).toISOString(),
        status,
        error: names[status] ?? 'Error',
        code,
        message,
        path: new URL(request.url).pathname,
      },
      { status },
    )
  }

  function authenticate(request: Request): Session | Response {
    const token = request.headers.get('authorization')?.replace(/^Bearer\s+/, '')
    const session = token ? sessions.get(token) : undefined
    if (!session || session.expiresAt <= now())
      return error(request, 401, 'AUTHENTICATION_FAILED', 'Сессия истекла. Войдите снова.')
    return session
  }

  function findOrder(
    request: Request,
    rawId: string | readonly string[] | undefined,
  ): KitchenOrder | Response {
    const session = authenticate(request)
    if (session instanceof Response) return session
    const id = typeof rawId === 'string' && /^\d+$/.test(rawId) ? Number(rawId) : NaN
    if (!Number.isSafeInteger(id) || id < 1)
      return error(request, 400, 'VALIDATION_ERROR', 'Некорректный номер заказа.')
    const order = orders.find((entry) => entry.order_id === id)
    if (!order) return error(request, 404, 'RESOURCE_NOT_FOUND', 'Заказ не найден.')
    if (order.place_id !== session.account.place_id)
      return error(request, 403, 'ACCESS_DENIED', 'Этот заказ относится к другой точке.')
    return order
  }

  async function beforeResponse(request: Request): Promise<Response | undefined> {
    await delay(options.latency ?? 250)
    // A lost response is consumed only after a successful command has been saved.
    const failure = nextFailure
    if (failure === null || failure === 'lost-response') return undefined
    nextFailure = null
    if (failure === 'network-error') return HttpResponse.error()
    if (failure === 'html-response')
      return HttpResponse.html('<!doctype html><title>Service unavailable</title>', { status: 200 })
    return error(request, 500, 'INTERNAL_ERROR', 'Демонстрация временного сбоя сервера.')
  }

  const management = createManagementMock({
    now,
    authenticate,
    beforeResponse,
    error,
    complete(body, status = 200) {
      if (nextFailure === 'lost-response') {
        nextFailure = null
        return HttpResponse.error()
      }
      return HttpResponse.json(body as Record<string, unknown>, { status })
    },
  })
  const handlers = [
    http.post('*/api/v1/business/auth/login', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const body: unknown = await request.json().catch(() => null)
      if (
        !jsonRecord(body) ||
        typeof body.username !== 'string' ||
        !body.username.length ||
        Array.from(body.username).length > 50 ||
        hasUnpairedSurrogate(body.username) ||
        body.username.includes('\0') ||
        typeof body.password !== 'string' ||
        !body.password ||
        hasUnpairedSurrogate(body.password)
      )
        return error(request, 400, 'VALIDATION_ERROR', 'Введите логин и пароль.')
      const account = management.findLogin(body.username, body.password)
      if (!account) return error(request, 401, 'AUTHENTICATION_FAILED', 'Проверьте логин и пароль.')
      const issuedAt = Math.floor(now() / 1000)
      const payload = {
        employee_id: account.employee_id,
        place_id: account.place_id,
        role: account.role,
        full_name: account.full_name,
        sub: account.username,
        iat: issuedAt,
        exp: issuedAt + 3600,
        demo: true,
        jti: `demo-${++serial}`,
      }
      const accessToken = `${base64Url({ alg: 'HS256', typ: 'JWT' })}.${base64Url(payload)}.${base64Url(`demo-signature-${serial}`)}`
      sessions.set(accessToken, { account, expiresAt: payload.exp * 1000 })
      persistSessions()
      return HttpResponse.json({
        access_token: accessToken,
        token_type: 'Bearer',
        expires_in: 3600,
      } satisfies TokenResponse)
    }),
    http.get('*/api/v1/kitchen/orders', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const session = authenticate(request)
      if (session instanceof Response) return session
      const url = new URL(request.url)
      const placeId = Number(url.searchParams.get('place_id'))
      const status = url.searchParams.get('status')
      if (
        !Number.isSafeInteger(placeId) ||
        placeId < 1 ||
        (status !== null && !activeStatuses.some((entry) => entry === status))
      )
        return error(request, 400, 'VALIDATION_ERROR', 'Проверьте параметры очереди.')
      if (session.account.place_id !== placeId)
        return error(request, 403, 'ACCESS_DENIED', 'Эта очередь относится к другой точке.')
      return HttpResponse.json(
        orders
          .filter(
            (order) =>
              order.place_id === placeId &&
              activeStatuses.some((entry) => entry === order.status) &&
              (!status || order.status === status),
          )
          .sort(
            (a, b) =>
              Date.parse(a.created_at) - Date.parse(b.created_at) || a.order_id - b.order_id,
          ),
      )
    }),
    http.get('*/api/v1/kitchen/orders/:orderId', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const order = findOrder(request, params.orderId)
      return order instanceof Response ? order : HttpResponse.json(order)
    }),
    http.patch('*/api/v1/kitchen/orders/:orderId/status', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const order = findOrder(request, params.orderId)
      if (order instanceof Response) return order
      const body: unknown = await request.json().catch(() => null)
      if (
        !jsonRecord(body) ||
        typeof body.status !== 'string' ||
        !['COOKING', 'READY', 'COMPLETED', 'CANCELLED'].includes(body.status)
      )
        return error(request, 400, 'VALIDATION_ERROR', 'Укажите допустимый статус.')
      if (
        body.status !== 'CANCELLED' &&
        ('cancellation_reason' in body || 'cancellation_comment' in body)
      )
        return error(
          request,
          400,
          'VALIDATION_ERROR',
          'Сведения об отмене передаются только при отмене.',
        )
      if (
        body.status === 'CANCELLED' &&
        (!reasons.some((reason) => reason === body.cancellation_reason) ||
          (body.cancellation_comment !== undefined &&
            body.cancellation_comment !== null &&
            (typeof body.cancellation_comment !== 'string' ||
              Array.from(body.cancellation_comment).length > 500)))
      )
        return error(
          request,
          400,
          'VALIDATION_ERROR',
          'Выберите причину; комментарий — до 500 символов.',
        )
      const nextStatus: Record<string, string> = {
        ACCEPTED: 'COOKING',
        COOKING: 'READY',
        READY: 'COMPLETED',
      }
      if (
        !activeStatuses.some((status) => status === order.status) ||
        (body.status !== 'CANCELLED' && nextStatus[order.status] !== body.status)
      )
        return error(
          request,
          409,
          'ORDER_STATUS_TRANSITION_NOT_ALLOWED',
          'Статус заказа уже изменился. Обновите данные.',
        )
      if (
        body.status === 'CANCELLED' &&
        ((body.cancellation_reason === 'CLIENT_CANCELLED' && order.status !== 'ACCEPTED') ||
          (body.cancellation_reason === 'CLIENT_NO_SHOW' &&
            (order.status !== 'READY' ||
              !order.ready_at ||
              now() < Date.parse(order.ready_at) + 30 * 60_000)))
      )
        return error(
          request,
          409,
          'CANCELLATION_NOT_ALLOWED',
          'Эта причина недоступна для текущего состояния заказа.',
        )
      const update = body as StatusUpdate
      const timestamp = new Date(now()).toISOString()
      order.status = update.status
      if (update.status === 'COOKING') order.cooking_started_at = timestamp
      if (update.status === 'READY') order.ready_at = timestamp
      if (update.status === 'COMPLETED') order.completed_at = timestamp
      if (update.status === 'CANCELLED') {
        order.cancelled_at = timestamp
        order.cancellation_reason = update.cancellation_reason!
        order.cancellation_comment = update.cancellation_comment ?? null
      }
      if (nextFailure === 'lost-response') {
        nextFailure = null
        return HttpResponse.error()
      }
      return HttpResponse.json(order)
    }),
    http.get('*/api/v1/business/places', async ({ request }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      return HttpResponse.json(management.publicPlaces())
    }),
    http.get('*/api/v1/business/places/:placeId', async ({ request, params }) => {
      const failure = await beforeResponse(request)
      if (failure) return failure
      const placeId = Number(params.placeId)
      if (!Number.isSafeInteger(placeId) || placeId < 1)
        return error(request, 400, 'VALIDATION_ERROR', 'Некорректный номер точки.')
      const place = management.publicPlace(placeId)
      return place
        ? HttpResponse.json(place)
        : error(request, 404, 'RESOURCE_NOT_FOUND', 'Точка не найдена.')
    }),
    ...management.handlers,
    // Fail closed: no mock token is ever forwarded by an unimplemented API handler.
    http.all('*/api/v1/*', ({ request }) =>
      error(request, 501, 'INTERNAL_ERROR', 'Этот сценарий ещё не добавлен в деморежим.'),
    ),
  ]

  return {
    handlers,
    reset() {
      orders = createDemoOrders(now())
      management.reset()
      sessions.clear()
      nextFailure = null
      persistSessions()
    },
    setOrders(value: KitchenOrder[]) {
      orders = structuredClone(value)
    },
    failNext(failure: Failure) {
      nextFailure = failure
    },
  }
}
