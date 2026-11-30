import { ref } from 'vue'
import { defineStore } from 'pinia'
import { api, ApiError, errorMessage } from '../../shared/api/client'
import type { AddCartItemRequest, Cart } from '../../shared/api/schemas'
import { cartKey, queryClient } from '../../shared/api/cache'
import { useSessionStore } from '../auth/session'
import { hasPendingAttempt } from '../checkout/marker'
import { withCustomerLock } from '../checkout/coordinator'

type CartMutation = <T extends Cart | null>(work: () => Promise<T>) => Promise<T>

export const useCartCommands = defineStore('cart-commands', () => {
  const session = useSessionStore()
  const busy = ref(false), error = ref<string | null>(null), unknown = ref(false)
  const uncertainFor = ref<number | null>(null)
  function reset() { error.value = null; unknown.value = false; uncertainFor.value = null }
  if (typeof window !== 'undefined') window.addEventListener('customer-session-change', reset)
  async function run<T>(work: (mutate: CartMutation) => Promise<T>): Promise<T> {
    const context = session.capture()
    if (!context) throw new ApiError('Войдите, чтобы изменить корзину', { kind: 'local' })
    if (busy.value) throw new ApiError('Дождитесь завершения предыдущего действия', { kind: 'local' })
    busy.value = true; error.value = null
    try {
      return await withCustomerLock(context.userId, async () => {
        if (!session.matches(context)) throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
        if (hasPendingAttempt(context.userId)) throw new ApiError('Сначала проверьте результат оформления в корзине', { kind: 'local' })
        if (unknown.value && uncertainFor.value === context.userId) throw new ApiError('Сначала обновите корзину, чтобы проверить предыдущее действие', { kind: 'local' })
        const queryKey = cartKey(context.userId, context.generation)
        await queryClient.cancelQueries({ queryKey })
        return work(async (mutation) => {
          if (!session.matches(context)) throw new ApiError('Сессия изменилась', { kind: 'session-changed' })
          const data = await mutation()
          await queryClient.cancelQueries({ queryKey })
          if (session.matches(context)) {
            queryClient.setQueryData(queryKey, data ?? { cart_id: null, place_id: null, items: [], total_amount: 0, updated_at: null } satisfies Cart)
          }
          return data
        })
      })
    } catch (cause) {
      if (session.matches(context)) {
        error.value = errorMessage(cause)
        if (cause instanceof ApiError && cause.outcomeUnknown) { unknown.value = true; uncertainFor.value = context.userId }
      }
      throw cause
    } finally { busy.value = false }
  }
  async function recover(): Promise<Cart> {
    const context = session.capture()
    if (!context) throw new ApiError('Войдите, чтобы проверить корзину', { kind: 'local' })
    try {
      const data = await api.getCart()
      if (session.matches(context)) { queryClient.setQueryData(cartKey(context.userId, context.generation), data); reset() }
      return data
    } catch (cause) { if (session.matches(context)) error.value = errorMessage(cause); throw cause }
  }
  const add = (_placeId: number, body: AddCartItemRequest) => run(mutate => mutate(() => api.addCartItem(body)))
  const update = (itemId: number, quantity: number) => run(mutate => mutate(() => api.updateCartItem(itemId, quantity)))
  const remove = (itemId: number) => run(mutate => mutate(() => api.removeCartItem(itemId)))
  async function clear(): Promise<void> { await run(mutate => mutate(async () => { await api.clearCart(); return null })) }

  async function addItems(items: AddCartItemRequest[]): Promise<{ added: number; skipped: number; failure?: unknown }> {
    let added = 0
    let skipped = 0
    try {
      await run(async (mutate) => {
        for (const item of items) {
          try {
            await mutate(() => api.addCartItem(item))
            added += 1
          } catch (cause) {
            if (!(cause instanceof ApiError) || cause.kind !== 'http' || cause.outcomeUnknown ||
              !['ITEM_UNAVAILABLE', 'RESOURCE_NOT_FOUND', 'CART_QUANTITY_LIMIT_EXCEEDED'].includes(cause.code ?? '')) throw cause
            skipped += 1
          }
        }
      })
      return { added, skipped }
    } catch (failure) {
      return { added, skipped, failure }
    }
  }

  return { busy, error, unknown, add, addItems, update, remove, clear, recover }
})
