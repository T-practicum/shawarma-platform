<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { RefreshCw, WifiOff, CookingPot, CheckCheck, Inbox, SlidersHorizontal } from '@lucide/vue'
import { useSessionStore } from '../auth/session'
import { getOrders } from '../../shared/api/operations'
import { errorMessage } from '../../shared/api/errors'
import type { KitchenOrder, OrderStatusCommand } from '../../shared/api/models'
import { formatTime } from '../../shared/lib/format'
import { useClock, createPollingInterval } from '../../app/query'
import { useOrderActions } from './useOrderActions'
import OrderCard from './OrderCard.vue'
import CancelOrderDialog from './CancelOrderDialog.vue'
import OrderFeedback from './OrderFeedback.vue'
import KitchenSettingsDialog from './KitchenSettingsDialog.vue'
import { loadKitchenDisplay, saveKitchenDisplay } from './kitchenDisplay'

const session = useSessionStore()
const actions = useOrderActions()
const { now, online } = useClock()
const display = ref(loadKitchenDisplay())
const settingsVisible = ref(false)
watch(display, saveKitchenDisplay, { deep: true })
const tabs = [
  { status: 'ACCEPTED', title: 'Новые', empty: 'Нет новых заказов', icon: Inbox },
  { status: 'COOKING', title: 'Готовятся', empty: 'Нет заказов в работе', icon: CookingPot },
  { status: 'READY', title: 'К выдаче', empty: 'Нет заказов к выдаче', icon: CheckCheck },
] as const
const selected = ref<string>('ACCEPTED')
const cancelOrder = ref<KitchenOrder | null>(null)
const queue = useQuery({
  queryKey: computed(() => ['session', session.generation, 'queue', session.employee?.place_id]),
  queryFn: ({ signal }) => getOrders(session.employee!.place_id, signal),
  enabled: computed(() => session.isAuthenticated && !actions.blocked.value),
  refetchInterval: createPollingInterval(5000),
  refetchIntervalInBackground: false,
})
const orders = computed(() => queue.data.value || [])
const stale = computed(
  () =>
    !online.value ||
    queue.isError.value ||
    !queue.dataUpdatedAt.value ||
    now.value - queue.dataUpdatedAt.value > 30_000,
)
const disabled = computed(() => stale.value || actions.blocked.value)
const currentCancel = computed(
  () =>
    orders.value.find((order) => order.order_id === cancelOrder.value?.order_id) ||
    cancelOrder.value,
)
const group = (status: string) => orders.value.filter((order) => order.status === status)
async function execute(order: KitchenOrder, command: OrderStatusCommand) {
  if (disabled.value) return
  const success = await actions.execute(order, command)
  if (success || actions.uncertain.value) {
    const wasCancelling = cancelOrder.value !== null
    cancelOrder.value = null
    if (wasCancelling) {
      await nextTick()
      const target =
        document.getElementById(`heading-${order.status}`) ||
        document.querySelector<HTMLElement>('.page-heading h1')
      target?.focus()
    }
  }
}
function selectTab(event: KeyboardEvent, index: number) {
  if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return
  event.preventDefault()
  const next =
    event.key === 'Home'
      ? 0
      : event.key === 'End'
        ? 2
        : (index + (event.key === 'ArrowRight' ? 1 : 2)) % 3
  selected.value = tabs[next]!.status
  document.getElementById(`tab-${selected.value}`)?.focus()
}
</script>

