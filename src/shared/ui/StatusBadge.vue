<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{ status: string; label?: string }>()
const statuses: Record<string, { label: string; tone: string }> = {
  OPEN: { label: 'Приём открыт', tone: 'success' }, PAUSED: { label: 'Приём на паузе', tone: 'warning' },
  CLOSED: { label: 'Закрыто', tone: 'neutral' }, CLOSING_SOON: { label: 'Новые заказы уже не принимаются', tone: 'warning' },
  CREATED: { label: 'Заказ создан', tone: 'info' }, ACCEPTED: { label: 'Заказ принят', tone: 'info' },
  COOKING: { label: 'Готовим', tone: 'warning' }, READY: { label: 'Можно забирать', tone: 'success' },
  COMPLETED: { label: 'Заказ выдан', tone: 'neutral' }, CANCELLED: { label: 'Заказ отменён', tone: 'danger' },
}
const badge = computed(() => statuses[props.status] ?? { label: 'Статус уточняется', tone: 'neutral' })
</script>

<template><span class="status-badge" :class="`status-badge--${badge.tone}`"><span class="status-badge__dot" aria-hidden="true" />{{ label ?? badge.label }}</span></template>
