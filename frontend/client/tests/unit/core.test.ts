import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createPinia, setActivePinia } from 'pinia'
import { api, ApiError } from '../../src/shared/api/client'
import { cartSchema, orderSchema, placeCoordinatesSchema, placeSchema, reviewCommentSchema, type Cart, type Order } from '../../src/shared/api/schemas'
import { cartKey, queryClient } from '../../src/shared/api/cache'
import { decodeCustomerToken, useSessionStore } from '../../src/modules/auth/session'
import { useCheckoutStore } from '../../src/modules/checkout/store'
import { cartFingerprint, closeMarker, markerKey, readMarker, readReceipt, saveMarker, type CheckoutMarker } from '../../src/modules/checkout/marker'
import { useCartCommands } from '../../src/modules/cart/commands'
import { environment } from '../../src/shared/lib/storage'
import { selectionTotal, toCents } from '../../src/shared/lib/money'
import { safeReturnPath } from '../../src/shared/lib/navigation'
import type { components } from '../../src/shared/api/generated/client'
import { FixtureBackend } from '../../src/mocks/model'

const body = (value: unknown, status = 200) => new Response(JSON.stringify(value), { status, headers: { 'Content-Type': 'application/json' } })
const cart: Cart = { cart_id: 1, place_id: 1, items: [{ item_id: 1, menu_item_id: 1, dish_name: 'Классическая', quantity: 1, selected_modifiers: [], is_available: true, subtotal: 270 }], total_amount: 270, updated_at: '2026-11-18T12:00:00Z' }
const order: Order = { order_id: 105, place_id: 1, status: 'COOKING', order_type: 'PICKUP', customer_name: 'Иван', subtotal_amount: 270, discount_amount: 0, total_amount: 270, created_at: '2026-11-18T12:00:00Z', items: [{ dish_name: 'Классическая', quantity: 1, base_price: 270, subtotal: 270, modifiers_snapshot: [] }] }
const place = { id: 1, name: 'На кампусе', address: 'Улица, 1', status: 'OPEN', opening_time: '09:00', closing_time: '23:00', photo: null, coordinates: { latitude: 54.735147, longitude: 55.958727 } }
function token(id = 7, role = 'ROLE_CUSTOMER', expires = Math.floor(Date.now() / 1000) + 900, iat = Math.floor(Date.now() / 1000), jti = 'test-jti') {
  return `header.${Buffer.from(JSON.stringify({ user_id: id, name: 'Иван', role, iat, exp: expires, jti })).toString('base64url')}.signature`
}
function login(id = 7) { useSessionStore().login({ access_token: token(id), token_type: 'Bearer', expires_in: 900 }) }
function installLocks() {
  Object.defineProperty(navigator, 'locks', { configurable: true, value: { request: (_name: string, _options: unknown, callback: (lock: unknown) => unknown) => callback({}) } })
}
function mockCheckout(last: Response | (() => Promise<Response>)) {
  return vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
    const url = input instanceof Request ? input.url : String(input)
    if (url.endsWith('/cart')) return body(cart)
    if (url.endsWith('/business/places/1')) return body(place)
    if (url.endsWith('/orders')) return typeof last === 'function' ? last() : last
    throw new Error(`Unexpected request: ${url}`)
  })
}
beforeEach(() => { setActivePinia(createPinia()); localStorage.clear(); sessionStorage.clear(); queryClient.clear(); installLocks() })
afterEach(() => { useSessionStore().logout(); queryClient.clear(); vi.restoreAllMocks() })

