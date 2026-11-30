import type { Cart, MenuItem, Order, Place } from '@/shared/api/schemas'

export const demoPhone = '+79000000001'
export const demoPassword = 'shawarma-dev'
export const places: Place[] = [
  { id: 1, name: 'Шаурма у Вуза', address: 'Уфа, ул. Заки Валиди, 32', status: 'OPEN', opening_time: '09:00', closing_time: '23:00' },
  { id: 2, name: 'Шаурма у Парка', address: 'Уфа, ул. Ленина, 45', status: 'OPEN', opening_time: '10:00', closing_time: '22:00' },
]
export const menu: MenuItem[] = [
  { id: 12, name: 'Шаурма классическая', description: 'Куриное филе, свежие овощи и чесночный соус в тонком лаваше.', base_price: 270, category: 'SHAWARMA', is_available: true, modifiers: [{ id: 102, name: 'Халапеньо', price: 30, type: 'ADDON', is_available: true }, { id: 103, name: 'Сыр', price: 40, type: 'ADDON', is_available: true }, { id: 104, name: 'Лук', price: 0, type: 'EXCLUSION', is_available: true }] },
  { id: 13, name: 'Шаурма сырная', description: 'Нежная курица, два вида сыра, овощи и сливочный соус.', base_price: 320, category: 'SHAWARMA', is_available: true, modifiers: [{ id: 105, name: 'Халапеньо', price: 30, type: 'ADDON', is_available: true }] },
  { id: 14, name: 'Шаурма овощная', description: 'Овощи, хрустящий салат и фирменный соус.', base_price: 240, category: 'SHAWARMA', is_available: false, modifiers: [] },
  { id: 15, name: 'Картофель фри', description: 'Золотистый картофель с хрустящей корочкой.', base_price: 150, category: 'SNACKS', is_available: true, modifiers: [{ id: 106, name: 'Сырный соус', price: 30, type: 'ADDON', is_available: true }] },
  { id: 16, name: 'Чёрный чай', description: 'Горячий чай к вашему заказу.', base_price: 70, category: 'DRINKS', is_available: true, modifiers: [] },
  { id: 17, name: 'Лимонад', description: 'Освежающий напиток с лимоном.', base_price: 120, category: 'DRINKS', is_available: true, modifiers: [] },
]
type Account = { user_id: number; name: string; phone: string }
type State = { accounts: Account[]; carts: Record<number, Cart>; orders: Record<number, Order[]>; favorites: Record<number, number[]>; nextItem: number; nextOrder: number }
const emptyCart = (): Cart => ({ cart_id: null, place_id: null, items: [], total_amount: 0, updated_at: null })
const base64 = (value: string) => btoa(unescape(encodeURIComponent(value))).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_')
export function tokenFor(account: Account) {
  const claims = { ...account, role: 'ROLE_CUSTOMER', exp: Math.floor(Date.now() / 1000) + 3600 }
  return `${base64('{"alg":"none"}')}.${base64(JSON.stringify(claims))}.demo-signature`
}

export class FixtureBackend {
  state: State = { accounts: [{ user_id: 7, name: 'Иван', phone: demoPhone }], carts: {}, orders: {}, favorites: {}, nextItem: 21, nextOrder: 105 }
  menus = new Map<number, MenuItem[]>([[1, structuredClone(menu)], [2, structuredClone(menu).map(item => ({ ...item, id: item.id + 100, modifiers: item.modifiers.map(mod => ({ ...mod, id: mod.id + 100 })) }))]])
  places = structuredClone(places)
  createCount = 0
  postCommitStatus: number | null = null
  postCommitMalformed = false
  delayMs = 0
  private passwords = new Map([[demoPhone, demoPassword]])
  persist?: (state: State) => void

  constructor(saved?: Omit<State, 'favorites'> & { favorites?: State['favorites'] }) {
    if (saved) this.state = { ...saved, favorites: saved.favorites ?? {} }
  }
  private response(data: unknown, status = 200) { return status === 204 ? new Response(null, { status }) : Response.json(data, { status }) }
  private error(code: string, status: number) { return this.response({ code, status, message: code, timestamp: new Date().toISOString(), path: '/api/v1' }, status) }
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
  async handle(request: Request): Promise<Response> {
    const pathname = new URL(request.url).pathname.replace(/^\/api\/v1/, '')
    const method = request.method
    const body = method === 'POST' || method === 'PATCH' ? await request.json() as Record<string, unknown> : {}
    if (this.delayMs) await new Promise(resolve => setTimeout(resolve, this.delayMs))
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
      return this.response({ access_token: tokenFor(account), token_type: 'Bearer', expires_in: 3600 })
    }
    let userId = 0
    try { const jwt = request.headers.get('authorization')?.split(' ')[1] || ''; const encoded = jwt.split('.')[1]!.replace(/-/g, '+').replace(/_/g, '/'); const binary = atob(encoded); const payload = JSON.parse(new TextDecoder().decode(Uint8Array.from(binary, letter => letter.charCodeAt(0)))) as { user_id: number; exp: number }; if (payload.exp > Date.now() / 1000) userId = payload.user_id } catch { /* Fake backend only. */ }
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
    if (pathname === '/orders' && method === 'POST') {
      this.createCount++
      const cart = this.readCart(userId), currentMenu = this.menus.get(cart.place_id || 0) || []
      if (!cart.items.length) return this.error('CART_EMPTY', 400)
      if (this.places.find(place => place.id === cart.place_id)?.status !== 'OPEN') return this.error('PLACE_NOT_ACCEPTING_ORDERS', 409)
      if (cart.total_amount === null) return this.error('ITEM_UNAVAILABLE', 409)
      const order: Order = { order_id: this.state.nextOrder++, place_id: cart.place_id!, status: 'ACCEPTED', order_type: 'PICKUP', customer_name: this.state.accounts.find(account => account.user_id === userId)?.name || 'Иван', total_amount: cart.total_amount, created_at: new Date().toISOString(), items: cart.items.map(item => ({ dish_name: item.dish_name, base_price: currentMenu.find(dish => dish.id === item.menu_item_id)!.base_price, quantity: item.quantity, subtotal: item.subtotal!, modifiers_snapshot: (item.selected_modifiers || []).map(mod => ({ type: mod.type, name: mod.name, price: mod.price })) })) }
      this.state.orders[userId] = [order, ...(this.state.orders[userId] || [])]; delete this.state.carts[userId]; this.save()
      if (this.postCommitStatus) return this.error(this.postCommitStatus === 404 ? 'RESOURCE_NOT_FOUND' : 'INTERNAL_ERROR', this.postCommitStatus)
      if (this.postCommitMalformed) return new Response('<html>Error</html>', { status: 201, headers: { 'content-type': 'text/html' } })
      return this.response(order, 201)
    }
    const orders = this.state.orders[userId] || []
    if (pathname === '/orders/active') return this.response(orders.filter(order => ['ACCEPTED', 'COOKING', 'READY'].includes(order.status)))
    if (pathname === '/orders/latest') return orders[0] ? this.response(orders[0]) : this.response(null, 204)
    const orderMatch = pathname.match(/^\/orders\/(\d+)$/)
    if (orderMatch) return orders.find(order => order.order_id === Number(orderMatch[1])) ? this.response(orders.find(order => order.order_id === Number(orderMatch[1]))) : this.error('RESOURCE_NOT_FOUND', 404)
    return this.error('RESOURCE_NOT_FOUND', 404)
  }
}
