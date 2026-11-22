import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, ApiError, createOrderCaptured, errorMessage } from '../../shared/api/client'
import { cartKey, ordersKey, queryClient } from '../../shared/api/cache'
import type { Cart, Order } from '../../shared/api/schemas'
import { environment } from '../../shared/lib/storage'
import { useSessionStore } from '../auth/session'
import { withCustomerLock } from './coordinator'
import { cartFingerprint, closeMarker, hasPendingAttempt, inspectPendingAttempt, readMarker, readReceipt, sameAttempt, saveMarker, saveReceipt, updateMarker, type CheckoutMarker } from './marker'

export type CheckoutState = 'idle' | 'checking' | 'submitting' | 'confirmed' | 'refused' | 'unknown'
export const useCheckoutStore = defineStore('checkout', () => {
  const session = useSessionStore()
  const state = ref<CheckoutState>('idle'), error = ref<string | null>(null), latestCart = ref<Cart | null>(null), checkingOrders = ref(false)
  const markerTick = ref(0)
  const marker = computed(() => {
    void markerTick.value
    if (!session.user) return null
    try { return readMarker(session.user.user_id) } catch { return null }
  })
  const pendingAttempt = computed(() => {
    void markerTick.value
    return session.user ? inspectPendingAttempt(session.user.user_id).pending : false
  })
  function restoreMarker() {
    markerTick.value += 1; latestCart.value = null; error.value = null
    const inspected = session.user ? inspectPendingAttempt(session.user.user_id) : { pending: false, error: null }
    state.value = inspected.pending ? 'unknown' : 'idle'
    error.value = inspected.error
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('storage', restoreMarker)
    window.addEventListener('customer-session-change', restoreMarker)
  }
  restoreMarker()
  async function submit(displayedCart: Cart): Promise<Order | null> {
    const context = session.capture()
    if (!context) { error.value = 'Войдите, чтобы оформить заказ'; return null }
    if (state.value === 'checking' || state.value === 'submitting' || hasPendingAttempt(context.userId)) { state.value = hasPendingAttempt(context.userId) ? 'unknown' : state.value; error.value = 'Проверяем результат предыдущего оформления'; return null }
    error.value = null; state.value = 'checking'
    let attempt: CheckoutMarker | null = null
    let postStarted = false
    try {
      return await withCustomerLock(context.userId, async () => {
        if (!session.matches(context)) return null
        if (hasPendingAttempt(context.userId)) { state.value = 'unknown'; return null }
        await queryClient.cancelQueries({ queryKey: cartKey(context.userId, context.generation) })
        if (!session.matches(context)) return null
        const fresh = await api.getCart()
        if (!session.matches(context)) return null
        latestCart.value = fresh; queryClient.setQueryData(cartKey(context.userId, context.generation), fresh)
        if (cartFingerprint(fresh) !== cartFingerprint(displayedCart)) { state.value = 'idle'; error.value = 'Состав или цены обновились. Проверьте корзину и подтвердите ещё раз'; return null }
        if (!fresh.items.length || fresh.place_id === null || fresh.total_amount === null || fresh.items.some((item) => !item.is_available)) { state.value = 'refused'; error.value = 'Проверьте состав корзины перед оформлением'; return null }
        const place = await api.getPlace(fresh.place_id)
        if (!session.matches(context)) return null
        if (place.status !== 'OPEN') { state.value = 'refused'; error.value = 'Точка сейчас не принимает заказы. Корзина сохранена'; return null }
        attempt = { environment, userId: context.userId, attemptId: crypto.randomUUID(), startedAt: new Date().toISOString(), placeId: fresh.place_id, fingerprint: cartFingerprint(fresh), state: 'submitting', orderId: null }
        saveMarker(attempt); markerTick.value += 1; state.value = 'submitting'
        postStarted = true
        try {
          const order = await createOrderCaptured(context)
          // The lock still belongs to this account; the marker identity also protects A2.
          saveReceipt(attempt, order.order_id)
          closeMarker(attempt)
          markerTick.value += 1
          if (!session.matches(context)) return null
          state.value = 'confirmed'; queryClient.setQueryData([...ordersKey(context.userId, context.generation), order.order_id], order)
          queryClient.setQueryData(cartKey(context.userId, context.generation), { cart_id: null, place_id: null, items: [], total_amount: 0, updated_at: null } satisfies Cart)
          void queryClient.invalidateQueries({ queryKey: ordersKey(context.userId, context.generation) })
          return order
        } catch (cause) {
          if (cause instanceof ApiError && !cause.outcomeUnknown) closeMarker(attempt)
          else { try { updateMarker({ ...attempt, state: 'unknown' }) } catch { /* The durable submitting marker already preserves recovery. */ } }
          markerTick.value += 1
          if (session.matches(context)) { state.value = cause instanceof ApiError && !cause.outcomeUnknown ? 'refused' : 'unknown'; error.value = errorMessage(cause) }
          return null
        }
      })
    } catch (cause) {
      if (attempt && !postStarted) closeMarker(attempt)
      if (session.matches(context)) { state.value = postStarted ? 'unknown' : 'idle'; error.value = errorMessage(cause) }
      return null
    } finally {
      if (session.matches(context) && state.value === 'checking') state.value = 'idle'
    }
  }
  async function recover(): Promise<Order[]> {
    const context = session.capture()
    if (!context || checkingOrders.value) return []
    checkingOrders.value = true; error.value = null
    try {
      const [active, latest] = await Promise.all([api.getActiveOrders(), api.getLatestOrder()])
      const orders = [...active]
      if (latest && !orders.some((order) => order.order_id === latest.order_id)) orders.push(latest)
      if (!session.matches(context)) return []
      const pending = marker.value
      const receipt = readReceipt(context.userId)
      const provenId = pending?.orderId ?? (receipt ? receipt.orderId : null)
      if (provenId && (!pending || pending.orderId || (receipt && sameAttempt(pending, { ...pending, ...receipt })))) {
        const order = orders.find((item) => item.order_id === provenId) ?? await api.getOrder(provenId)
        if (!session.matches(context)) return []
        if (pending) await withCustomerLock(context.userId, async () => { closeMarker(pending) })
        if (session.matches(context) && pending) { state.value = 'confirmed'; markerTick.value += 1 }
        if (!orders.some((item) => item.order_id === order.order_id)) orders.unshift(order)
      } else if (hasPendingAttempt(context.userId)) {
        state.value = 'unknown'; error.value = 'Пока не удалось установить результат. Проверьте доступные заказы'
      }
      return orders.sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at) || b.order_id - a.order_id)
    } catch (cause) { if (session.matches(context)) error.value = errorMessage(cause); return [] }
    finally { checkingOrders.value = false }
  }
  return { state, error, marker, pendingAttempt, latestCart, checkingOrders, submit, recover, restoreMarker }
})
