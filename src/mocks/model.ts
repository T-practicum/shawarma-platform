import { dateSchema, idSchema, orderReviewRequestSchema, promoPreviewRequestSchema, type Cart, type CompletedOrder, type MenuItem, type Order, type Place } from '@/shared/api/schemas'

export const demoPhone = '+79000000001'
export const demoPassword = 'shawarma-dev'
export const places: Place[] = [
  { id: 1, name: 'Шаурма у Вуза', address: 'Уфа, ул. Заки Валиди, 32', status: 'OPEN', opening_time: '09:00', closing_time: '23:00', photo: { url: '/images/demo/campus.webp', width: 1080, height: 720 }, coordinates: { latitude: 54.726138, longitude: 55.943269 } },
  { id: 2, name: 'Шаурма у Парка', address: 'Уфа, ул. Ленина, 45', status: 'OPEN', opening_time: '10:00', closing_time: '22:00', photo: { url: '/images/demo/park.webp', width: 1080, height: 720 }, coordinates: null },
]
export const menu: MenuItem[] = [
  { id: 12, name: 'Шаурма классическая', description: 'Куриное филе, свежие овощи и чесночный соус в тонком лаваше.', base_price: 270, category: 'SHAWARMA', is_available: true, photo: { url: '/images/demo/classic.webp', width: 720, height: 480 }, modifiers: [{ id: 102, name: 'Халапеньо', price: 30, type: 'ADDON', is_available: true }, { id: 103, name: 'Сыр', price: 40, type: 'ADDON', is_available: true }, { id: 104, name: 'Лук', price: 0, type: 'EXCLUSION', is_available: true }] },
  { id: 13, name: 'Шаурма сырная', description: 'Нежная курица, два вида сыра, овощи и сливочный соус.', base_price: 320, category: 'SHAWARMA', is_available: true, photo: null, modifiers: [{ id: 105, name: 'Халапеньо', price: 30, type: 'ADDON', is_available: true }] },
  { id: 14, name: 'Шаурма овощная', description: 'Овощи, хрустящий салат и фирменный соус.', base_price: 240, category: 'SHAWARMA', is_available: false, photo: null, modifiers: [] },
  { id: 15, name: 'Картофель фри', description: 'Золотистый картофель с хрустящей корочкой.', base_price: 150, category: 'SNACKS', is_available: true, photo: null, modifiers: [{ id: 106, name: 'Сырный соус', price: 30, type: 'ADDON', is_available: true }] },
  { id: 16, name: 'Чёрный чай', description: 'Горячий чай к вашему заказу.', base_price: 70, category: 'DRINKS', is_available: true, photo: null, modifiers: [] },
  { id: 17, name: 'Лимонад', description: 'Освежающий напиток с лимоном.', base_price: 120, category: 'DRINKS', is_available: true, photo: { url: '/images/demo/lemonade.webp', width: 720, height: 480 }, modifiers: [] },
]
type Account = { user_id: number; name: string; phone: string }
type RefreshSessionState = { id: string; userId: number; currentToken: string; usedTokens: string[]; expiresAt: number; absoluteExpiresAt: number; revoked: boolean }
type State = { accounts: Account[]; carts: Record<number, Cart>; orders: Record<number, Order[]>; favorites: Record<number, number[]>; reviewIds: Record<number, number>; refreshSessions?: RefreshSessionState[]; activeRefreshToken?: string | null; nextItem: number; nextOrder: number }
type Cursor = { time: bigint; id: bigint }
const ACCESS_LIFETIME_SECONDS = 900
const REFRESH_IDLE_MS = 7 * 24 * 3600_000
const REFRESH_ABSOLUTE_MS = 30 * 24 * 3600_000
const REFRESH_COOKIE_NAME = 'shawarma_customer_refresh'
let tokenSerial = 0
const emptyCart = (): Cart => ({ cart_id: null, place_id: null, items: [], total_amount: 0, updated_at: null })
const base64 = (value: string) => btoa(unescape(encodeURIComponent(value))).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
export function tokenFor(account: Account, now = Date.now()) {
  const iat = Math.floor(now / 1000)
  const claims = { ...account, role: 'ROLE_CUSTOMER', iat, exp: iat + ACCESS_LIFETIME_SECONDS, jti: `demo-${++tokenSerial}` }
  return `${base64('{"alg":"none"}')}.${base64(JSON.stringify(claims))}.demo-signature`
}
function readCookie(request: Request, names: string[]): string | null {
  const header = request.headers.get('cookie')
  if (!header) return null
  for (const part of header.split(';')) {
    const [rawName, ...rest] = part.trim().split('=')
    if (rawName && names.includes(rawName)) return rest.join('=')
  }
  return null
}

