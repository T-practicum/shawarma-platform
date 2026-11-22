<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { Clock, MapPin, Store, ArrowRight, ShoppingBag } from '@lucide/vue'
import { api, errorMessage } from '@/shared/api/client'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
const placesQuery = useQuery({ queryKey: ['places'], queryFn: ({ signal }) => api.listPlaces(signal), staleTime: 30_000, refetchInterval: 60_000 })
const hours = (time: string) => time.slice(0, 5)
function pauseTime(value?: string | null) { return value ? new Intl.DateTimeFormat('ru-RU', { timeZone: 'Asia/Yekaterinburg', hour: '2-digit', minute: '2-digit' }).format(new Date(value)) : '' }
</script>

<template>
  <main id="main-content" class="page">
    <div class="page-heading"><div class="page-heading__copy"><span class="eyebrow">Самовывоз · Оплата на кассе</span><h1>Где заберёте заказ?</h1><p>Выберите удобную точку. Меню можно посмотреть без входа.</p></div><ShoppingBag class="places-heading-icon" :size="32" aria-hidden="true" /></div>
    <StatePanel v-if="placesQuery.isPending.value" title="Загружаем точки" kind="loading" />
    <StatePanel v-else-if="placesQuery.isError.value && !placesQuery.data.value" title="Не удалось загрузить точки" :message="errorMessage(placesQuery.error.value)" kind="error" action-label="Попробовать ещё раз" @action="placesQuery.refetch()" />
    <template v-else>
      <div v-if="placesQuery.isError.value" class="stale-notice" role="status"><span>Данные не обновились. Показаны последние доступные точки.</span><button class="text-link" @click="placesQuery.refetch()">Обновить</button></div>
      <StatePanel v-if="!placesQuery.data.value?.length" title="Точки пока не добавлены" message="Здесь появятся места, в которых можно заказать еду. Попробуйте зайти позже." action-label="Обновить" @action="placesQuery.refetch()" />
      <div v-else class="place-grid">
        <article v-for="place in placesQuery.data.value" :key="place.id" class="surface place-card">
          <div class="place-card__top"><span class="place-card__symbol"><Store :size="28" aria-hidden="true" /></span><StatusBadge :status="place.status" /></div>
          <div class="place-card__copy"><h2>{{ place.name }}</h2><p class="place-card__meta"><MapPin :size="18" aria-hidden="true" />{{ place.address }}</p><p class="place-card__meta"><Clock :size="18" aria-hidden="true" />{{ hours(place.opening_time) }}–{{ hours(place.closing_time) }} <span>· Уфа</span></p><p v-if="place.status === 'PAUSED' && place.paused_until" class="small muted">Пауза до {{ pauseTime(place.paused_until) }}. Проверим приём перед оформлением.</p><p v-else-if="place.status === 'CLOSING_SOON'" class="small muted">Точка выдаёт уже принятые заказы.</p></div>
          <RouterLink :to="`/places/${place.id}`" class="button button--secondary">Посмотреть меню<ArrowRight :size="18" aria-hidden="true" /></RouterLink>
        </article>
      </div>
    </template>
  </main>
</template>

<style scoped>.places-heading-icon { margin-top: 28px; color: #7b818b; } @media(max-width:767px) { .places-heading-icon { display: none; } }</style>
