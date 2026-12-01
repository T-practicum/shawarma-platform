<script setup lang="ts">
import { LoaderCircle, Plus, RotateCcw } from '@lucide/vue'

defineProps<{
  orderId: number
  busy: boolean
  disabled: boolean
  primary?: boolean
  label?: string
  feedback?: { message: string; linkToCart: boolean } | null
}>()
defineEmits<{ add: [] }>()
</script>

<template>
  <div class="order-reorder">
    <button
      type="button"
      class="button button--full"
      :class="primary ? 'button--primary' : 'button--secondary'"
      :aria-label="`${label ?? 'Добавить в корзину заказ'} №${orderId}`"
      :aria-busy="busy"
      :disabled="disabled"
      @click="$emit('add')"
    >
      <LoaderCircle v-if="busy" class="spin" :size="18" aria-hidden="true" />
      <RotateCcw v-else-if="primary" :size="18" aria-hidden="true" />
      <Plus v-else :size="18" aria-hidden="true" />
      {{ busy ? 'Добавляем…' : label ?? 'Добавить в корзину' }}
    </button>
    <div class="order-reorder__feedback small" role="status">
      <template v-if="feedback">
        <p>{{ feedback.message }}</p>
        <RouterLink v-if="feedback.linkToCart" to="/cart" class="text-link">Открыть корзину</RouterLink>
      </template>
    </div>
  </div>
</template>

<style scoped>
.order-reorder__feedback:not(:empty) { margin-top: 12px; }
.order-reorder__feedback { overflow-wrap: anywhere; }
</style>
