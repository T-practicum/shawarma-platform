<script setup lang="ts">
import { computed, watch } from 'vue'
import { useInfiniteQuery, useQuery, useQueryClient } from '@tanstack/vue-query'
import { ArrowUpRight, LoaderCircle, MapPin, RefreshCw } from '@lucide/vue'
import { api, errorMessage, type CompletedOrder, type Order } from '@/shared/api'
import { completedOrdersKey, ordersKey } from '@/shared/api/cache'
import { formatMoney } from '@/shared/lib/money'
import { formatDate } from '@/shared/lib/time'
import { useSessionStore } from '@/modules/auth/session'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import CompletedOrderCard from './CompletedOrderCard.vue'
import OrderReorderAction from './OrderReorderAction.vue'
import { useOrderReorder } from './useOrderReorder'
import { provider } from '../miniapp/launch'
import { listChannels } from '../miniapp/gateway'

const session = useSessionStore()
const channels = useQuery({
  queryKey: computed(() => ['private', session.user?.user_id, session.generation, 'bot-channels']),
  queryFn: listChannels, enabled: computed(() => !!provider && session.isAuthenticated), retry: false,
})
const queryClient = useQueryClient()
const { addingOrderId, feedback: reorderFeedback, needsCartCheck, disabled: addDisabled, addOrderToCart } = useOrderReorder()
const inProgress = (order: Order) => ['ACCEPTED', 'COOKING', 'READY'].includes(order.status)
const orders = useQuery({
  queryKey: computed(() => ordersKey(session.user?.user_id, session.generation)),
  queryFn: async ({ signal }) => {
    const [active, latest] = await Promise.all([api.getActiveOrders(signal), api.getLatestOrder(signal)])
    const map = new Map<number, Order>(active.map(order => [order.order_id, order]))
    if (latest && !map.has(latest.order_id)) map.set(latest.order_id, latest)
    return [...map.values()].sort((a, b) => Date.parse(b.created_at) - Date.parse(a.created_at) || b.order_id - a.order_id)
  },
  enabled: computed(() => session.isAuthenticated),
  refetchInterval: (query) => query.state.error ? 30_000 : query.state.data?.some(inProgress) ? 10_000 : false,
})
const historyKey = computed(() => completedOrdersKey(session.user?.user_id, session.generation))
const history = useInfiniteQuery({
  queryKey: historyKey,
  queryFn: ({ pageParam, signal }) => api.getCompletedOrders({ cursor: pageParam ?? undefined }, signal),
  initialPageParam: null as string | null,
  getNextPageParam: page => page.next_cursor,
  enabled: computed(() => session.isAuthenticated),
})
const places = useQuery({ queryKey: ['places'], queryFn: ({ signal }) => api.listPlaces(signal), staleTime: 60_000 })
const placeMap = computed(() => new Map(places.data.value?.map(place => [place.id, place])))
const historyItems = computed(() => {
  const items = new Map<number, CompletedOrder>()
  for (const page of history.data.value?.pages ?? []) {
    for (const item of page.items) {
      if (!items.has(item.order_id)) items.set(item.order_id, item)
    }
  }
  return items
})
const orderDetails = computed(() => new Map(orders.data.value?.map(order => [order.order_id, order])))
const recentOrders = computed(() => orders.data.value?.filter(order =>
  order.status !== 'COMPLETED' && !historyItems.value.has(order.order_id),
) ?? [])

const completedOrders = computed(() => {
  const items = [...historyItems.value.values()]
  const latest = orders.data.value?.find(order => order.status === 'COMPLETED')
  if (!latest) return items
  const index = items.findIndex(item => item.order_id === latest.order_id)
  const existing = items[index]
  if (existing) {
    if (!existing.review && latest.review) items[index] = { ...existing, review: latest.review }
    return items
  }
  return [{ ...latest, completed_at: latest.completed_at ?? null, review: latest.review ?? null }, ...items]
})
const completedCards = computed(() => completedOrders.value.map(order => ({
  order,
  detail: orderDetails.value.get(order.order_id),
})))
const isRefreshing = computed(() => orders.isFetching.value || history.isRefetching.value)
const isEmpty = computed(() => orders.isSuccess.value && history.isSuccess.value && !recentOrders.value.length && !completedOrders.value.length)
const activeOrderIds = computed(() => orders.data.value?.filter(inProgress).map(order => order.order_id))

watch(activeOrderIds, async (current, previous) => {
  if (!current || !previous?.some(id => !current.includes(id))) return
  const queryKey = historyKey.value
  if (history.isFetching.value) await history.refetch({ cancelRefetch: false })
  await queryClient.invalidateQueries({ queryKey, exact: true })
})

function refreshOrders() {
  void orders.refetch({ cancelRefetch: false })
  void history.refetch({ cancelRefetch: false })
}

</script>

