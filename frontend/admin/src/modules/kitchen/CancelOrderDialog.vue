<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import Dialog from 'primevue/dialog'
import type { KitchenOrder, CancellationReason, OrderStatusCommand } from '../../shared/api/models'
import { availableCancellationReasons, cancellationReasonLabels } from '../../shared/lib/orders'

const props = defineProps<{
  order: KitchenOrder | null
  pending: boolean
  disabled: boolean
  failure?: string
}>()
const emit = defineEmits<{
  close: []
  confirm: [order: KitchenOrder, command: OrderStatusCommand]
}>()
const reason = ref<CancellationReason | ''>('')
const comment = ref('')
watch(
  () => props.order?.order_id,
  () => {
    reason.value = ''
    comment.value = ''
  },
)
const count = computed(() => Array.from(comment.value).length)
const reasons = computed(() => (props.order ? availableCancellationReasons(props.order) : []))
const valid = computed(
  () => reason.value && reasons.value.includes(reason.value) && count.value <= 500,
)
function confirm() {
  if (!props.order || !reason.value || !valid.value || props.pending || props.disabled) return
  emit('confirm', props.order, {
    status: 'CANCELLED',
    cancellation_reason: reason.value,
    ...(comment.value ? { cancellation_comment: comment.value } : {}),
  })
}
</script>

<template>
  <Dialog
    :visible="!!order"
    modal
    class="cancel-dialog"
    :header="`Отменить заказ № ${order?.order_id}?`"
    :closable="!pending"
    :close-on-escape="!pending"
    :draggable="false"
    :pt="{
      mask: { class: 'dialog-mask' },
      header: { class: 'dialog-header' },
      title: { class: 'dialog-title' },
      content: { class: 'dialog-content' },
      pcCloseButton: { root: { class: 'icon-button' } },
    }"
    @update:visible="!$event && !pending && emit('close')"
  >
    <form class="cancel-form" @submit.prevent="confirm">
      <p class="muted">Укажите причину, чтобы у команды остался контекст.</p>
      <p v-if="failure" class="notice danger" role="alert">{{ failure }}</p>
      <div class="field">
        <label for="cancel-reason">Причина отмены</label
        ><select
          id="cancel-reason"
          v-model="reason"
          class="input"
          :disabled="pending"
          required
          aria-describedby="cancel-hint"
        >
          <option value="" disabled>Выберите причину</option>
          <option v-for="option in reasons" :key="option" :value="option">
            {{ cancellationReasonLabels[option] }}
          </option></select
        >
        <span id="cancel-hint" class="small-label" aria-live="polite">
          <template v-if="reason === 'CLIENT_NO_SHOW'">
            Отменить можно через 30 минут после готовности. После двух неявок за 30 дней клиент
            не сможет делать заказы во всех точках 72 часа. В одной точке учитывается только
            первая неявка за день готовности заказов по времени Уфы.
          </template>
          <template v-else>Причина обязательна.</template>
        </span>
      </div>
      <div class="field">
        <label for="cancel-comment">Комментарий <span class="muted">· необязательно</span></label
        ><textarea
          id="cancel-comment"
          v-model="comment"
          class="input"
          rows="3"
          :disabled="pending"
          :aria-invalid="count > 500"
          aria-describedby="comment-count"
        /><span id="comment-count" :class="count > 500 ? 'field-error' : 'small-label'"
          >{{ count }} / 500 символов</span
        >
      </div>
      <p v-if="disabled && !pending" class="notice warning">
        Сначала обновите данные заказа. Введённый комментарий сохранён.
      </p>
      <div class="dialog-actions">
        <button class="button secondary" type="button" :disabled="pending" @click="emit('close')">
          Оставить заказ</button
        ><button class="button danger" type="submit" :disabled="!valid || pending || disabled">
          {{ pending ? 'Отменяем…' : 'Отменить заказ' }}
        </button>
      </div>
    </form>
  </Dialog>
</template>
