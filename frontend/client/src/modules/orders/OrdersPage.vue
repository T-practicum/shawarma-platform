<script setup lang="ts">
import { computed } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { ArrowUpRight, MapPin, RefreshCw } from '@lucide/vue'
import { api, errorMessage, type Order } from '@/shared/api'
import { ordersKey } from '@/shared/api/cache'
import { formatMoney } from '@/shared/lib/money'
import { formatDate } from '@/shared/lib/time'
import { useSessionStore } from '@/modules/auth/session'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'

const session = useSessionStore()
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
</script>

<template>
  <main id="main-content" class="page">
    <div class="page-heading"><div class="page-heading__copy"><span class="eyebrow">Всё под рукой</span><h1>Ваши заказы</h1><p>Здесь активные заказы и один последний завершённый.</p></div><button class="icon-button" type="button" aria-label="Обновить заказы" :disabled="orders.isFetching.value" @click="orders.refetch()"><RefreshCw :size="22" :class="{ spin: orders.isFetching.value }" aria-hidden="true" /></button></div>
    <StatePanel v-if="orders.isPending.value" kind="loading" title="Загружаем заказы" />
    <StatePanel v-else-if="orders.isError.value && !orders.data.value" kind="error" title="Не удалось загрузить заказы" :message="errorMessage(orders.error.value)" action-label="Попробовать ещё раз" @action="orders.refetch()" />
    <template v-else>
      <div v-if="orders.isError.value" class="notice notice--warning" role="status">Данные не обновились. Показано последнее подтверждённое состояние.</div>
      <StatePanel v-if="!orders.data.value?.length" title="Пока нет заказов" message="Когда оформите самовывоз, здесь появится его состояние."><RouterLink to="/" class="button button--primary">Выбрать еду</RouterLink></StatePanel>
      <div v-else class="orders-grid">
        <RouterLink v-for="order in orders.data.value" :key="order.order_id" :to="`/orders/${order.order_id}`" class="order-card surface">
          <div class="order-card__top"><StatusBadge :status="order.status" /><ArrowUpRight :size="22" aria-hidden="true" /></div>
          <h2>Заказ №{{ order.order_id }}</h2><p class="muted small">{{ formatDate(order.created_at) }}</p>
          <div class="order-card__place"><MapPin :size="18" aria-hidden="true" /><div><strong>{{ placeMap.get(order.place_id)?.name || 'Точка самовывоза' }}</strong><p class="muted small">{{ placeMap.get(order.place_id)?.address || 'Откройте заказ, чтобы посмотреть место получения' }}</p></div></div>
          <div class="order-card__bottom"><span class="muted small">{{ order.items.reduce((sum, item) => sum + item.quantity, 0) }} шт. · самовывоз</span><strong class="money">{{ formatMoney(order.total_amount) }}</strong></div>
          <p v-if="order.status === 'READY'" class="ready-note">Можно забирать. Оплата на кассе.</p>
        </RouterLink>
      </div>
    </template>
  </main>
</template>

<style scoped>
.orders-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 20px; }.order-card { padding: 24px; display: grid; gap: 12px; border: 1px solid transparent; transition: border-color 140ms; }.order-card:hover { border-color: #7b818b; }.order-card__top,.order-card__bottom { display: flex; align-items: center; justify-content: space-between; gap: 12px; }.order-card__place { display: flex; gap: 10px; padding: 12px 0; }.order-card__place strong { overflow-wrap: anywhere; }.order-card__bottom { padding-top: 16px; border-top: 1px solid var(--color-border); }.ready-note { color: var(--color-success); font-weight: 600; font-size: 14px; }
@media(max-width: 1024px) { .orders-grid { grid-template-columns: repeat(2,minmax(0,1fr)); } }@media(max-width: 640px) { .orders-grid { grid-template-columns: 1fr; gap: 12px; }.order-card { padding: 20px; } }
</style>
