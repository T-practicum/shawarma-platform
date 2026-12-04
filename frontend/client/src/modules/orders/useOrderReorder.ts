import { computed, ref, watch } from 'vue'
import { useSessionStore } from '@/modules/auth/session'
import { useCartCommands } from '@/modules/cart/commands'
import { useCheckoutStore } from '@/modules/checkout/store'
import { api, ApiError, errorMessage, type CompletedOrder, type Order } from '@/shared/api'
import { getReorderItems } from './reorder'

export function useOrderReorder() {
  const session = useSessionStore()
  const commands = useCartCommands()
  const checkout = useCheckoutStore()
  const addingOrderId = ref<number | null>(null)
  const feedback = ref<{ orderId: number; message: string; linkToCart: boolean } | null>(null)
  const needsCartCheck = computed(() => commands.unknown)
  const disabled = computed(() => addingOrderId.value !== null || commands.busy || needsCartCheck.value || checkout.pendingAttempt)

  watch(() => session.generation, () => {
    addingOrderId.value = null
    feedback.value = null
  })

  async function addOrderToCart(order: Order | CompletedOrder) {
    if (disabled.value) return
    const context = session.capture()
    if (!context) return

    const orderId = order.order_id
    addingOrderId.value = orderId
    feedback.value = null
    let operation = 'загрузить состав заказа'
    try {
      const detail = 'items' in order ? order : await api.getOrder(orderId)
      if (!session.matches(context)) return
      if (detail.order_id !== orderId || detail.place_id !== order.place_id) {
        throw new ApiError('Ответ не соответствует заказу', { kind: 'invalid-response' })
      }

      operation = 'загрузить меню'
      const menu = await api.getMenu(detail.place_id)
      if (!session.matches(context)) return
      const items = getReorderItems(detail, menu)
      if (!items.length) {
        feedback.value = { orderId, message: 'В текущем меню нет доступных позиций с таким составом.', linkToCart: false }
        return
      }

      operation = 'добавить позиции'
      const { added, skipped, failure } = await commands.addItems(items)
      if (!session.matches(context)) return
      const skippedCount = detail.items.length - items.length + skipped
      const message = [
        added ? `Добавлено позиций: ${added}.` : '',
        skippedCount ? `Пропущено позиций: ${skippedCount}.` : '',
        failure ? `${errorMessage(failure)}.` : '',
      ].filter(Boolean).join(' ')
      const placeConflict = failure instanceof ApiError && failure.code === 'CART_PLACE_CONFLICT'
      feedback.value = { orderId, message, linkToCart: added > 0 || needsCartCheck.value || placeConflict }
    } catch (cause) {
      if (session.matches(context)) {
        feedback.value = { orderId, message: `Не удалось ${operation}. ${errorMessage(cause)}`, linkToCart: needsCartCheck.value }
      }
    } finally {
      if (session.matches(context)) addingOrderId.value = null
    }
  }

  return { addingOrderId, feedback, needsCartCheck, disabled, addOrderToCart }
}