<template>
  <header class="page-heading">
    <div class="kitchen-heading-title">
      <h1 tabindex="-1">
        Кухня
        <span v-if="queue.data.value" class="heading-count numeric">
          <span class="sr-only">Активных заказов </span>{{ orders.length }}
        </span>
      </h1>
      <button
        type="button"
        class="icon-button kitchen-settings-button"
        aria-label="Настройки карточек"
        title="Настройки карточек"
        aria-haspopup="dialog"
        @click="settingsVisible = true"
      >
        <SlidersHorizontal :size="20" aria-hidden="true" />
      </button>
    </div>
    <div class="queue-toolbar">
      <div class="freshness">
        <span
          class="connection-label"
          :class="queue.isPending.value ? undefined : stale ? 'warning-text' : 'success-text'"
          ><span class="status-dot" />{{
            queue.isPending.value
              ? 'Загружаем заказы'
              : stale
                ? online
                  ? 'Данные требуют обновления'
                  : 'Нет связи'
                : 'Автообновление включено'
          }}</span
        ><span v-if="queue.dataUpdatedAt.value" class="small-label"
          >Обновлено в {{ formatTime(new Date(queue.dataUpdatedAt.value).toISOString()) }}</span
        >
      </div>
      <button
        class="button secondary refresh-button"
        :disabled="queue.isFetching.value || actions.blocked.value"
        @click="queue.refetch()"
      >
        <RefreshCw :size="18" :class="{ spinning: queue.isFetching.value }" /><span>{{
          queue.isFetching.value ? 'Обновляем…' : 'Обновить'
        }}</span>
      </button>
    </div>
  </header>
  <OrderFeedback :actions="actions" :now="now" />
  <div v-if="stale && queue.data.value" class="notice warning" role="status">
    <WifiOff :size="20" />
    <div>
      <strong>{{ online ? 'Нужно обновить заказы' : 'Нет связи с сетью' }}</strong>
      <p>Показываем последние данные. Действия станут доступны после успешного обновления.</p>
    </div>
  </div>
  <div v-if="queue.isError.value" class="notice danger" role="alert">
    {{ errorMessage(queue.error.value) }}
  </div>
  <div
    v-if="queue.isPending.value"
    class="board-skeleton"
    :class="{ 'board-skeleton-single': display.singleColumn }"
    aria-label="Загружаем заказы"
    aria-busy="true"
  >
    <div v-for="index in display.singleColumn ? 1 : 3" :key="index" class="skeleton" />
  </div>
  <div
    v-else-if="queue.data.value"
    class="board"
    :class="{ 'board-single-column': display.singleColumn }"
    :style="{ '--order-card-scale': display.scale / 100 }"
  >
    <div v-if="orders.length" class="kitchen-tabs" role="tablist" aria-label="Статусы заказов">
      <button
        v-for="(tab, index) in tabs"
        :id="`tab-${tab.status}`"
        :key="tab.status"
        role="tab"
        :aria-selected="selected === tab.status"
        :aria-controls="`column-${tab.status}`"
        :tabindex="selected === tab.status ? 0 : -1"
        :class="{ selected: selected === tab.status }"
        @click="selected = tab.status"
        @keydown="selectTab($event, index)"
      >
        {{ tab.title }}<span class="count numeric">{{ group(tab.status).length }}</span>
      </button>
    </div>
    <div v-if="!orders.length" class="empty-state all-empty">
      <CookingPot :size="44" :stroke-width="1.4" />
      <h2>Пока нет заказов</h2>
      <p>Новые заказы появятся здесь автоматически.</p>
    </div>
    <div v-else class="board-columns">
      <section
        v-for="tab in tabs"
        :id="`column-${tab.status}`"
        :key="tab.status"
        class="order-column"
        :class="{ 'mobile-selected': selected === tab.status }"
        :aria-labelledby="`heading-${tab.status}`"
      >
        <header class="column-heading">
          <div class="column-title">
            <span class="column-icon" :class="tab.status.toLowerCase()"
              ><component :is="tab.icon" :size="20"
            /></span>
            <h2 :id="`heading-${tab.status}`" tabindex="-1">{{ tab.title }}</h2>
            <span class="count numeric">{{ group(tab.status).length }}</span>
          </div>
        </header>
        <div class="order-list">
          <OrderCard
            v-for="order in group(tab.status)"
            :key="order.order_id"
            :order="order"
            :now="now"
            :disabled="disabled"
            :pending="actions.busyId.value === order.order_id"
            @advance="execute"
            @cancel="cancelOrder = $event"
          />
          <div v-if="!group(tab.status).length" class="empty-column">
            <component :is="tab.icon" :size="28" :stroke-width="1.5" />
            <p>{{ tab.empty }}</p>
          </div>
        </div>
      </section>
    </div>
  </div>
  <CancelOrderDialog
    :order="currentCancel"
    :pending="actions.busyId.value !== null"
    :disabled="disabled"
    :failure="actions.failure.value"
    @close="cancelOrder = null"
    @confirm="execute"
  />
  <KitchenSettingsDialog
    v-model:visible="settingsVisible"
    v-model:scale="display.scale"
    v-model:single-column="display.singleColumn"
  />
</template>
