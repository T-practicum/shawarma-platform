<script setup lang="ts">
import type { useOrderActions } from './useOrderActions'
defineProps<{ actions: ReturnType<typeof useOrderActions>; now: number }>()
</script>
<template>
  <div class="feedback-region" aria-live="polite" aria-atomic="true">
    <p v-if="actions.message.value" class="notice success">{{ actions.message.value }}</p>
  </div>
  <p v-if="actions.failure.value" class="notice danger" role="alert">{{ actions.failure.value }}</p>
  <div v-if="actions.uncertain.value" class="notice warning" role="status">
    <strong>Заказ № {{ actions.uncertain.value.order.order_id }} · Результат уточняется</strong>
    <p>
      Сервер мог сохранить действие, но подтверждение не пришло. Проверяем заказ; повторно команду
      не отправляем.
    </p>
    <p v-if="actions.verificationCount.value >= 3">
      Статус пока не изменился. Позднее подтверждение всё ещё возможно. Перед новым действием
      проверьте заказ и согласуйте его с коллегами.
    </p>
    <div class="recovery-actions">
      <button class="button secondary" :disabled="actions.checking.value" @click="actions.verify()">
        {{ actions.checking.value ? 'Проверяем…' : 'Проверить статус' }}</button
      ><button
        v-if="actions.verificationCount.value >= 3"
        class="button secondary"
        :disabled="actions.checking.value || now - actions.lastVerified.value > 30_000"
        @click="actions.acknowledge()"
      >
        Я проверил, разрешить новое действие
      </button>
    </div>
  </div>
</template>
