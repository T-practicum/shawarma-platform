<script setup lang="ts">
import { ArrowUpRight, ReceiptText, Star } from '@lucide/vue'
import type { CompletedOrder, Place } from '@/shared/api'
import { formatMoney } from '@/shared/lib/money'
import { formatDate } from '@/shared/lib/time'

defineProps<{ order: CompletedOrder; place?: Place; itemCount?: number; canReview: boolean }>()
</script>

<template>
  <article class="completed-order surface">
    <RouterLink
      :to="`/orders/${order.order_id}`"
      class="completed-order__summary"
      :aria-label="`Открыть заказ №${order.order_id}`"
    >
      <span class="completed-order__icon"><ReceiptText :size="24" aria-hidden="true" /></span>
      <div class="completed-order__copy">
        <h3>Заказ №{{ order.order_id }}</h3>
        <p>{{ place?.name || 'Точка самовывоза' }}</p>
        <p class="small muted">
          <time :datetime="order.completed_at || order.created_at">{{ formatDate(order.completed_at || order.created_at) }}</time>
          <template v-if="itemCount !== undefined"> · {{ itemCount }} шт.</template>
        </p>
      </div>
      <strong class="money">{{ formatMoney(order.total_amount) }}</strong>
      <ArrowUpRight :size="20" class="completed-order__arrow" aria-hidden="true" />
    </RouterLink>
    <div class="completed-order__actions">
      <RouterLink
        v-if="canReview"
        :to="{ path: `/orders/${order.order_id}`, hash: '#review' }"
        class="button button--secondary completed-order__review"
        :class="{ 'completed-order__review--saved': order.review }"
        :aria-label="order.review
          ? `Посмотреть отзыв о заказе №${order.order_id}, оценка ${order.review.rating} из 5`
          : `Оставить отзыв о заказе №${order.order_id}`"
      >
        <Star :size="18" :fill="order.review ? 'currentColor' : 'none'" aria-hidden="true" />
        {{ order.review ? `Посмотреть отзыв · ${order.review.rating}/5` : 'Оставить отзыв' }}
      </RouterLink>
      <slot />
    </div>
  </article>
</template>

<style scoped>
.completed-order {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 31rem);
  gap: 16px;
  align-items: center;
  padding: 16px 20px;
  border: 1px solid transparent;
  transition: border-color 140ms;
}
.completed-order:hover, .completed-order:focus-within { border-color: var(--color-border-strong); }
.completed-order__summary {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto auto;
  gap: 12px;
  align-items: center;
  min-height: 48px;
  border-radius: 4px;
}
.completed-order__icon {
  display: grid;
  place-items: center;
  width: 48px;
  height: 48px;
  border-radius: var(--radius-control);
  background: var(--color-surface-subtle);
}
.completed-order__copy { display: grid; gap: 2px; overflow-wrap: anywhere; }
.completed-order__copy h3 { font-size: 18px; }
.completed-order__actions { display: flex; flex-wrap: wrap; gap: 8px; align-items: start; justify-content: flex-end; }
.completed-order__review { background: var(--color-accent-soft); }
.completed-order__review:hover { background: var(--color-accent); }
.completed-order__review--saved { background: var(--color-surface-subtle); }
.completed-order__review--saved:hover { background: var(--color-border); }
.completed-order__review--saved svg { color: var(--color-warning); }
.completed-order__review svg { flex-shrink: 0; }
@media (max-width: 980px) {
  .completed-order { grid-template-columns: minmax(0, 1fr); }
  .completed-order__actions { justify-content: flex-start; }
}
@media (max-width: 560px) {
  .completed-order__actions > * { flex: 1 1 auto; }
  .completed-order__actions :slotted(.order-reorder) { flex: 1 1 auto; }
}
@media (max-width: 480px) {
  .completed-order { padding: 16px; }
  .completed-order__summary { grid-template-columns: auto minmax(0, 1fr) auto; }
  .completed-order__arrow { display: none; }
  .completed-order__review { padding-inline: 12px; }
}
@media (max-width: 350px) {
  .completed-order__summary { grid-template-columns: minmax(0, 1fr) auto; }
  .completed-order__icon { display: none; }
}
</style>
