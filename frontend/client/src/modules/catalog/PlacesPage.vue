<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, ref, watch } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { ArrowLeft, ArrowRight, Clock, Heart, Map as MapIcon, MapPin, Navigation, Store } from '@lucide/vue'
import { useSessionStore } from '@/modules/auth/session'
import { api, errorMessage, type Place } from '@/shared/api'
import { formatCoordinates, placeMapUrl } from '@/shared/lib/coordinates'
import StatePanel from '@/shared/ui/StatePanel.vue'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import CatalogPhoto from './CatalogPhoto.vue'
import FavoriteButton from './FavoriteButton.vue'
import { useFavorites } from './favorites'
import type { PlaceMapContext } from './usePlaceMap'

const PlacesMap = defineAsyncComponent(() => import('./PlacesMap.vue'))
const props = defineProps<{ favoritesOnly?: boolean }>()
const route = useRoute()
const router = useRouter()
const mapView = computed(() => !props.favoritesOnly && route.query.view === 'map')
const session = useSessionStore()
const favorites = useFavorites()
const publicPlaces = useQuery({ queryKey: ['places'], queryFn: ({ signal }) => api.listPlaces(signal), enabled: computed(() => !props.favoritesOnly), staleTime: 30_000, refetchInterval: 60_000 })
const placesQuery = computed(() => props.favoritesOnly ? favorites.query : publicPlaces)
const grid = ref<HTMLElement>()
const heading = ref<HTMLHeadingElement>()
const mapLink = ref<HTMLAnchorElement>()
const hours = (time: string) => time.slice(0, 5)
function pauseTime(value?: string | null) { return value ? new Intl.DateTimeFormat('ru-RU', { timeZone: 'Asia/Yekaterinburg', hour: '2-digit', minute: '2-digit' }).format(new Date(value)) : '' }

watch(mapView, (open) => {
  const target = open ? heading.value : mapLink.value
  target?.focus({ preventScroll: true })
}, { flush: 'post' })

function showList() {
  if (window.history.state?.fromPlacesList && window.history.state?.back) router.back()
  else void router.replace({ query: { ...route.query, view: undefined } })
}

function readMapContext(): PlaceMapContext | undefined {
  return window.history.state?.placeMap
}

function saveMapContext(placeMap: PlaceMapContext) {
  if (route.path === '/' && mapView.value) {
    window.history.replaceState({ ...window.history.state, placeMap }, '')
  }
}

async function toggleFavorite(place: Place, button: HTMLButtonElement) {
  if (!props.favoritesOnly || document.activeElement !== button) return favorites.toggle(place)
  const buttons = Array.from(grid.value?.querySelectorAll<HTMLButtonElement>('button.favorite-button') ?? [])
  const index = buttons.indexOf(button)
  const next = buttons[index + 1] ?? buttons[index - 1]
  await favorites.toggle(place)
  await nextTick()
  if (!button.isConnected && document.activeElement === document.body) {
    if (next?.isConnected) next.focus()
    else heading.value?.focus()
  }
}
</script>

