<script setup lang="ts">
import { computed } from 'vue'
import { useClock } from '../../app/query'
import type { PendingPromoCommand } from './commandState'
import type { usePromoActions } from './usePromoActions'

const props = defineProps<{
  actions: ReturnType<typeof usePromoActions>
  command?: PendingPromoCommand | undefined
}>()

const { now, online } = useClock()
const checked = computed(() =>
  props.command ? props.actions.state.verified[props.command.key] : undefined,
)
const fresh = computed(
  () => checked.value && now.value - checked.value.at <= 30_000 && online.value,
)
const acknowledged = computed(
  () => props.command && props.actions.state.retryAllowed === props.command.key,
)
const canAllowRetry = computed(
  () => !!props.command && props.command.kind === 'create' && checked.value?.matchedPromoId === null,
)
</script>

<template>
  <div class="promo-feedback" aria-live="polite">
    <p v-if="actions.state.failure" class="notice danger" role="alert">
      {{ actions.state.failure }}
    </p>
    <p v-if="actions.state.message" class="notice info" role="status">
      {{ actions.state.message }}
    </p>
    <div v-if="command" class="notice warning">
      <strong>Результат действия с промокодом требует проверки</strong>
      <p>
        Предыдущая команда для «{{ command.code }}» могла выполниться. Сначала проверьте актуальный
        список промокодов, чтобы избежать дубликата.
      </p>
      <div class="recovery-actions">
        <button
          class="button secondary"
          type="button"
          :disabled="!!actions.state.checkingKey || !!actions.state.busyKey || !online"
          @click="actions.verify(command)"
        >
          {{ actions.state.checkingKey === command.key ? 'Проверяем…' : 'Проверить список' }}
        </button>
        <button
          v-if="fresh && !acknowledged"
          class="button secondary"
          type="button"
          :disabled="!!actions.state.busyKey || !!actions.state.checkingKey"
          @click="actions.acknowledge(command)"
        >
          {{ canAllowRetry ? 'Разрешить повторную отправку' : 'Состояние просмотрено' }}
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.promo-feedback {
  display: grid;
  gap: 12px;
}
.promo-feedback:not(:empty) {
  margin-bottom: 24px;
}
.recovery-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 12px;
}
</style>
