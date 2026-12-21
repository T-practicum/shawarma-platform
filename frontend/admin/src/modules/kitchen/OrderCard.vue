<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { ArrowRight, Check, Clock } from '@lucide/vue'
import type { KitchenOrder, OrderStatusCommand } from '../../shared/api/models'
import {
  isActiveOrder,
  nextOrderStatus,
  orderStatusLabels,
  cancellationReasonLabels,
} from '../../shared/lib/orders'
import { formatMoney, orderAge } from '../../shared/lib/format'

const props = defineProps<{
  order: KitchenOrder
  now: number
  disabled: boolean
  pending: boolean
  detail?: boolean
}>()
defineEmits<{
  advance: [order: KitchenOrder, command: OrderStatusCommand]
  cancel: [order: KitchenOrder]
}>()
const root = ref<HTMLElement>()
const title = ref<HTMLElement>()
const next = computed(() => nextOrderStatus(props.order))
const labels = { COOKING: 'Начать готовить', READY: 'Готов к выдаче', COMPLETED: 'Выдан' }
const colors: Record<string, string> = {
  ACCEPTED: 'info',
  COOKING: 'warning',
  READY: 'success',
  COMPLETED: 'neutral',
  CANCELLED: 'danger',
  CREATED: 'neutral',
}
watch(
  () => props.order.status,
  () => {
    if (root.value?.contains(document.activeElement)) void nextTick(() => title.value?.focus())
  },
)
onBeforeUnmount(() => {
  if (!root.value?.contains(document.activeElement)) return
  const fallback =
    root.value.closest('.order-column')?.querySelector<HTMLElement>('.column-heading h2') ||
    document.querySelector<HTMLElement>('.page-heading h1')
  void nextTick(() => {
    const target = fallback?.isConnected
      ? fallback
      : document.querySelector<HTMLElement>('.page-heading h1')
    target?.focus()
  })
})
</script>

<template>
  <article
    ref="root"
    class="order-card"
    :aria-labelledby="`order-${order.order_id}`"
    :aria-busy="pending"
  >
    <div class="order-card-top">
      <h3 :id="`order-${order.order_id}`" ref="title" class="order-title numeric" tabindex="-1">
        № {{ order.order_id }}
      </h3>
      <span class="badge" :class="colors[order.status]">{{ orderStatusLabels[order.status] }}</span>
    </div>
    <div class="order-meta">
      <span>{{ order.customer_name }}</span
      ><span><Clock :size="14" aria-hidden="true" />{{ orderAge(order.created_at, now) }}</span>
    </div>
    <p
      v-if="isActiveOrder(order) && now - Date.parse(order.created_at) >= 24 * 60 * 60 * 1000"
      class="notice warning"
    >
      Заказ открыт уже сутки или дольше. Проверьте статус.
    </p>
    <ul class="order-items">
      <li
        v-for="(item, index) in order.items"
        :key="`${order.order_id}-${index}`"
        class="order-item"
      >
        <span class="item-quantity numeric"
          >{{ item.quantity }}<span aria-hidden="true">×</span></span
        >
        <div class="item-content">
          <p class="item-name">{{ item.dish_name }}</p>
          <div v-if="item.modifiers_snapshot?.length" class="modifiers">
            <span
              v-for="(modifier, modifierIndex) in item.modifiers_snapshot"
              :key="modifierIndex"
              :class="modifier.type === 'EXCLUSION' ? 'modifier-exclusion' : 'modifier-addon'"
              >{{ modifier.type === 'ADDON' ? '+ ' : '' }}{{ modifier.name
              }}<template v-if="detail && modifier.price > 0">
                · {{ formatMoney(modifier.price) }}</template
              ></span
            >
          </div>
          <span v-if="detail" class="small-label item-price"
            >{{ formatMoney(item.base_price) }} за шт. · Позиция
            {{ formatMoney(item.subtotal) }}</span
          >
        </div>
      </li>
    </ul>
    <div class="order-total">
      <span class="payment-label">{{
        order.total_amount === 0 ? 'Выдача без оплаты' : 'Оплата на кассе'
      }}</span>
      <strong class="numeric">{{ formatMoney(order.total_amount) }}</strong>
    </div>
    <template v-if="isActiveOrder(order)"
      ><button
        v-if="next"
        class="button primary order-action"
        :disabled="disabled || pending"
        @click="$emit('advance', order, { status: next })"
      >
        <span>{{ pending ? 'Обновляем…' : labels[next] }}</span
        ><Check v-if="next === 'COMPLETED'" :size="18" /><ArrowRight v-else :size="18" />
      </button>
      <div class="card-links">
        <RouterLink v-if="!detail" :to="`/kitchen/orders/${order.order_id}`"
          >Подробнее<span class="sr-only"> о заказе № {{ order.order_id }}</span></RouterLink
        ><button
          class="text-button danger-text"
          :disabled="disabled || pending"
          @click="$emit('cancel', order)"
        >
          Отменить<span class="sr-only"> заказ № {{ order.order_id }}</span>
        </button>
      </div></template
    >
    <div v-if="order.status === 'CANCELLED'" class="notice danger">
      <strong>{{
        order.cancellation_reason
          ? cancellationReasonLabels[order.cancellation_reason]
          : 'Заказ отменён'
      }}</strong>
      <p v-if="order.cancellation_comment">{{ order.cancellation_comment }}</p>
    </div>
  </article>
</template>
