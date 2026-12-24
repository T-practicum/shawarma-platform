<script setup lang="ts">
import { computed } from 'vue'
import { useClock } from '../../app/query'
import type { PendingMenuCommand } from './commandState'
import type { useMenuActions } from './useMenuActions'

const props = defineProps<{
  actions: ReturnType<typeof useMenuActions>
  command?: PendingMenuCommand | undefined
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
const canAllowRetry = computed(() => {
  if (!props.command || !checked.value) return false
  if (props.command.kind === 'create-item') return checked.value.matchedItemId === null
  if (props.command.kind === 'create-modifier') return checked.value.matchedModifierId === null
  return false
})
</script>

<template>
  <div class="menu-feedback" aria-live="polite">
    <p v-if="actions.feedback.failure" class="notice danger" role="alert">
      {{ actions.feedback.failure }}
    </p>
    <p v-if="actions.feedback.message" class="notice info" role="status">
      {{ actions.feedback.message }}
    </p>
    <div v-if="command" class="notice warning">
      <strong>Результат сохранения требует проверки</strong>
      <p>
        Предыдущая команда могла выполниться. Сначала проверьте актуальное меню, чтобы не создать
        дубликат.
      </p>
      <div class="recovery-actions">
        <button
          class="button secondary"
          type="button"
          :disabled="!!actions.state.checkingKey || !!actions.state.busyKey || !online"
          @click="actions.verify(command)"
        >
          {{ actions.state.checkingKey === command.key ? 'Проверяем…' : 'Проверить меню' }}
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
        <RouterLink
          v-if="command.kind === 'create-item' && checked?.matchedItemId"
          class="text-button"
          :to="`/menu/${checked.matchedItemId}`"
          >Открыть найденное блюдо</RouterLink
        >
      </div>
    </div>
  </div>
</template>

<style scoped>
.menu-feedback {
  display: grid;
  gap: 12px;
}
.recovery-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 12px;
}
</style>
