<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { ArrowUpRight, LoaderCircle, MapPin, Plus, RefreshCw } from '@lucide/vue'
import { api, ApiError, errorMessage, type Order } from '@/shared/api'
import { ordersKey } from '@/shared/api/cache'
import { formatMoney } from '@/shared/lib/money'
import { formatDate } from '@/shared/lib/time'
import { useSessionStore } from '@/modules/auth/session'
import { useCartCommands } from '@/modules/cart/commands'
import { useCheckoutStore } from '@/modules/checkout/store'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import { getReorderItems } from './reorder'

const session = useSessionStore()
const commands = useCartCommands()
const checkout = useCheckoutStore()
const addingOrderId = ref<number | null>(null)
const reorderFeedback = ref<{ orderId: number; message: string; linkToCart: boolean } | null>(null)
const addDisabled = computed(() => addingOrderId.value !== null || commands.busy || commands.unknown || checkout.pendingAttempt)
const orders = useQuery({
  queryKey: computed(() => ordersKey(session.user?.user_id, session.generation)),
  queryFn: async ({ signal }) => {
    const [active, latest] = await Promise.all([api.getActiveOrders(signal), api.getLatestOrder(signal)])
    const map = new Map<number, Order>(active.map(order => [order.order_id, order]))
    if (latest && !map.has(latest.order_id)) map.set(latest.order_id, latest)
    return [...map.values()].sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at) || b.order_id - a.order_id)
  },
  enabled: computed(() => session.isAuthenticated),
  refetchInterval: (query) => query.state.error ? 30_000 : query.state.data?.some(order => ['ACCEPTED', 'COOKING', 'READY'].includes(order.status)) ? 10_000 : false,
})
const places = useQuery({ queryKey: ['places'], queryFn: ({ signal }) => api.listPlaces(signal), staleTime: 60_000 })
const placeMap = computed(() => new Map(places.data.value?.map(place => [place.id, place])))

watch(() => session.generation, () => {
  addingOrderId.value = null
  reorderFeedback.value = null
})

async function addOrderToCart(order: Order) {
  if (addDisabled.value) return
  const context = session.capture()
  if (!context) return

  const orderId = order.order_id
  addingOrderId.value = orderId
  reorderFeedback.value = null
  try {
    const menu = await api.getMenu(order.place_id)
    if (!session.matches(context)) return
    const items = getReorderItems(order, menu)
    if (!items.length) {
      reorderFeedback.value = { orderId, message: 'В текущем меню нет доступных позиций с таким составом.', linkToCart: false }
      return
    }

    const { added, skipped, failure } = await commands.addItems(items)
    if (!session.matches(context)) return
    const skippedCount = order.items.length - items.length + skipped
    const message = [
      added ? `Добавлено позиций: ${added}.` : '',
      skippedCount ? `Пропущено позиций: ${skippedCount}.` : '',
      failure ? `${errorMessage(failure)}.` : '',
    ].filter(Boolean).join(' ')
    const placeConflict = failure instanceof ApiError && failure.code === 'CART_PLACE_CONFLICT'
    reorderFeedback.value = { orderId, message, linkToCart: added > 0 || commands.unknown || placeConflict }
  } catch (cause) {
    if (session.matches(context)) {
      reorderFeedback.value = { orderId, message: `Не удалось загрузить меню. ${errorMessage(cause)}`, linkToCart: false }
    }
  } finally {
    if (session.matches(context)) addingOrderId.value = null
  }
}
</script>

