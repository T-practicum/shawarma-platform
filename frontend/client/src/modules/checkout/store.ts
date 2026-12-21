import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { api, ApiError, createOrderCaptured, errorMessage } from '../../shared/api/client'
import { cartKey, ordersKey, queryClient } from '../../shared/api/cache'
import type { Cart, Order, PromoPreviewResponse } from '../../shared/api/schemas'
import { environment } from '../../shared/lib/storage'
import { useSessionStore, type SessionContext } from '../auth/session'
import type { Provider } from '../miniapp/launch'
import { subscribe } from '../miniapp/gateway'
import { withCustomerLock } from './coordinator'
import { cartFingerprint, closeMarker, hasPendingAttempt, inspectPendingAttempt, readMarker, readReceipt, sameAttempt, saveMarker, saveReceipt, updateMarker, type CheckoutMarker } from './marker'

export type CheckoutState = 'idle' | 'checking' | 'submitting' | 'confirmed' | 'refused' | 'unknown'
export type AppliedPromo = PromoPreviewResponse & { code: string }

export const useCheckoutStore = defineStore('checkout', () => {
  const session = useSessionStore()
  const state = ref<CheckoutState>('idle'), error = ref<string | null>(null), latestCart = ref<Cart | null>(null), checkingOrders = ref(false)
  const promoNeedsReview = ref(false)
  let cartLimitFingerprint: string | null = null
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
  function clearStaleCartLimit(fingerprint: string) {
    if (state.value !== 'refused' || cartLimitFingerprint === null || cartLimitFingerprint === fingerprint) return
    cartLimitFingerprint = null
    error.value = null
    state.value = 'idle'
  }
  function restoreMarker() {
    cartLimitFingerprint = null
    markerTick.value += 1; latestCart.value = null; error.value = null
    promoNeedsReview.value = false
    const inspected = session.user ? inspectPendingAttempt(session.user.user_id) : { pending: false, error: null }
    state.value = inspected.pending ? 'unknown' : 'idle'
    error.value = inspected.error
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('storage', restoreMarker)
    window.addEventListener('customer-session-change', restoreMarker)
  }
  restoreMarker()
  const notificationFailed = ref<number | null>(null)
  const subscriptions = new Map<number, Promise<void>>()
  function waitForSubscription(orderId: number) {
    return subscriptions.get(orderId)
  }
  async function send(context: SessionContext, attempt: CheckoutMarker, retrying = false): Promise<Order | null> {
    if (!attempt.body || !session.matches(context)) return null
    state.value = 'submitting'
    try {
      const order = await createOrderCaptured(context, attempt.body, attempt.attemptId)
      saveReceipt(attempt, order.order_id)
      closeMarker(attempt)
      markerTick.value += 1
      if (!session.matches(context)) return null
      state.value = 'confirmed'
      queryClient.setQueryData([...ordersKey(context.userId, context.generation), order.order_id], order)
      queryClient.setQueryData(cartKey(context.userId, context.generation), { cart_id: null, place_id: null, items: [], total_amount: 0, updated_at: null } satisfies Cart)
      void queryClient.invalidateQueries({ queryKey: ordersKey(context.userId, context.generation) })
      notificationFailed.value = null
      if (attempt.notify) {
        const request = subscribe(order.order_id, attempt.notify)
          .then(() => {})
          .catch(() => { if (session.matches(context)) notificationFailed.value = order.order_id })
          .finally(() => subscriptions.delete(order.order_id))
        subscriptions.set(order.order_id, request)
      }
      return session.matches(context) ? order : null
    } catch (cause) {
      const refused = cause instanceof ApiError && !cause.outcomeUnknown &&
        (!retrying || (cause.operation === 'createOrder' && cause.kind === 'http' && cause.status !== 401 && cause.status !== 403))
      if (refused) closeMarker(attempt)
      else { try { updateMarker({ ...attempt, state: 'unknown' }) } catch { restoreMarker() } }
      markerTick.value += 1
      if (session.matches(context)) {
        cartLimitFingerprint = refused && (cause.code === 'ORDER_VALUE_LIMIT_EXCEEDED' || cause.code === 'ORDER_QUANTITY_LIMIT_EXCEEDED')
          ? attempt.fingerprint : null
        promoNeedsReview.value = refused && cause.code === 'PROMO_CODE_NOT_APPLICABLE'
        state.value = refused ? 'refused' : 'unknown'
        error.value = errorMessage(cause)
      }
      return null
    }
  }
  async function retry() {
    const context = session.capture()
    const pending = marker.value
    if (!context || !pending?.body || state.value !== 'unknown') return null
    error.value = null
    return withCustomerLock(context.userId, async () => {
      const current = readMarker(context.userId)
      if (!current || !sameAttempt(current, pending)) return null
      return send(context, current, true)
    })
  }
  async function submit(displayedCart: Cart, promo?: AppliedPromo, notify?: Provider): Promise<Order | null> {
    const context = session.capture()
    if (!context) { error.value = 'Войдите, чтобы оформить заказ'; return null }
    if (state.value === 'checking' || state.value === 'submitting' || hasPendingAttempt(context.userId)) { state.value = hasPendingAttempt(context.userId) ? 'unknown' : state.value; error.value = 'Проверяем результат предыдущего оформления'; return null }
    cartLimitFingerprint = null
    error.value = null; promoNeedsReview.value = false; state.value = 'checking'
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
        const body = promo ? { promo_code: promo.code } : {}
        if (promo) {
          const current = await api.previewPromoCode({ promo_code: promo.code })
          if (!session.matches(context)) return null
          if (current.subtotal_amount !== promo.subtotal_amount || current.discount_amount !== promo.discount_amount || current.total_amount !== promo.total_amount) {
            promoNeedsReview.value = true
            state.value = 'refused'
            error.value = 'Сумма со скидкой изменилась. Примените промокод ещё раз'
            void queryClient.invalidateQueries({ queryKey: cartKey(context.userId, context.generation) })
            return null
          }
        }
        attempt = { environment, userId: context.userId, attemptId: crypto.randomUUID(), startedAt: new Date().toISOString(), placeId: fresh.place_id, fingerprint: cartFingerprint(fresh), state: 'submitting', orderId: null, body, notify }
        saveMarker(attempt); markerTick.value += 1; state.value = 'submitting'
        postStarted = true
        return send(context, attempt)
      })
    } catch (cause) {
      if (attempt && !postStarted) closeMarker(attempt)
      if (session.matches(context)) {
        promoNeedsReview.value = cause instanceof ApiError && cause.operation === 'previewPromoCode' && cause.kind === 'http'
        state.value = postStarted ? 'unknown' : 'idle'
        error.value = errorMessage(cause)
      }
      return null
    } finally {
      if (session.matches(context) && state.value === 'checking') state.value = 'idle'
    }
  }
  async function recover(): Promise<Order[]> {
    const context = session.capture()
    if (!context || checkingOrders.value) return []
    cartLimitFingerprint = null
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
  return { state, error, marker, pendingAttempt, latestCart, checkingOrders, promoNeedsReview, notificationFailed, waitForSubscription, submit, retry, recover, restoreMarker, clearStaleCartLimit }
})