<template>
  <main id="main-content" class="page">
    <div class="page-heading">
      <div class="page-heading__copy"><h1>Ваши заказы</h1></div>
      <RouterLink v-if="channels.data.value?.some(item => item.enabled && !item.linked && item.provider !== provider)" class="text-link" to="/connect">Подключить мессенджер</RouterLink>
      <button class="icon-button" type="button" aria-label="Обновить заказы" :disabled="orders.isFetching.value || history.isFetching.value" @click="refreshOrders">
        <RefreshCw :size="22" :class="{ spin: isRefreshing }" aria-hidden="true" />
      </button>
    </div>
    <div v-if="needsCartCheck && !reorderFeedback?.linkToCart" class="notice notice--warning" role="status"><p>Уточните результат предыдущего добавления. <RouterLink to="/cart" class="text-link">Проверить корзину</RouterLink></p></div>
    <StatePanel v-if="orders.isPending.value && history.isPending.value" kind="loading" title="Загружаем заказы" />
    <StatePanel v-else-if="isEmpty" title="Пока нет заказов" message="Когда оформите самовывоз, здесь появится его состояние."><RouterLink to="/" class="button button--primary">Выбрать еду</RouterLink></StatePanel>
    <template v-else>
      <StatePanel v-if="orders.isPending.value" kind="loading" title="Загружаем заказы" />
      <StatePanel v-else-if="orders.isError.value && !orders.data.value" kind="error" title="Не удалось загрузить заказы" :message="errorMessage(orders.error.value)" action-label="Попробовать ещё раз" @action="orders.refetch()" />
      <div v-else-if="orders.isError.value" class="notice notice--warning" role="status">Данные не обновились. Показано последнее подтверждённое состояние.</div>
      <div v-if="recentOrders.length" class="orders-grid">
        <article v-for="order in recentOrders" :key="order.order_id" class="order-card surface">
          <RouterLink :to="`/orders/${order.order_id}`" class="order-card__link" :aria-label="`Открыть заказ №${order.order_id}`">
            <div class="order-card__top"><StatusBadge :status="order.status" /><ArrowUpRight :size="22" aria-hidden="true" /></div>
            <h2>Заказ №{{ order.order_id }}</h2><p class="muted small">{{ formatDate(order.created_at) }}</p>
            <div class="order-card__place"><MapPin :size="18" aria-hidden="true" /><div><strong>{{ placeMap.get(order.place_id)?.name || 'Точка самовывоза' }}</strong><p class="muted small">{{ placeMap.get(order.place_id)?.address || 'Откройте заказ, чтобы посмотреть место получения' }}</p></div></div>
            <div class="order-card__bottom"><span class="muted small">{{ order.items.reduce((sum, item) => sum + item.quantity, 0) }} шт. · самовывоз</span><strong class="money">{{ formatMoney(order.total_amount) }}</strong></div>
            <p v-if="order.status === 'READY'" class="ready-note">Можно забирать. Оплата на кассе.</p>
          </RouterLink>
          <OrderReorderAction
            class="order-card__action"
            :order-id="order.order_id"
            :busy="addingOrderId === order.order_id"
            :disabled="addDisabled"
            :feedback="reorderFeedback?.orderId === order.order_id ? reorderFeedback : null"
            @add="addOrderToCart(order)"
          />
        </article>
      </div>
      <section class="completed-history" aria-labelledby="completed-history-title">
        <h2 id="completed-history-title">Завершённые заказы</h2>
        <div v-if="completedCards.length" id="completed-order-list" class="completed-history__list">
          <CompletedOrderCard
            v-for="{ order, detail } in completedCards"
            :key="order.order_id"
            :order="order"
            :place="placeMap.get(order.place_id)"
            :item-count="detail?.items.reduce((sum, item) => sum + item.quantity, 0)"
            :can-review="historyItems.has(order.order_id) || detail?.review !== undefined"
          >
            <OrderReorderAction
              :order-id="order.order_id"
              :busy="addingOrderId === order.order_id"
              :disabled="addDisabled"
              :feedback="reorderFeedback?.orderId === order.order_id ? reorderFeedback : null"
              @add="addOrderToCart(detail ?? order)"
            />
          </CompletedOrderCard>
        </div>
        <div v-if="history.isPending.value" class="history-message surface muted" role="status">
          <LoaderCircle :size="18" class="spin" aria-hidden="true" />Загружаем историю…
        </div>
        <template v-else-if="history.isError.value && !history.isFetchNextPageError.value">
          <p class="notice notice--warning history-notice" role="status">Не удалось загрузить историю. {{ errorMessage(history.error.value) }}</p>
          <button type="button" class="button button--secondary history-action" :disabled="history.isFetching.value" @click="history.refetch()">
            Попробовать ещё раз
          </button>
        </template>
        <p v-else-if="!completedOrders.length" class="history-message surface muted">У вас пока нет завершённых заказов.</p>
        <p v-if="history.isFetchNextPageError.value" class="notice notice--warning history-notice" role="status">Не удалось загрузить ещё заказы. {{ errorMessage(history.error.value) }}</p>
        <button
          v-if="history.hasNextPage.value"
          type="button"
          class="button button--secondary history-action"
          aria-controls="completed-order-list"
          :disabled="history.isFetching.value"
          :aria-busy="history.isFetchingNextPage.value"
          @click="history.fetchNextPage()"
        >
          <LoaderCircle v-if="history.isFetchingNextPage.value" :size="18" class="spin" aria-hidden="true" />
          {{ history.isFetchingNextPage.value ? 'Загружаем…' : history.isFetchNextPageError.value ? 'Повторить загрузку' : 'Показать ещё' }}
        </button>
      </section>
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
.ready-note { color: var(--color-success); font-weight: 600; font-size: 14px; }
.completed-history { display: grid; gap: 16px; margin-top: 28px; }
.page-heading + .completed-history { margin-top: 0; }
.completed-history__list { display: grid; gap: 8px; }
.history-message { display: flex; align-items: center; gap: 8px; padding: 20px; }
.history-message svg { flex-shrink: 0; }
.history-notice { margin: 0; }
.history-action { justify-self: start; }
@media (max-width: 1024px) { .orders-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 640px) {
  .orders-grid { grid-template-columns: 1fr; gap: 12px; }
  .order-card { padding: 20px; }
  .completed-history { margin-top: 20px; gap: 12px; }
  .history-action { justify-self: stretch; }
}
</style>