describe('money and JSON boundaries', () => {
  it('uses integer kopecks and rejects an oversized selection without truncation', () => {
    expect(toCents(0.29)).toBe(29)
    expect(selectionTotal(270, [30, 0], 2)).toBe(600)
    expect(() => selectionTotal(99999999.99, [1], 1)).toThrow(RangeError)
  })
  it('does not present an unavailable cart as a partial total', () => {
    expect(cartSchema.safeParse({ ...cart, items: [{ ...cart.items[0], is_available: false, subtotal: null }], total_amount: 0 }).success).toBe(false)
    expect(cartSchema.safeParse({ ...cart, items: [{ ...cart.items[0], is_available: false, subtotal: null }], total_amount: null }).success).toBe(true)
  })
  it('accepts a progressed order but requires cancellation details', () => {
    expect(orderSchema.parse(order).status).toBe('COOKING')
    expect(orderSchema.safeParse({ ...order, status: 'CANCELLED' }).success).toBe(false)
    expect(orderSchema.safeParse({ ...order, items: [{ ...order.items[0]!, base_price: 250 }] }).success).toBe(false)
  })
  it('preserves legacy totals and requires discount amounts to match the order snapshot', () => {
    const legacy = { ...order, subtotal_amount: undefined, discount_amount: undefined }
    expect(orderSchema.parse(legacy)).toMatchObject({ subtotal_amount: 270, discount_amount: 0, total_amount: 270 })
    expect(orderSchema.safeParse({ ...order, discount_amount: undefined }).success).toBe(false)
    expect(orderSchema.safeParse({ ...order, subtotal_amount: 300, discount_amount: 30 }).success).toBe(false)
    expect(orderSchema.safeParse({ ...order, discount_amount: 30 }).success).toBe(false)
    expect(orderSchema.parse({ ...order, discount_amount: 270, total_amount: 0 }).total_amount).toBe(0)
  })
  it('keeps an empty CreateOrderRequest optional after type generation', () => {
    const request: components['schemas']['CreateOrderRequest'] = {}
    expect(request).toEqual({})
  })
  it('distinguishes composition changes even when the total and timestamp agree', () => {
    expect(cartFingerprint(cart)).not.toBe(cartFingerprint({ ...cart, items: [{ ...cart.items[0]!, menu_item_id: 2 }] }))
    expect(cartFingerprint(cart)).toBe(cartFingerprint({ ...cart, updated_at: '2026-11-18T13:00:00Z' }))
  })
  it('validates place coordinates bounds and six-decimal precision', () => {
    expect(placeSchema.parse(place).coordinates).toEqual({ latitude: 54.735147, longitude: 55.958727 })
    expect(placeCoordinatesSchema.parse(null)).toBeNull()
    expect(placeCoordinatesSchema.safeParse({ latitude: 90.000001, longitude: 55 }).success).toBe(false)
    expect(placeCoordinatesSchema.safeParse({ latitude: 54, longitude: -180.000001 }).success).toBe(false)
    expect(placeCoordinatesSchema.safeParse({ latitude: 54.1234567, longitude: 55 }).success).toBe(false)
    expect(placeCoordinatesSchema.safeParse({ latitude: 54, longitude: 55, extra: 1 }).success).toBe(false)
  })
})