<template>
  <main id="main-content" class="page">
    <div class="page-heading"><div class="page-heading__copy"><span class="eyebrow">Всё под рукой</span><h1>Ваши заказы</h1><p>Здесь активные заказы и один последний завершённый.</p></div><button class="icon-button" type="button" aria-label="Обновить заказы" :disabled="orders.isFetching.value" @click="orders.refetch()"><RefreshCw :size="22" :class="{ spin: orders.isFetching.value }" aria-hidden="true" /></button></div>
    <StatePanel v-if="orders.isPending.value" kind="loading" title="Загружаем заказы" />
    <StatePanel v-else-if="orders.isError.value && !orders.data.value" kind="error" title="Не удалось загрузить заказы" :message="errorMessage(orders.error.value)" action-label="Попробовать ещё раз" @action="orders.refetch()" />
    <template v-else>
      <div v-if="orders.isError.value" class="notice notice--warning" role="status">Данные не обновились. Показано последнее подтверждённое состояние.</div>
      <div v-if="commands.unknown && !reorderFeedback?.linkToCart" class="notice notice--warning" role="status"><p>Уточните результат предыдущего добавления. <RouterLink to="/cart" class="text-link">Проверить корзину</RouterLink></p></div>
      <StatePanel v-if="!orders.data.value?.length" title="Пока нет заказов" message="Когда оформите самовывоз, здесь появится его состояние."><RouterLink to="/" class="button button--primary">Выбрать еду</RouterLink></StatePanel>
      <div v-else class="orders-grid">
        <article v-for="order in orders.data.value" :key="order.order_id" class="order-card surface">
          <RouterLink :to="`/orders/${order.order_id}`" class="order-card__link" :aria-label="`Открыть заказ №${order.order_id}`">
            <div class="order-card__top"><StatusBadge :status="order.status" /><ArrowUpRight :size="22" aria-hidden="true" /></div>
            <h2>Заказ №{{ order.order_id }}</h2><p class="muted small">{{ formatDate(order.created_at) }}</p>
            <div class="order-card__place"><MapPin :size="18" aria-hidden="true" /><div><strong>{{ placeMap.get(order.place_id)?.name || 'Точка самовывоза' }}</strong><p class="muted small">{{ placeMap.get(order.place_id)?.address || 'Откройте заказ, чтобы посмотреть место получения' }}</p></div></div>
            <div class="order-card__bottom"><span class="muted small">{{ order.items.reduce((sum, item) => sum + item.quantity, 0) }} шт. · самовывоз</span><strong class="money">{{ formatMoney(order.total_amount) }}</strong></div>
            <p v-if="order.status === 'READY'" class="ready-note">Можно забирать. Оплата на кассе.</p>
          </RouterLink>
          <button type="button" class="button button--secondary button--full order-card__action" :aria-label="`Добавить в корзину заказ №${order.order_id}`" :aria-busy="addingOrderId === order.order_id" :disabled="addDisabled" @click="addOrderToCart(order)">
            <LoaderCircle v-if="addingOrderId === order.order_id" class="spin" :size="18" aria-hidden="true" />
            <Plus v-else :size="18" aria-hidden="true" />
            {{ addingOrderId === order.order_id ? 'Добавляем…' : 'Добавить в корзину' }}
          </button>
          <div class="order-card__feedback small" role="status">
            <template v-if="reorderFeedback?.orderId === order.order_id">
              <p>{{ reorderFeedback.message }}</p>
              <RouterLink v-if="reorderFeedback.linkToCart" to="/cart" class="text-link">Открыть корзину</RouterLink>
            </template>
          </div>
        </article>
      </div>
    </template>
  </main>
</template>

<style scoped>
.orders-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 20px; }
.order-card { padding: 24px; display: flex; flex-direction: column; border: 1px solid transparent; transition: border-color 140ms; }
.order-card:hover,.order-card:focus-within { border-color: #7b818b; }
.order-card__link { display: grid; gap: 12px; flex: 1; align-content: start; border-radius: 4px; }
.order-card__top,.order-card__bottom { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.order-card__place { display: flex; gap: 10px; padding: 12px 0; }
.order-card__place strong { overflow-wrap: anywhere; }
.order-card__bottom { padding-top: 16px; border-top: 1px solid var(--color-border); }
.order-card__action { margin-top: 16px; }
.order-card__feedback:not(:empty) { margin-top: 12px; }
.ready-note { color: var(--color-success); font-weight: 600; font-size: 14px; }
@media(max-width: 1024px) { .orders-grid { grid-template-columns: repeat(2,minmax(0,1fr)); } }@media(max-width: 640px) { .orders-grid { grid-template-columns: 1fr; gap: 12px; }.order-card { padding: 20px; } }
</style>
