<script setup lang="ts">
import { computed, nextTick, ref } from 'vue'
import { useRoute } from 'vue-router'
import { useQuery } from '@tanstack/vue-query'
import { ArrowLeft } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { getOrder } from '../../shared/api/operations'
import { errorMessage } from '../../shared/api/errors'
import type { KitchenOrder, OrderStatusCommand } from '../../shared/api/models'
import { isActiveOrder } from '../../shared/lib/orders'
import { formatDateTime } from '../../shared/lib/format'
import { useClock, createPollingInterval } from '../../app/query'
import { useOrderActions } from './useOrderActions'
import OrderCard from './OrderCard.vue'
import CancelOrderDialog from './CancelOrderDialog.vue'
import OrderFeedback from './OrderFeedback.vue'

const route = useRoute()
const session = useSessionStore()
const actions = useOrderActions()
const { now, online } = useClock()
const cancel = ref(false)
const orderId = computed(() => Number(route.params.orderId))
const validId = computed(
  () => /^[1-9]\d*$/.test(String(route.params.orderId)) && Number.isSafeInteger(orderId.value),
)
const orderPollingInterval = createPollingInterval(5000)
const order = useQuery({
  queryKey: computed(() => [
    'session',
    session.generation,
    'order',
    session.employee?.place_id,
    orderId.value,
  ]),
  queryFn: ({ signal }) => getOrder(orderId.value, signal),
  enabled: computed(() => session.isAuthenticated && validId.value && !actions.blocked.value),
  refetchInterval: (query) =>
    query.state.data && !isActiveOrder(query.state.data) ? false : orderPollingInterval(query),
  refetchIntervalInBackground: false,
})
const stale = computed(
  () =>
    !online.value ||
    order.isError.value ||
    !order.dataUpdatedAt.value ||
    now.value - order.dataUpdatedAt.value > 30_000,
)
const disabled = computed(() => stale.value || actions.blocked.value)
const timeline = computed(() =>
  order.data.value
    ? [
        { label: 'Заказ поступил', time: order.data.value.created_at },
        { label: 'Начали готовить', time: order.data.value.cooking_started_at },
        { label: 'Готов к выдаче', time: order.data.value.ready_at },
        { label: 'Выдан гостю', time: order.data.value.completed_at },
        { label: 'Отменён', time: order.data.value.cancelled_at },
      ].filter((step) => step.time)
    : [],
)
async function execute(current: KitchenOrder, command: OrderStatusCommand) {
  if (disabled.value) return
  const success = await actions.execute(current, command)
  if (success || actions.uncertain.value) {
    const wasCancelling = cancel.value
    cancel.value = false
    if (wasCancelling) {
      await nextTick()
      document.querySelector<HTMLElement>('.page-heading h1')?.focus()
    }
  }
}
</script>

<template>
  <RouterLink class="back-link" to="/kitchen"><ArrowLeft :size="18" />К очереди</RouterLink>
  <header class="page-heading">
    <div>
      <p class="eyebrow">КАРТОЧКА ЗАКАЗА</p>
      <h1 tabindex="-1">{{ validId ? `Заказ № ${orderId}` : 'Неверный номер заказа' }}</h1>
      <p class="muted">Состав и пожелания гостя на момент оформления.</p>
    </div>
    <button
      v-if="validId"
      class="button secondary"
      :disabled="order.isFetching.value || actions.blocked.value"
      @click="order.refetch()"
    >
      {{ order.isFetching.value ? 'Обновляем…' : 'Обновить' }}
    </button>
  </header>
  <OrderFeedback :actions="actions" :now="now" />
  <p v-if="order.isError.value" class="notice danger" role="alert">
    {{ errorMessage(order.error.value) }}
  </p>
  <p
    v-if="stale && order.data.value && isActiveOrder(order.data.value)"
    class="notice warning"
    role="status"
  >
    Данные требуют обновления. Действия будут доступны после успешного чтения заказа.
  </p>
  <div v-if="order.data.value" class="detail-layout">
    <OrderCard
      :order="order.data.value"
      :now="now"
      :disabled="disabled"
      :pending="actions.busyId.value !== null"
      detail
      @advance="execute"
      @cancel="cancel = true"
    />
    <aside class="surface timeline">
      <h2>Путь заказа</h2>
      <div v-for="step in timeline" :key="step.label" class="timeline-row">
        <span class="timeline-dot" />
        <div>
          <strong>{{ step.label }}</strong>
          <p class="small-label">{{ formatDateTime(step.time!) }}</p>
        </div>
      </div>
      <p class="small-label">Время точки · Уфа (UTC+5)</p>
    </aside>
  </div>
  <div v-else-if="order.isPending.value && validId" class="skeleton" aria-label="Загружаем заказ" />
  <CancelOrderDialog
    :order="cancel ? (order.data.value ?? null) : null"
    :pending="actions.busyId.value !== null"
    :disabled="disabled"
    :failure="actions.failure.value"
    @close="cancel = false"
    @confirm="execute"
  />
</template>