describe('customer session', () => {
  it('rejects staff roles and expired tokens', () => {
    expect(() => decodeCustomerToken(token(7, 'ROLE_MANAGER'))).toThrow()
    expect(() => decodeCustomerToken(token(7, 'ROLE_CUSTOMER', 1))).toThrow()
    expect(decodeCustomerToken(token()).user.user_id).toBe(7)
  })
  it('allows memory-only login when session storage cannot be written', () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('No storage') })
    login()
    expect(useSessionStore().isAuthenticated).toBe(true)
  })
  it('restricts return destinations to internal paths', () => {
    expect(safeReturnPath('//evil.example')).toBe('/')
    expect(safeReturnPath('/\\evil.example')).toBe('/')
    expect(safeReturnPath('/places/1/items/2?from=menu')).toBe('/places/1/items/2?from=menu')
  })
  it('keeps stale protected responses outside a new account', async () => {
    login()
    let resolve!: (response: Response) => void
    vi.spyOn(globalThis, 'fetch').mockImplementation(() => new Promise((done) => { resolve = done }))
    const pending = api.getCart()
    login(8)
    resolve(body(cart))
    await expect(pending).rejects.toMatchObject({ kind: 'session-changed' })
  })
  it('does not attach a private token to public catalog requests', async () => {
    login()
    const fetch = vi.spyOn(globalThis, 'fetch').mockResolvedValue(body([place]))
    await api.listPlaces()
    const request = fetch.mock.calls[0]?.[0] as Request
    expect(request.headers.has('Authorization')).toBe(false)
  })
  it('does not dispatch an old account command after lock acquisition changes session', async () => {
    login()
    let release!: () => void
    Object.defineProperty(navigator, 'locks', { configurable: true, value: { request: (_name: string, _options: unknown, callback: (lock: unknown) => Promise<unknown>) => new Promise((resolve, reject) => { release = () => { void callback({}).then(resolve, reject) } }) } })
    const fetch = vi.spyOn(globalThis, 'fetch')
    const pending = useCartCommands().add(1, { menu_item_id: 1, quantity: 1 })
    login(8); release()
    await expect(pending).rejects.toMatchObject({ kind: 'session-changed' })
    expect(fetch).not.toHaveBeenCalled()
  })
  it('restores session via /auth/refresh when sessionStorage is empty and supports retryRestore on network failure', async () => {
    const refreshed = { access_token: token(7, 'ROLE_CUSTOMER', Math.floor(Date.now() / 1000) + 900, Math.floor(Date.now() / 1000), 'restored-1'), token_type: 'Bearer' as const, expires_in: 900 }
    const fetchMock = vi.spyOn(globalThis, 'fetch')
      .mockRejectedValueOnce(new TypeError('offline'))
      .mockImplementationOnce(async (input) => {
        const req = input as Request
        expect(req.url).toMatch(/\/api\/v1\/auth\/refresh$/)
        expect(req.method).toBe('POST')
        expect(req.headers.get('X-Auth-Request')).toBe('1')
        expect(req.headers.has('Authorization')).toBe(false)
        return body(refreshed)
      })
    const session = useSessionStore()
    expect(await session.restore()).toBe(false)
    expect(session.initialized).toBe(true)
    expect(session.restoreError).toBeTruthy()
    expect(await session.retryRestore()).toBe(true)
    expect(session.isAuthenticated).toBe(true)
    expect(session.restoreError).toBeNull()
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })
  it('deduplicates concurrent refresh calls, preserves generation for same user, and sends X-Auth-Request on signOut', async () => {
    const nowSec = Math.floor(Date.now() / 1000)
    const rotated = { access_token: token(7, 'ROLE_CUSTOMER', nowSec + 900, nowSec, 'rotated-jti'), token_type: 'Bearer' as const, expires_in: 900 }
    const requests: Request[] = []
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const req = input as Request
      requests.push(req)
      if (req.url.endsWith('/auth/logout')) return new Response(null, { status: 204 })
      return body(rotated)
    })
    const session = useSessionStore()
    session.login({ access_token: token(7, 'ROLE_CUSTOMER', nowSec + 10, nowSec, 'initial-jti'), token_type: 'Bearer', expires_in: 900 })
    const initialGen = session.generation
    const context = session.capture()!

    await Promise.all([session.refresh({ minValidityMs: 60_000 }), session.refresh({ minValidityMs: 60_000 })])
    expect(requests.filter(r => r.url.endsWith('/auth/refresh'))).toHaveLength(1)
    expect(session.generation).toBe(initialGen)
    expect(session.matches(context)).toBe(true)
    expect(session.token).toBe(rotated.access_token)

    await session.signOut()
    const logoutCall = requests.find(r => r.url.endsWith('/auth/logout'))
    expect(logoutCall?.headers.get('X-Auth-Request')).toBe('1')
    expect(logoutCall?.headers.has('Authorization')).toBe(false)
    expect(session.isAuthenticated).toBe(false)
  })
  it('recovers a safe GET from 401 via refresh but never silently replays a mutation', async () => {
    const nowSec = Math.floor(Date.now() / 1000)
    const initialToken = token(7, 'ROLE_CUSTOMER', nowSec + 900, nowSec, 'first')
    const rotatedToken = token(7, 'ROLE_CUSTOMER', nowSec + 900, nowSec, 'second')
    const thirdToken = token(7, 'ROLE_CUSTOMER', nowSec + 900, nowSec, 'third')
    useSessionStore().login({ access_token: initialToken, token_type: 'Bearer', expires_in: 900 })

    let refreshCount = 0
    let cartAttempts = 0
    let createAttempts = 0
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const req = input as Request
      if (req.url.endsWith('/auth/refresh')) {
        refreshCount += 1
        return body({ access_token: refreshCount === 1 ? rotatedToken : thirdToken, token_type: 'Bearer', expires_in: 900 })
      }
      if (req.url.endsWith('/cart')) {
        cartAttempts += 1
        if (cartAttempts === 1) return body({ code: 'AUTHENTICATION_FAILED', status: 401 }, 401)
        expect(req.headers.get('Authorization')).toBe(`Bearer ${rotatedToken}`)
        return body(cart)
      }
      if (req.url.endsWith('/orders')) {
        createAttempts += 1
        return body({ code: 'AUTHENTICATION_FAILED', status: 401 }, 401)
      }
      throw new Error(`Unexpected ${req.url}`)
    })

    expect(await api.getCart()).toEqual(cart)
    expect(cartAttempts).toBe(2)
    expect(refreshCount).toBe(1)

    await expect(api.createOrder()).rejects.toMatchObject({ status: 401, kind: 'local', outcomeUnknown: false })
    expect(createAttempts).toBe(1)
    expect(refreshCount).toBe(2)
    expect(useSessionStore().isAuthenticated).toBe(true)
    expect(useSessionStore().token).toBe(thirdToken)
  })
})

