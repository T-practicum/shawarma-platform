<script setup lang="ts">
import { Minus, Plus } from '@lucide/vue'
const value = defineModel<number>({ required: true })
withDefaults(defineProps<{ disabled?: boolean; label?: string; min?: number; max?: number }>(), { disabled: false, label: 'блюда', min: 1, max: 2147483647 })
</script>

<template>
  <div class="quantity-control" role="group" :aria-label="`Количество ${label}`">
    <button type="button" :disabled="disabled || value <= min" :aria-label="`Уменьшить количество ${label}`" @click="value = Math.max(min, value - 1)"><Minus :size="20" aria-hidden="true" /></button>
    <span class="quantity-control__value" aria-live="polite" aria-atomic="true">{{ value }}</span>
    <button type="button" :disabled="disabled || value >= max" :aria-label="`Увеличить количество ${label}`" @click="value = Math.min(max, value + 1)"><Plus :size="20" aria-hidden="true" /></button>
  </div>
</template>