<template>
  <main id="main-content" class="page">
    <RouterLink v-if="favoritesOnly" to="/" class="back-link"><ArrowLeft :size="18" aria-hidden="true" />Все точки</RouterLink>
    <button v-else-if="mapView" type="button" class="back-link places-back" @click="showList"><ArrowLeft :size="18" aria-hidden="true" />К списку</button>
    <div class="page-heading places-heading">
      <div class="page-heading__copy">
        <span v-if="!favoritesOnly && !mapView" class="eyebrow">Самовывоз · Оплата на кассе</span>
        <h1 ref="heading" tabindex="-1">{{ mapView ? 'Карта точек' : favoritesOnly ? 'Избранные точки' : 'Где заберёте заказ?' }}</h1>
      </div>
      <div v-if="!favoritesOnly && !mapView" class="places-actions">
        <RouterLink v-slot="{ href, navigate }" :to="{ query: { ...route.query, view: 'map' } }" :state="{ fromPlacesList: true }" custom>
          <a ref="mapLink" :href="href" class="button button--secondary" @click="navigate"><MapIcon :size="20" aria-hidden="true" />Карта точек</a>
        </RouterLink>
        <RouterLink to="/favorites" class="button button--secondary"><Heart :size="20" aria-hidden="true" />Избранное</RouterLink>
      </div>
    </div>
    <div v-if="!favoritesOnly && session.isAuthenticated && favorites.query.isError.value" class="stale-notice" role="status"><span>Не удалось загрузить избранное.</span><button type="button" class="text-link" @click="favorites.query.refetch()">Обновить избранное</button></div>
    <div v-if="favorites.failure.value" class="notice notice--error" role="alert">{{ favorites.failure.value.message }}</div>
    <StatePanel v-if="placesQuery.isPending.value" :title="favoritesOnly ? 'Загружаем избранное' : 'Загружаем точки'" kind="loading" />
    <StatePanel v-else-if="placesQuery.isError.value && !placesQuery.data.value" :title="favoritesOnly ? 'Не удалось загрузить избранное' : 'Не удалось загрузить точки'" :message="errorMessage(placesQuery.error.value)" kind="error" action-label="Попробовать ещё раз" @action="placesQuery.refetch()" />
    <template v-else>
      <div v-if="placesQuery.isError.value" class="stale-notice" role="status"><span>{{ favoritesOnly ? 'Избранное не обновилось. Показан последний загруженный список.' : 'Данные не обновились. Показаны последние доступные точки.' }}</span><button type="button" class="text-link" @click="placesQuery.refetch()">Обновить</button></div>
      <template v-if="!placesQuery.data.value?.length">
        <StatePanel v-if="favoritesOnly" title="В избранном пока пусто" message="Нажмите на сердечко рядом с точкой, чтобы сохранить её."><RouterLink to="/" class="button button--secondary">Выбрать точку</RouterLink></StatePanel>
        <StatePanel v-else title="Точки пока не добавлены" message="Здесь появятся места, в которых можно заказать еду. Попробуйте зайти позже." action-label="Обновить" @action="placesQuery.refetch()" />
      </template>
      <PlacesMap v-else-if="mapView" :places="placesQuery.data.value" :initial-context="readMapContext()" @context-change="saveMapContext" />
      <div v-else ref="grid" class="place-grid">
        <article v-for="(place, index) in placesQuery.data.value" :key="place.id" class="surface place-card">
          <div class="place-card__cover">
            <RouterLink :to="`/places/${place.id}`" class="catalog-frame place-card__photo" tabindex="-1" aria-hidden="true">
              <CatalogPhoto :photo="place.photo" :eager="index === 0"><Store :size="40" aria-hidden="true" /></CatalogPhoto>
            </RouterLink>
            <FavoriteButton class="place-card__favorite" :name="place.name" :authenticated="session.isAuthenticated" :selected="favorites.selected(place.id)" :locked="favorites.locked.value" :saving="favorites.savingId.value === place.id" @toggle="toggleFavorite(place, $event)" />
          </div>
          <div class="place-card__content">
            <div class="place-card__copy">
              <h2>{{ place.name }}</h2>
              <p class="place-card__meta"><MapPin :size="18" aria-hidden="true" />{{ place.address }}</p>
            </div>
            <div class="place-card__availability">
              <StatusBadge :status="place.status" />
              <p class="place-card__meta"><Clock :size="16" aria-hidden="true" />{{ hours(place.opening_time) }}–{{ hours(place.closing_time) }}</p>
            </div>
            <p v-if="place.status === 'PAUSED' && place.paused_until" class="small muted">Пауза до {{ pauseTime(place.paused_until) }}. Проверим приём перед оформлением.</p>
            <p v-else-if="place.status === 'CLOSING_SOON'" class="small muted">Точка выдаёт уже принятые заказы.</p>
            <div class="place-card__links">
              <RouterLink :to="`/places/${place.id}`" class="button button--secondary">Посмотреть меню<ArrowRight :size="18" aria-hidden="true" /></RouterLink>
              <a v-if="placeMapUrl(place.coordinates)" :href="placeMapUrl(place.coordinates)!" target="_blank" rel="noopener noreferrer" class="map-link" :title="formatCoordinates(place.coordinates) ?? undefined" :aria-label="`Открыть точку «${place.name}» на карте`"><Navigation :size="16" aria-hidden="true" /><span>На карте</span></a>
            </div>
          </div>
        </article>
      </div>
    </template>
  </main>
</template>

<style scoped>
.places-heading { flex-wrap: wrap; align-items: center; }
.places-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.places-actions .button { padding-inline: 14px; }
.places-back { padding-inline: 0; border: 0; background: transparent; }
@media (max-width: 359px) {
  .places-actions .button { padding-inline: 12px; font-size: 14px; }
}
.place-card__favorite { position: absolute; right: 12px; top: 12px; border-radius: 50%; }
.place-card__favorite:not([aria-pressed='true']) { background: var(--color-surface); }
</style>