describe('order reviews contract', () => {
  it('counts Unicode code points and rejects text PostgreSQL cannot store', () => {
    expect(reviewCommentSchema.safeParse('🍋'.repeat(500)).success).toBe(true)
    expect(reviewCommentSchema.safeParse('🍋'.repeat(501)).success).toBe(false)
    expect(reviewCommentSchema.safeParse('\ud800').success).toBe(false)
    expect(reviewCommentSchema.safeParse('\0').success).toBe(false)
    expect(orderSchema.parse(order).review).toBeUndefined()
    expect(orderSchema.parse({ ...order, review: null }).review).toBeNull()
  })

  it('uses private cursor pagination and allows only the owner to review a completed order once', async () => {
    const backend = new FixtureBackend()
    backend.state.orders[7] = [
      { ...order, order_id: 107 },
      { ...order, order_id: 105, status: 'COMPLETED' },
      { ...order, order_id: 106, status: 'COMPLETED' },
    ]
    login()
    vi.spyOn(globalThis, 'fetch').mockImplementation(input => backend.handle(input as Request))
    const first = await api.getCompletedOrders({ limit: 1 })
    expect(first.items.map(item => item.order_id)).toEqual([106])
    expect(first.next_cursor).toBeTruthy()
    const second = await api.getCompletedOrders({ limit: 1, cursor: first.next_cursor! })
    expect(second.items.map(item => item.order_id)).toEqual([105])
    expect(second.next_cursor).toBeNull()
    await expect(api.submitOrderReview(107, { rating: 4 })).rejects.toMatchObject({ code: 'ORDER_NOT_REVIEWABLE', outcomeUnknown: false })

    const saved = await api.submitOrderReview(105, { rating: 4, comment: ' \t\n' })
    expect(saved).toMatchObject({ rating: 4, comment: null })
    await expect(api.submitOrderReview(105, { rating: 4 })).resolves.toEqual(saved)
    await expect(api.submitOrderReview(105, { rating: 5 })).rejects.toMatchObject({ code: 'ORDER_ALREADY_REVIEWED', outcomeUnknown: false })
    await expect(api.getOrder(105)).resolves.toMatchObject({ review: saved })

    login(8)
    await expect(api.getCompletedOrders()).resolves.toEqual({ items: [], next_cursor: null })
    await expect(api.submitOrderReview(105, { rating: 4 })).rejects.toMatchObject({ code: 'RESOURCE_NOT_FOUND', outcomeUnknown: false })
  })
})

describe('batch cart additions', () => {
  it('skips a confirmed unavailable item and stops on an unknown outcome', async () => {
    login()
    const requested: number[] = []
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => {
      const { menu_item_id } = await (input as Request).json() as { menu_item_id: number }
      requested.push(menu_item_id)
      if (menu_item_id === 1) return body(cart, 201)
      if (menu_item_id === 2) return body({ code: 'ITEM_UNAVAILABLE', status: 409 }, 409)
      throw new TypeError('Connection lost')
    })
    const commands = useCartCommands()
    const items = [1, 2, 3, 4].map(menu_item_id => ({ menu_item_id, quantity: 1 }))

    expect(await commands.addItems(items)).toMatchObject({ added: 1, skipped: 1, failure: { outcomeUnknown: true } })
    expect(commands.unknown).toBe(true)
    expect(queryClient.getQueryData(cartKey(7, useSessionStore().generation))).toEqual(cart)
    expect(await commands.addItems(items)).toMatchObject({ added: 0, failure: { kind: 'local' } })
    expect(requested).toEqual([1, 2, 3])
  })
})

