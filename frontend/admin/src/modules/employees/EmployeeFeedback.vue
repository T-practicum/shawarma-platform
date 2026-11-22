<script setup lang="ts">
import { computed } from 'vue'
import { useClock } from '../../app/query'
import type { PendingEmployeeCommand } from './commandState'
import type { useEmployeeActions } from './useEmployeeActions'

const props = defineProps<{
  actions: ReturnType<typeof useEmployeeActions>
  command?: PendingEmployeeCommand | undefined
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
</script>

<template>
  <div class="employee-feedback" aria-live="polite">
    <p v-if="actions.state.failure" class="notice danger" role="alert">
      {{ actions.state.failure }}
    </p>
    <p v-if="actions.state.message" class="notice info" role="status">
      {{ actions.state.message }}
    </p>
    <div v-if="command" class="notice warning">
      <strong>Результат сохранения требует проверки</strong>
      <p v-if="command.kind === 'password'">
        Пароль не возвращается в API. Чтение профиля не подтверждает его сохранение.
      </p>
      <p v-else>Предыдущая команда могла выполниться. Сначала прочитайте актуальные данные.</p>
      <div class="recovery-actions">
        <button
          class="button secondary"
          type="button"
          :disabled="!!actions.state.checkingKey || !!actions.state.busyKey || !online"
          @click="actions.verify(command)"
        >
          {{ actions.state.checkingKey === command.key ? 'Проверяем…' : 'Проверить состояние' }}
        </button>
        <button
          v-if="fresh && !acknowledged"
          class="button secondary"
          type="button"
          :disabled="!!actions.state.busyKey || !!actions.state.checkingKey"
          @click="actions.acknowledge(command)"
        >
          {{
            command.kind === 'password'
              ? 'Задать пароль ещё раз'
              : command.kind === 'create' && !checked?.employeeId
                ? 'Повторить с этим логином'
                : 'Состояние просмотрено'
          }}
        </button>
        <RouterLink
          v-if="command.kind === 'create' && checked?.employeeId"
          class="text-button"
          :to="`/employees/${checked.employeeId}`"
          >Открыть найденного сотрудника</RouterLink
        >
      </div>
    </div>
  </div>
</template>

<style scoped>
.employee-feedback {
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
