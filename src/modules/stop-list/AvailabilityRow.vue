<script setup lang="ts">
import { computed } from 'vue'
import { LoaderCircle } from '@lucide/vue'
import {
  stopListItemKey,
  type MenuItem,
  type MenuModifier,
  type StopListItem,
} from '../../shared/api/models'
import CategoryIcon from '../menu/CategoryIcon.vue'
import { categoryLabel } from '../menu/menuForm'

const props = defineProps<{
  dish: MenuItem
  modifier?: MenuModifier
  disabled: boolean
  saving: boolean
  pendingKey: string | null
  failureKey: string | null
  failure: string
}>()
const emit = defineEmits<{ change: [command: StopListItem] }>()
const item = computed(() => props.modifier ?? props.dish)
const type = computed(() => (props.modifier ? 'MODIFIER' : 'MENU_ITEM'))
const key = computed(() => stopListItemKey({ id: item.value.id, type: type.value }))
const pending = computed(() => key.value === props.pendingKey)
const failed = computed(() => key.value === props.failureKey && !!props.failure)
const label = computed(() => {
  const { dish, modifier } = props
  if (!modifier) return `Блюдо «${dish.name}»`
  return modifier.type === 'ADDON'
    ? `Добавка «${modifier.name}» к блюду «${dish.name}»`
    : `Исключение «${modifier.name}» из блюда «${dish.name}»`
})

function toggle() {
  if (props.disabled) return
  emit('change', { id: item.value.id, type: type.value, is_available: !item.value.is_available })
}
</script>

<template>
  <div class="availability-row" :class="{ 'modifier-row': modifier }">
    <div class="identity">
      <CategoryIcon v-if="!modifier" :category="dish.category" :photo="dish.photo" :size="52" />
      <div class="title-line">
        <template v-if="modifier">
          <span>{{ modifier.name }}</span>
          <span class="small-label">{{
            modifier.type === 'ADDON' ? 'Добавка' : 'Исключение'
          }}</span>
        </template>
        <template v-else>
          <h2>{{ dish.name }}</h2>
          <span class="badge neutral">{{ categoryLabel(dish.category) }}</span>
        </template>
      </div>
    </div>
    <button
      type="button"
      class="availability-switch"
      role="switch"
      :aria-label="label"
      :aria-checked="item.is_available"
      :aria-disabled="disabled"
      :aria-busy="pending && saving"
      :aria-describedby="failed || pending ? `feedback-${key}` : undefined"
      @click="toggle"
    >
      <span class="availability-label" :class="item.is_available ? 'success-text' : 'warning-text'">
        <LoaderCircle v-if="pending && saving" class="spinning" :size="16" aria-hidden="true" />
        <span v-else class="status-dot" />
        {{ item.is_available ? 'Доступно' : 'Недоступно' }}
      </span>
      <span class="switch-track" aria-hidden="true" />
    </button>
    <p v-if="failed" :id="`feedback-${key}`" class="field-error" role="alert">{{ failure }}</p>
    <p
      v-else-if="pending"
      :id="`feedback-${key}`"
      role="status"
      :class="saving ? 'sr-only' : 'small-label warning-text'"
    >
      {{ saving ? 'Сохраняем изменение' : 'Изменение не подтверждено. Проверьте стоп-лист.' }}
    </p>
  </div>
</template>

<style scoped>
.availability-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 8px 20px;
  padding-block: 16px;
}
.availability-row > p {
  grid-column: 1 / -1;
  overflow-wrap: anywhere;
}
.identity,
.title-line {
  display: flex;
  align-items: center;
  gap: 16px;
  min-width: 0;
}
.title-line {
  flex-wrap: wrap;
  gap: 6px 12px;
  overflow-wrap: anywhere;
}
.title-line h2 {
  font-size: 18px;
  line-height: 24px;
}
.modifier-row {
  margin-left: 26px;
  padding: 6px 0 6px 40px;
  border-left: 2px solid var(--color-border);
}
.modifier-row + .modifier-row {
  border-top: 1px solid var(--color-border);
}
.availability-switch {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 16px;
  min-height: var(--control-height);
  padding: 0 2px;
  border: 0;
  border-radius: var(--radius-control);
  background: transparent;
  cursor: pointer;
}
.availability-label {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  line-height: 20px;
  font-weight: 500;
}
.switch-track {
  flex: none;
  width: 44px;
  height: 28px;
  padding: 3px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-pill);
  background: var(--color-disabled-bg);
  transition: background-color var(--motion-fast);
}
.switch-track::before {
  content: '';
  display: block;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  background: var(--color-text);
  transition: transform var(--motion-fast);
}
[aria-checked='true'] .switch-track {
  background: var(--color-accent);
  border-color: var(--color-warning);
}
[aria-checked='true'] .switch-track::before {
  transform: translateX(16px);
}
[aria-disabled='false']:hover .switch-track {
  border-color: var(--color-text);
}
[aria-disabled='true'] {
  cursor: not-allowed;
}
[aria-disabled='true'] .switch-track {
  opacity: 0.6;
}
[aria-busy='true'] {
  cursor: progress;
}
@media (max-width: 767px) {
  .modifier-row {
    margin-left: 12px;
    padding-left: 14px;
  }
}
@media (max-width: 479px) {
  .availability-row {
    grid-template-columns: minmax(0, 1fr);
    gap: 4px;
  }
  .availability-switch {
    justify-content: space-between;
  }
  .identity {
    gap: 12px;
  }
}
</style>