describe('checkout outcomes and recovery', () => {
  it.each([
    { code: 'ORDER_TEMPORARILY_RESTRICTED', dependsOnCart: false },
    { code: 'ACTIVE_ORDER_LIMIT_EXCEEDED', dependsOnCart: false },
    { code: 'ORDER_COOLDOWN_ACTIVE', dependsOnCart: false },
    { code: 'ORDER_QUANTITY_LIMIT_EXCEEDED', dependsOnCart: true },
    { code: 'ORDER_VALUE_LIMIT_EXCEEDED', dependsOnCart: true },
  ])('closes the attempt and handles cart changes for $code', async ({ code, dependsOnCart }) => {
    login()
    mockCheckout(body({ code, message: 'Лимит оформления', status: 409 }, 409))
    const checkout = useCheckoutStore()
    expect(await checkout.submit(cart)).toBeNull()
    expect(checkout.state).toBe('refused')
    expect(checkout.error).toBe('Лимит оформления')
    expect(checkout.pendingAttempt).toBe(false)

    checkout.clearStaleCartLimit(cartFingerprint({ ...cart, updated_at: '2026-11-18T12:05:00Z' }))
    expect(checkout.error).toBe('Лимит оформления')
    checkout.clearStaleCartLimit(cartFingerprint({ ...cart, items: [], total_amount: 0 }))
    expect(checkout.error).toBe(dependsOnCart ? null : 'Лимит оформления')
    expect(checkout.state).toBe(dependsOnCart ? 'idle' : 'refused')
  })
  it('uses the fallback when the limit message is missing', async () => {
    login()
    mockCheckout(body({ code: 'ORDER_COOLDOWN_ACTIVE' }, 409))
    const checkout = useCheckoutStore()
    await checkout.submit(cart)
    expect(checkout.error).toContain('минута')
  })
  it('does not trust an unfamiliar conflict after checkout', async () => {
    login()
    mockCheckout(body({ code: 'UNKNOWN_CONFLICT', message: 'untrusted' }, 409))
    const checkout = useCheckoutStore()
    await checkout.submit(cart)
    expect(checkout.state).toBe('unknown')
    expect(checkout.error).not.toContain('untrusted')
    const message = checkout.error
    checkout.clearStaleCartLimit(cartFingerprint({ ...cart, items: [], total_amount: 0 }))
    expect(checkout.state).toBe('unknown')
    expect(checkout.error).toBe(message)
    expect(checkout.pendingAttempt).toBe(true)
  })
  it('replays a lost response using the original key and confirmed order only', async () => {
    login()
    let attempts = 0
    const fetch = mockCheckout(async () => ++attempts === 1 ? body({}, 503) : body(order, 201))
    const checkout = useCheckoutStore()
    expect(await checkout.submit(cart)).toBeNull()
    const pending = readMarker(7)!
    expect(pending.body).toEqual({})
    expect((await checkout.retry())?.order_id).toBe(105)
    const posts = fetch.mock.calls.map(([request]) => request as Request).filter(request => request.method === 'POST')
    expect(posts.map(request => request.headers.get('Idempotency-Key'))).toEqual([pending.attemptId, pending.attemptId])
    expect(readMarker(7)).toBeNull()
  })
  it.each([404, 500])('retains unknown after a post-commit %s response', async (status) => {
    login(); mockCheckout(body({ code: status === 404 ? 'RESOURCE_NOT_FOUND' : 'INTERNAL_ERROR', status }, status))
    const checkout = useCheckoutStore()
    expect(await checkout.submit(cart)).toBeNull()
    expect(checkout.state).toBe('unknown')
    expect(readMarker(7)?.state).toBe('unknown')
  })
  it('does not send POST when writing the durable marker fails', async () => {
    login(); const fetch = mockCheckout(body(order, 201))
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('No storage') })
    const checkout = useCheckoutStore()
    expect(await checkout.submit(cart)).toBeNull()
    expect(checkout.state).toBe('idle')
    expect(fetch.mock.calls.some(([request]) => (request as Request).method === 'POST')).toBe(false)
  })
  it('blocks cart mutations when an existing pending marker cannot be inspected', async () => {
    login()
    saveMarker({ environment, userId: 7, attemptId: 'pending', startedAt: '2026-11-18T12:00:00Z', placeId: 1, fingerprint: cartFingerprint(cart), state: 'unknown', orderId: null })
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('Storage denied') })
    const fetch = vi.spyOn(globalThis, 'fetch')
    const checkout = useCheckoutStore()
    expect(checkout.pendingAttempt).toBe(true)
    expect(checkout.state).toBe('unknown')
    expect(checkout.error).toContain('Не удалось проверить')
    await expect(useCartCommands().add(1, { menu_item_id: 1, quantity: 1 })).rejects.toBeInstanceOf(ApiError)
    expect(fetch).not.toHaveBeenCalled()
  })
  it('keeps corrupted pending data visibly unknown instead of treating it as absent', () => {
    login(); localStorage.setItem(markerKey(7), '{broken')
    const checkout = useCheckoutStore()
    expect(checkout.marker).toBeNull()
    expect(checkout.pendingAttempt).toBe(true)
    expect(checkout.state).toBe('unknown')
    expect(checkout.error).toContain('Не удалось восстановить')
  })
  it('asks for a new confirmation after composition changes with the same amount', async () => {
    login(); const fetch = mockCheckout(body(order, 201))
    const checkout = useCheckoutStore()
    expect(await checkout.submit({ ...cart, items: [{ ...cart.items[0]!, menu_item_id: 2 }] })).toBeNull()
    expect(checkout.error).toContain('Состав или цены')
    expect(fetch.mock.calls).toHaveLength(1)
  })
  it('closes only a documented refusal before order creation', async () => {
    login(); mockCheckout(body({ code: 'ITEM_UNAVAILABLE', status: 409 }, 409))
    const checkout = useCheckoutStore()
    expect(await checkout.submit(cart)).toBeNull()
    expect(checkout.state).toBe('refused')
    expect(readMarker(7)).toBeNull()
  })
  it('treats HTML and a malformed successful body as unknown', async () => {
    login(); mockCheckout(new Response('<html>error</html>', { status: 201, headers: { 'content-type': 'text/html' } }))
    expect(await useCheckoutStore().submit(cart)).toBeNull()
    expect(useCheckoutStore().state).toBe('unknown')
  })
  it('keeps a submitting marker after reload and does not infer refusal from empty reads', async () => {
    login()
    const marker: CheckoutMarker = { environment, userId: 7, attemptId: 'attempt1', startedAt: '2026-11-18T12:00:00Z', placeId: 1, fingerprint: cartFingerprint(cart), state: 'submitting', orderId: null }
    saveMarker(marker)
    vi.spyOn(globalThis, 'fetch').mockImplementation(async (input) => (input as Request).url.endsWith('/orders/latest') ? new Response(null, { status: 204 }) : body([]))
    const checkout = useCheckoutStore()
    expect(checkout.state).toBe('unknown')
    expect(await checkout.recover()).toEqual([])
    expect(checkout.state).toBe('unknown')
    expect(localStorage.getItem(markerKey(7))).not.toBeNull()
  })
  it('does not close a newer attempt when an older completion arrives', () => {
    const old: CheckoutMarker = { environment, userId: 7, attemptId: 'a1', startedAt: '2026-11-18T12:00:00Z', placeId: 1, fingerprint: 'cart', state: 'unknown', orderId: null }
    saveMarker({ ...old, attemptId: 'a2' })
    expect(closeMarker(old)).toBe(false)
    expect(readMarker(7)?.attemptId).toBe('a2')
  })
  it('preserves a late success only for the original account and attempt', async () => {
    login(99)
    let resolve!: (response: Response) => void
    mockCheckout(() => new Promise((done) => { resolve = done }))
    const checkout = useCheckoutStore()
    const pending = checkout.submit(cart)
    for (let i = 0; i < 20 && !resolve; i++) await new Promise((done) => setTimeout(done, 0))
    expect(resolve).toBeDefined()
    const original = readMarker(99)
    login(100)
    resolve(body(order, 201))
    expect(await pending).toBeNull()
    expect(readMarker(99)).toBeNull()
    expect(readMarker(100)).toBeNull()
    expect(readReceipt(99)).toMatchObject({ attemptId: original?.attemptId, orderId: 105, userId: 99 })
    expect(checkout.state).toBe('idle')
  })
  it('never dispatches a second POST for a rapid repeat press', async () => {
    login()
    let resolve!: (response: Response) => void
    const fetch = mockCheckout(() => new Promise((done) => { resolve = done }))
    const checkout = useCheckoutStore()
    const pending = checkout.submit(cart)
    expect(await checkout.submit(cart)).toBeNull()
    for (let i = 0; i < 20 && !resolve; i++) await new Promise((done) => setTimeout(done, 0))
    resolve(body(order, 201))
    expect((await pending)?.order_id).toBe(105)
    expect(fetch.mock.calls.filter(([request]) => (request as Request).method === 'POST')).toHaveLength(1)
  })
  it('rejects malformed JSON at the transport boundary', async () => {
    login(); vi.spyOn(globalThis, 'fetch').mockResolvedValue(new Response('{bad', { status: 200, headers: { 'content-type': 'application/json' } }))
    await expect(api.getCart()).rejects.toBeInstanceOf(ApiError)
  })
})