export class FixtureBackend {
  state: State = { accounts: [{ user_id: 7, name: 'Иван', phone: demoPhone }], carts: {}, orders: {}, favorites: {}, reviewIds: {}, nextItem: 21, nextOrder: 105 }
  menus = new Map<number, MenuItem[]>([[1, structuredClone(menu)], [2, structuredClone(menu).map(item => ({ ...item, id: item.id + 100, modifiers: item.modifiers.map(mod => ({ ...mod, id: mod.id + 100 })) }))]])
  places = structuredClone(places)
  promoDiscounts = new Map([['SHAWARMA10', 10]])
  createCount = 0
  postCommitStatus: number | null = null
  postCommitMalformed = false
  delayMs = 0
  private passwords = new Map([[demoPhone, demoPassword]])
  persist?: (state: State) => void

  constructor(saved?: Omit<State, 'favorites' | 'reviewIds'> & Partial<Pick<State, 'favorites' | 'reviewIds'>>) {
    if (saved) this.state = { ...saved, favorites: saved.favorites ?? {}, reviewIds: saved.reviewIds ?? {}, refreshSessions: saved.refreshSessions ?? [], activeRefreshToken: saved.activeRefreshToken ?? null }
  }
  private response(data: unknown, status = 200, extraHeaders?: Record<string, string>) {
    return status === 204
      ? new Response(null, { status, headers: extraHeaders })
      : Response.json(data, { status, headers: extraHeaders })
  }
  private error(code: string, status: number, extraHeaders?: Record<string, string>) {
    return this.response({ code, status, message: code, timestamp: new Date().toISOString(), path: '/api/v1' }, status, extraHeaders)
  }
  private cookieHeaders(value: string, maxAgeSeconds: number): Record<string, string> {
    return {
      'Set-Cookie': `${REFRESH_COOKIE_NAME}=${value}; Path=/; Max-Age=${maxAgeSeconds}; HttpOnly; SameSite=Strict`,
      'Cache-Control': 'no-store',
    }
  }
  private nextRefreshToken(): string {
    return `demo_refresh_${++tokenSerial}_${Math.random().toString(36).slice(2, 12)}`.padEnd(43, '0')
  }
  private findRefreshSession(token: string | null): RefreshSessionState | undefined {
    if (!token) return undefined
    return (this.state.refreshSessions ?? []).find(entry => entry.currentToken === token || entry.usedTokens.includes(token))
  }
  private presentedRefreshToken(request: Request): string | null {
    return readCookie(request, [REFRESH_COOKIE_NAME, `__Host-${REFRESH_COOKIE_NAME}`]) ?? this.state.activeRefreshToken ?? null
  }
  private save() { this.persist?.(this.state) }
  private readCart(userId: number): Cart {
    const cart = structuredClone(this.state.carts[userId] || emptyCart())
    const currentMenu = this.menus.get(cart.place_id || 0) || []
    for (const item of cart.items) {
      const dish = currentMenu.find(dish => dish.id === item.menu_item_id)
      item.selected_modifiers = (item.selected_modifiers || []).map(selected => {
        const current = dish?.modifiers.find(mod => mod.id === selected.modifier_id)
        return current ? { modifier_id: current.id, ...current, is_available: current.is_available } : { ...selected, is_available: false }
      })
      item.is_available = !!dish?.is_available && item.selected_modifiers.every(mod => mod.is_available)
      if (dish) item.dish_name = dish.name
      item.subtotal = item.is_available && dish ? item.quantity * (Math.round(dish.base_price * 100) + item.selected_modifiers.reduce((sum, mod) => sum + Math.round(mod.price * 100), 0)) / 100 : null
    }
    cart.total_amount = cart.items.some(item => !item.is_available) ? null : cart.items.reduce((sum, item) => sum + Math.round((item.subtotal || 0) * 100), 0) / 100
    return cart
  }
  private readCompletedOrders(orders: Order[], query: URLSearchParams): Response {
    const page = pageParameters(query)
    if (!page) return this.error('VALIDATION_ERROR', 400)

    const rows = orders.filter(order => {
      if (order.status !== 'COMPLETED') return false
      return isBefore(preciseTime(order.created_at), order.order_id, page.before)
    }).sort((a, b) => newestFirst(preciseTime(a.created_at), a.order_id, preciseTime(b.created_at), b.order_id))
    const items: CompletedOrder[] = rows.slice(0, page.limit).map(({ order_id, place_id, total_amount, created_at, completed_at, review }) => ({
      order_id, place_id, total_amount, created_at, completed_at: completed_at ?? null, review: review ?? null,
    }))
    const last = items.at(-1)
    return this.response({ items, next_cursor: last && rows.length > page.limit ? `${last.created_at}/${last.order_id}` : null })
  }
  private readPlaceReviews(rawPlaceId: string, query: URLSearchParams): Response {
    const placeId = longId(rawPlaceId)
    const page = pageParameters(query)
    if (placeId === null || !page) return this.error('VALIDATION_ERROR', 400)
    if (!this.places.some(place => BigInt(place.id) === placeId)) return this.error('RESOURCE_NOT_FOUND', 404)

    const rows = Object.values(this.state.orders).flat().flatMap(order => {
      if (order.place_id !== Number(placeId) || !order.review) return []
      const { rating, comment, created_at } = order.review
      const id = this.state.reviewIds[order.order_id] ?? order.order_id
      const time = preciseTime(created_at)
      return isBefore(time, id, page.before) ? [{ id, time, review: { rating, comment, created_at } }] : []
    }).sort((a, b) => newestFirst(a.time, a.id, b.time, b.id))
    const results = rows.slice(0, page.limit)
    const last = results.at(-1)
    return this.response({
      items: results.map(row => row.review),
      next_cursor: last && rows.length > page.limit ? `${last.review.created_at}/${last.id}` : null,
    })
  }
  async handle(request: Request): Promise<Response> {
    const url = new URL(request.url)
    const pathname = url.pathname.replace(/^\/api\/v1/, '')
    const method = request.method
    if (this.delayMs) await new Promise(resolve => setTimeout(resolve, this.delayMs))
    if (pathname === '/auth/refresh' && method === 'POST') {
      if (request.headers.get('x-auth-request') !== '1') return this.error('ACCESS_DENIED', 403)
      const now = Date.now()
      const presented = this.presentedRefreshToken(request)
      const session = this.findRefreshSession(presented)
      if (!session || session.revoked || session.expiresAt <= now) {
        this.state.activeRefreshToken = null
        this.save()
        return this.error('AUTHENTICATION_FAILED', 401, this.cookieHeaders('', 0))
      }
      if (session.currentToken !== presented) {
        session.revoked = true
        this.state.activeRefreshToken = null
        this.save()
        return this.error('AUTHENTICATION_FAILED', 401, this.cookieHeaders('', 0))
      }
      const account = this.state.accounts.find(candidate => candidate.user_id === session.userId)
      if (!account) {
        session.revoked = true
        this.state.activeRefreshToken = null
        this.save()
        return this.error('AUTHENTICATION_FAILED', 401, this.cookieHeaders('', 0))
      }
      session.usedTokens.push(session.currentToken)
      session.currentToken = this.nextRefreshToken()
      session.expiresAt = Math.min(now + REFRESH_IDLE_MS, session.absoluteExpiresAt)
      this.state.activeRefreshToken = session.currentToken
      this.save()
      return this.response(
        { access_token: tokenFor(account, now), token_type: 'Bearer', expires_in: ACCESS_LIFETIME_SECONDS },
        200,
        this.cookieHeaders(session.currentToken, Math.max(1, Math.floor((session.expiresAt - now) / 1000))),
      )
    }
    if (pathname === '/auth/logout' && method === 'POST') {
      if (request.headers.get('x-auth-request') !== '1') return this.error('ACCESS_DENIED', 403)
      const session = this.findRefreshSession(this.presentedRefreshToken(request))
      if (session) session.revoked = true
      this.state.activeRefreshToken = null
      this.save()
      return this.response(null, 204, this.cookieHeaders('', 0))
    }
    let body: Record<string, unknown> = {}
    if (method === 'POST' || method === 'PATCH') {
      try {
        body = await request.json() as Record<string, unknown>
        if (body === null || typeof body !== 'object') return this.error('VALIDATION_ERROR', 400)
      } catch { return this.error('VALIDATION_ERROR', 400) }
    }
    if (pathname === '/business/places') return this.response(this.places)
    const placeMatch = pathname.match(/^\/business\/places\/(\d+)$/)
    if (placeMatch) return this.places.find(place => place.id === Number(placeMatch[1])) ? this.response(this.places.find(place => place.id === Number(placeMatch[1]))) : this.error('RESOURCE_NOT_FOUND', 404)
    const menuMatch = pathname.match(/^\/places\/(\d+)\/menu$/)
    if (menuMatch) return this.menus.has(Number(menuMatch[1])) ? this.response(this.menus.get(Number(menuMatch[1]))) : this.error('RESOURCE_NOT_FOUND', 404)
    if (pathname === '/auth/register') {
      if (this.state.accounts.some(account => account.phone === body.phone)) return this.error('PHONE_ALREADY_REGISTERED', 409)
      const account = { user_id: 7 + this.state.accounts.length, name: String(body.name), phone: String(body.phone) }
      this.state.accounts.push(account); this.passwords.set(account.phone, String(body.password)); this.save()
      return this.response({ ...account, created_at: new Date().toISOString() }, 201)
    }
    if (pathname === '/auth/login') {
      const account = this.state.accounts.find(account => account.phone === body.phone)
      if (!account || this.passwords.get(account.phone) !== body.password) return this.error('AUTHENTICATION_FAILED', 401)
      const now = Date.now()
      const previous = this.findRefreshSession(this.presentedRefreshToken(request))
      if (previous) previous.revoked = true
      const refreshToken = this.nextRefreshToken()
      this.state.refreshSessions = [
        ...(this.state.refreshSessions ?? []).filter(entry => !entry.revoked && entry.expiresAt > now),
        { id: `demo-session-${++tokenSerial}`, userId: account.user_id, currentToken: refreshToken, usedTokens: [], expiresAt: now + REFRESH_IDLE_MS, absoluteExpiresAt: now + REFRESH_ABSOLUTE_MS, revoked: false },
      ]
      this.state.activeRefreshToken = refreshToken
      this.save()
      return this.response(
        { access_token: tokenFor(account, now), token_type: 'Bearer', expires_in: ACCESS_LIFETIME_SECONDS },
        200,
        this.cookieHeaders(refreshToken, Math.floor(REFRESH_IDLE_MS / 1000)),
      )
    }
    let userId = 0
    let role: string | undefined
    try {
      const jwt = request.headers.get('authorization')?.split(' ')[1] || ''
      const encoded = jwt.split('.')[1]!.replace(/-/g, '+').replace(/_/g, '/')
      const binary = atob(encoded)
      const payload = JSON.parse(new TextDecoder().decode(Uint8Array.from(binary, letter => letter.charCodeAt(0)))) as { user_id?: number; exp: number; role?: string }
      if (payload.exp > Date.now() / 1000) {
        userId = payload.user_id ?? 0
        role = payload.role
      }
    } catch { /* Fake backend only. */ }
    const placeReviews = pathname.match(/^\/places\/([^/]+)\/reviews$/)
    if (placeReviews && method === 'GET') {
      if (role && role !== 'ROLE_CUSTOMER') return this.error('ACCESS_DENIED', 403)
      if (!userId || role !== 'ROLE_CUSTOMER') return this.error('AUTHENTICATION_FAILED', 401)
      return this.readPlaceReviews(placeReviews[1]!, url.searchParams)
    }
    if (!userId) return this.error('AUTHENTICATION_FAILED', 401)
    if (pathname === '/favorites' && method === 'GET') {
      const cards = (this.state.favorites[userId] ?? []).map(id => this.places.find(place => place.id === id)).filter(place => place !== undefined)
      return this.response(cards)
    }
    const favorite = pathname.match(/^\/favorites\/([^/]+)$/)
    if (favorite && (method === 'PUT' || method === 'DELETE')) {
      const placeId = Number(favorite[1])
      if (!Number.isSafeInteger(placeId) || placeId <= 0) return this.error('VALIDATION_ERROR', 400)
      const ids = this.state.favorites[userId] ?? []
      if (method === 'PUT') {
        if (!this.places.some(place => place.id === placeId)) return this.error('RESOURCE_NOT_FOUND', 404)
        if (!ids.includes(placeId)) this.state.favorites[userId] = [placeId, ...ids]
      } else {
        this.state.favorites[userId] = ids.filter(id => id !== placeId)
      }
      this.save()
      return this.response(null, 204)
    }
    if (pathname === '/cart' && method === 'GET') return this.response(this.readCart(userId))
    if (pathname === '/cart' && method === 'DELETE') { delete this.state.carts[userId]; this.save(); return this.response(null, 204) }
    if (pathname === '/cart/items' && method === 'POST') {
      const entry = [...this.menus.entries()].find(([, dishes]) => dishes.some(dish => dish.id === body.menu_item_id))
      const dish = entry?.[1].find(dish => dish.id === body.menu_item_id)
      if (!dish?.is_available || !entry) return this.error('ITEM_UNAVAILABLE', 409)
      const cart = this.readCart(userId)
      if (cart.place_id && cart.place_id !== entry[0]) return this.error('CART_PLACE_CONFLICT', 409)
      const selected = (body.selected_modifiers || []) as { modifier_id: number }[]
      const mods = selected.map(ref => dish.modifiers.find(mod => mod.id === ref.modifier_id))
      if (mods.some(mod => !mod?.is_available)) return this.error('ITEM_UNAVAILABLE', 409)
      const key = selected.map(ref => ref.modifier_id).sort((a,b) => a-b).join(',')
      const matching = cart.items.find(item => item.menu_item_id === dish.id && (item.selected_modifiers || []).map(mod => mod.modifier_id).sort((a,b)=>a-b).join(',') === key)
      if (matching) matching.quantity += Number(body.quantity)
      else cart.items.push({ item_id: this.state.nextItem++, menu_item_id: dish.id, dish_name: dish.name, quantity: Number(body.quantity), selected_modifiers: mods.map(mod => ({ modifier_id: mod!.id, type: mod!.type, name: mod!.name, price: mod!.price, is_available: mod!.is_available })), is_available: true, subtotal: 0 })
      cart.cart_id = userId; cart.place_id = entry[0]; cart.updated_at = new Date().toISOString(); this.state.carts[userId] = cart; this.save()
      return this.response(this.readCart(userId), 201)
    }
    const cartItem = pathname.match(/^\/cart\/items\/(\d+)$/)
    if (cartItem) {
      const cart = this.readCart(userId), index = cart.items.findIndex(item => item.item_id === Number(cartItem[1]))
      if (index < 0) return this.error('RESOURCE_NOT_FOUND', 404)
      if (method === 'DELETE') cart.items.splice(index, 1)
      else if (method === 'PATCH') cart.items[index]!.quantity = Number(body.quantity)
      else return this.error('RESOURCE_NOT_FOUND', 404)
      cart.updated_at = new Date().toISOString(); this.state.carts[userId] = cart.items.length ? cart : emptyCart(); this.save()
      return this.response(this.readCart(userId))
    }
    const previewingPromo = pathname === '/cart/promo-code/preview'
    if ((pathname === '/orders' || previewingPromo) && method === 'POST') {
      if (!previewingPromo) this.createCount++
      let discountPercent = 0
      if (previewingPromo || body.promo_code != null) {
        const parsed = promoPreviewRequestSchema.safeParse(body)
        if (!parsed.success) return this.error('VALIDATION_ERROR', 400)
        const percent = this.promoDiscounts.get(parsed.data.promo_code)
        if (percent === undefined) return this.error('PROMO_CODE_NOT_APPLICABLE', 409)
        discountPercent = percent
      }
      const cart = this.readCart(userId), currentMenu = this.menus.get(cart.place_id || 0) || []
      if (!cart.items.length) return this.error('CART_EMPTY', 400)
      if (this.places.find(place => place.id === cart.place_id)?.status !== 'OPEN') return this.error('PLACE_NOT_ACCEPTING_ORDERS', 409)
      if (cart.total_amount === null) return this.error('ITEM_UNAVAILABLE', 409)
      const subtotalCents = Math.round(cart.total_amount * 100)
      const discountCents = Math.round(subtotalCents * discountPercent / 100)
      const amounts = { subtotal_amount: cart.total_amount, discount_amount: discountCents / 100, total_amount: (subtotalCents - discountCents) / 100 }
      if (previewingPromo) return this.response(amounts)
      const order: Order = { order_id: this.state.nextOrder++, place_id: cart.place_id!, status: 'ACCEPTED', order_type: 'PICKUP', customer_name: this.state.accounts.find(account => account.user_id === userId)?.name || 'Иван', ...amounts, created_at: new Date().toISOString(), review: null, items: cart.items.map(item => ({ dish_name: item.dish_name, base_price: currentMenu.find(dish => dish.id === item.menu_item_id)!.base_price, quantity: item.quantity, subtotal: item.subtotal!, modifiers_snapshot: (item.selected_modifiers || []).map(mod => ({ type: mod.type, name: mod.name, price: mod.price })) })) }
      this.state.orders[userId] = [order, ...(this.state.orders[userId] || [])]; delete this.state.carts[userId]; this.save()
      if (this.postCommitStatus) return this.error(this.postCommitStatus === 404 ? 'RESOURCE_NOT_FOUND' : 'INTERNAL_ERROR', this.postCommitStatus)
      if (this.postCommitMalformed) return new Response('<html>Error</html>', { status: 201, headers: { 'content-type': 'text/html' } })
      return this.response(order, 201)
    }
    const orders = this.state.orders[userId] || []
    if (pathname === '/orders/active') return this.response(orders.filter(order => ['ACCEPTED', 'COOKING', 'READY'].includes(order.status)).map(withReview))
    if (pathname === '/orders/latest') return orders[0] ? this.response(withReview(orders[0])) : this.response(null, 204)
    if (pathname === '/orders/completed' && method === 'GET') return this.readCompletedOrders(orders, url.searchParams)
    const reviewMatch = pathname.match(/^\/orders\/([^/]+)\/review$/)
    if (reviewMatch && method === 'POST') {
      const orderId = Number(reviewMatch[1])
      const parsed = orderReviewRequestSchema.safeParse(body)
      if (!/^\d+$/.test(reviewMatch[1]!) || !idSchema.safeParse(orderId).success || !parsed.success) return this.error('VALIDATION_ERROR', 400)
      const order = orders.find(order => order.order_id === orderId)
      if (!order) return this.error('RESOURCE_NOT_FOUND', 404)
      if (order.status !== 'COMPLETED') return this.error('ORDER_NOT_REVIEWABLE', 409)
      const { rating, comment: rawComment } = parsed.data
      const comment = rawComment && !isBlankReviewComment(rawComment) ? rawComment : null
      if (order.review) {
        if (order.review.rating !== rating || order.review.comment !== comment) return this.error('ORDER_ALREADY_REVIEWED', 409)
        return this.response(order.review)
      }
      const highestReviewId = Object.values(this.state.orders).flat().reduce((highest, existing) => {
        return existing.review ? Math.max(highest, this.state.reviewIds[existing.order_id] ?? existing.order_id) : highest
      }, 0)
      this.state.reviewIds[order.order_id] = highestReviewId + 1
      order.review = { rating, comment, created_at: new Date().toISOString() }
      this.save()
      return this.response(order.review, 201)
    }
    const orderMatch = pathname.match(/^\/orders\/(\d+)$/)
    if (orderMatch) {
      const order = orders.find(order => order.order_id === Number(orderMatch[1]))
      return order ? this.response(withReview(order)) : this.error('RESOURCE_NOT_FOUND', 404)
    }
    return this.error('RESOURCE_NOT_FOUND', 404)
  }
}

