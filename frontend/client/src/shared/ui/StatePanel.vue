<script setup lang="ts">
import { CircleAlert, ShoppingBag, RefreshCw } from '@lucide/vue'
withDefaults(defineProps<{ title: string; message?: string; kind?: 'loading' | 'error' | 'empty'; actionLabel?: string }>(), { kind: 'empty', message: '', actionLabel: '' })
defineEmits<{ action: [] }>()
</script>

<template>
  <div v-if="kind === 'loading'" class="loading-panel" role="status" aria-live="polite" :aria-label="title">
    <div class="skeleton skeleton--heading" />
    <div class="skeleton-grid"><div v-for="n in 3" :key="n" class="skeleton skeleton--card" /></div>
    <span class="sr-only">{{ title }}</span>
  </div>
  <section v-else class="state-panel surface" :role="kind === 'error' ? 'alert' : undefined">
    <span class="state-panel__icon" :class="{ 'state-panel__icon--error': kind === 'error' }">
      <CircleAlert v-if="kind === 'error'" :size="28" aria-hidden="true" />
      <ShoppingBag v-else :size="28" aria-hidden="true" />
    </span>
    <h2>{{ title }}</h2>
    <p v-if="message" class="muted">{{ message }}</p>
    <button v-if="actionLabel" type="button" class="button button--secondary" @click="$emit('action')">
      <RefreshCw v-if="kind === 'error'" :size="18" aria-hidden="true" />{{ actionLabel }}
    </button>
    <slot />
  </section>
</template>
