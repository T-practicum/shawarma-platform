<script setup lang="ts">
import { Heart, LoaderCircle } from '@lucide/vue'
import { useRoute } from 'vue-router'

defineProps<{ name: string; authenticated: boolean; selected?: boolean; locked: boolean; saving: boolean }>()
const emit = defineEmits<{ toggle: [button: HTMLButtonElement] }>()
const route = useRoute()
</script>

<template>
  <RouterLink v-if="!authenticated" :to="{ path: '/login', query: { returnTo: route.fullPath, intent: 'favorites' } }" class="icon-button favorite-button" :aria-label="`Войти, чтобы сохранить «${name}»`" title="Войдите, чтобы сохранить точку">
    <Heart :size="22" aria-hidden="true" />
  </RouterLink>
  <button v-else type="button" class="icon-button favorite-button" :aria-label="`Избранное для точки «${name}»`" :title="selected ? 'Убрать из избранного' : 'В избранное'" :aria-pressed="selected" :aria-disabled="locked" :aria-busy="saving || undefined" @click="!locked && emit('toggle', $event.currentTarget as HTMLButtonElement)">
    <LoaderCircle v-if="saving" :size="22" class="spin" aria-hidden="true" />
    <Heart v-else :size="22" :fill="selected ? 'var(--color-accent)' : 'none'" aria-hidden="true" />
  </button>
</template>

<style scoped>
.favorite-button { flex: none; background: var(--color-surface-subtle); }
.favorite-button:hover { background: var(--color-border); }
.favorite-button[aria-pressed='true'] { background: var(--color-accent-soft); }
.favorite-button[aria-disabled='true'] { cursor: default; }
</style>