function longId(value: string): bigint | null {
  if (!/^[+-]?\d+$/.test(value)) return null
  const id = BigInt(value)
  return id >= -(2n ** 63n) && id < 2n ** 63n ? id : null
}

function pageParameters(query: URLSearchParams): { limit: number; before: Cursor | null } | null {
  const rawLimit = query.get('limit') || '20'
  const limit = Number(rawLimit)
  if (!/^\d+$/.test(rawLimit) || limit < 1 || limit > 100) return null

  const cursor = query.get('cursor')
  if (cursor === null) return { limit, before: null }
  const [timestamp, rawId, ...rest] = cursor.split('/')
  const date = dateSchema.safeParse(timestamp)
  const id = longId(rawId ?? '')
  if (rest.length || !date.success || date.data.startsWith('0000') || id === null || id <= 0n) return null
  return { limit, before: { time: preciseTime(date.data), id } }
}

function preciseTime(value: string): bigint {
  const subMilliseconds = /\.\d{3}(\d{1,6})/.exec(value)?.[1] ?? ''
  return BigInt(Date.parse(value)) * 1_000_000n + BigInt(subMilliseconds.padEnd(6, '0'))
}

function isBefore(time: bigint, id: number, cursor: Cursor | null): boolean {
  return cursor === null || time < cursor.time || (time === cursor.time && BigInt(id) < cursor.id)
}

function newestFirst(timeA: bigint, idA: number, timeB: bigint, idB: number): number {
  return timeA === timeB ? idB - idA : timeA > timeB ? -1 : 1
}

function withReview(order: Order): Order {
  return { ...order, review: order.review ?? null }
}

function isBlankReviewComment(comment: string): boolean {
  // Match String.isBlank() in the backend, including the treatment of non-breaking spaces.
  return [...comment].every(character => {
    const code = character.charCodeAt(0)
    return (code >= 0x1c && code <= 0x1f) || (/^\p{White_Space}$/u.test(character) && !/[\u0085\u00A0\u2007\u202F]/u.test(character))
  })
}
