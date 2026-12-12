<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ArrowRight, Clock, Crosshair, Layers, MapPin, Minus, Plus, Store } from '@lucide/vue'
import type { Place } from '@/shared/api'
import StatusBadge from '@/shared/ui/StatusBadge.vue'
import CatalogPhoto from './CatalogPhoto.vue'
import { hasYandexTiles, usePlaceMap, type PlaceMapContext } from './usePlaceMap'
import yandexLogo from './yandex-maps-logo.png'

const props = defineProps<{ places: Place[]; initialContext?: PlaceMapContext }>()
const emit = defineEmits<{ contextChange: [context: PlaceMapContext] }>()
const host = ref<HTMLDivElement>()
const detail = ref<HTMLElement>()
const selectedId = ref(props.initialContext?.selectedId ?? null)
const selected = computed(() => props.places.find(place => place.id === selectedId.value))
const tileCredit = import.meta.env.VITE_OSM_TILE_ATTRIBUTION?.trim()
const hours = (place: Place) => `${place.opening_time.slice(0, 5)}–${place.closing_time.slice(0, 5)}`
const { provider, state, fallback, mappedIds, canZoomIn, canZoomOut, selectProvider, showAll, revealMarker, rememberView, changeZoom, retry } =
  usePlaceMap(host, () => props.places, selectedId, props.initialContext?.viewport, chooseMarker, (context) => emit('contextChange', context))

watch(selected, (place) => {
  if (!place && selectedId.value !== null) selectedId.value = null
})
watch(selectedId, rememberView)

function chooseMarker(id: number) {
  selectedId.value = id
}

async function chooseFromList(id: number) {
  selectedId.value = id
  revealMarker(id)
  await nextTick()
  detail.value?.focus({ preventScroll: true })
  detail.value?.scrollIntoView({ block: 'nearest' })
}
</script>

<template>
  <div class="places-map">
    <section v-if="mappedIds.size" class="surface places-map__canvas" aria-label="Интерактивная карта">
      <div class="places-map__tools">
        <div class="places-map__providers" role="group" aria-label="Подложка карты">
          <Layers :size="18" aria-hidden="true" />
          <button type="button" :disabled="!hasYandexTiles" :aria-pressed="provider === 'yandex'" @click="selectProvider('yandex')">Яндекс Карты</button>
          <button type="button" :aria-pressed="provider === 'osm'" @click="selectProvider('osm')">OpenStreetMap</button>
        </div>
        <button type="button" class="icon-button places-map__reset" aria-label="Показать все точки" title="Показать все точки" @click="showAll"><Crosshair :size="20" aria-hidden="true" /></button>
      </div>
      <div class="places-map__frame">
        <div ref="host" class="places-map__host" aria-label="Метки точек самовывоза" role="region" />
        <div class="places-map__zoom" role="group" aria-label="Масштаб карты">
          <button type="button" class="icon-button" aria-label="Приблизить" title="Приблизить" :disabled="!canZoomIn" @click="changeZoom(1)"><Plus :size="20" aria-hidden="true" /></button>
          <button type="button" class="icon-button" aria-label="Отдалить" title="Отдалить" :disabled="!canZoomOut" @click="changeZoom(-1)"><Minus :size="20" aria-hidden="true" /></button>
        </div>
        <div v-if="state !== 'ready'" class="places-map__overlay">
          <p role="status">{{ state === 'loading' ? 'Загружаем карту…' : 'Карта недоступна. Выберите точку из списка.' }}</p>
          <button v-if="state === 'unavailable'" type="button" class="button button--secondary" @click="retry">Повторить загрузку</button>
        </div>
        <a v-if="provider === 'yandex'" class="places-map__logo" href="https://yandex.ru/maps/" target="_blank" rel="noopener noreferrer">
          <img :src="yandexLogo" alt="Яндекс Карты" width="88" height="48" />
        </a>
        <div v-else class="places-map__attribution">
          © <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener noreferrer">OpenStreetMap contributors</a><span v-if="tileCredit"> · {{ tileCredit }}</span>
        </div>
      </div>
      <p v-if="fallback" class="places-map__note small muted" role="status">Яндекс Карты недоступны. Показываем OpenStreetMap.</p>
    </section>
    <section v-else class="surface places-map__empty">
      <MapPin :size="28" aria-hidden="true" />
      <p>Точки пока не отмечены на карте. Выберите место самовывоза из списка.</p>
    </section>

    <aside class="places-map__panel" aria-label="Выбор точки">
      <section v-if="selected" class="surface places-map__detail" aria-labelledby="selected-place-title">
        <div v-if="selected.photo" class="catalog-frame places-map__thumbnail">
          <CatalogPhoto :photo="selected.photo" eager><Store :size="24" aria-hidden="true" /></CatalogPhoto>
        </div>
        <div class="places-map__detail-copy">
          <h2 id="selected-place-title" ref="detail" tabindex="-1">{{ selected.name }}</h2>
          <p class="small muted">{{ selected.address }}</p>
          <div class="places-map__meta">
            <StatusBadge :status="selected.status" />
            <span class="places-map__hours small muted"><Clock :size="16" aria-hidden="true" />{{ hours(selected) }}</span>
          </div>
        </div>
        <RouterLink :to="`/places/${selected.id}`" class="button button--primary places-map__action">Посмотреть меню<ArrowRight :size="18" aria-hidden="true" /></RouterLink>
      </section>
      <section class="surface places-map__list" aria-labelledby="map-list-title">
        <h2 id="map-list-title">Все точки</h2>
        <ul>
          <li v-for="place in places" :key="place.id">
            <button type="button" class="places-map__row" :aria-pressed="selectedId === place.id" @click="chooseFromList(place.id)">
              <MapPin :size="18" aria-hidden="true" />
              <span class="places-map__row-copy">
                <strong>{{ place.name }}</strong>
                <span class="small muted">{{ place.address }}</span>
                <span v-if="!mappedIds.has(place.id)" class="small muted">На карте пока не отмечена</span>
              </span>
              <StatusBadge :status="place.status" />
            </button>
          </li>
        </ul>
      </section>
    </aside>
  </div>
</template>

<style scoped>
.places-map { display: grid; grid-template-columns: minmax(0, 1fr) clamp(340px, 34%, 392px); gap: 20px; align-items: start; }
.places-map__canvas, .places-map__empty, .places-map__panel { min-width: 0; }
.places-map__tools { display: flex; justify-content: space-between; align-items: center; flex-wrap: wrap; gap: 4px; padding: 8px 12px; }
.places-map__providers { display: flex; flex-wrap: wrap; align-items: center; gap: 2px; min-width: 0; }
.places-map__providers > svg { margin-inline: 4px; color: var(--color-text-secondary); }
.places-map__providers button {
  border: 0;
  border-radius: var(--radius-control);
  min-height: 44px;
  padding: 6px 10px;
  background: transparent;
  color: var(--color-text);
  font-size: 14px;
  font-weight: 600;
}
.places-map__providers button[aria-pressed='true'] { background: var(--color-accent-soft); }
.places-map__providers button:hover:not(:disabled):not([aria-pressed='true']) { background: var(--color-surface-subtle); }
.places-map__providers button:disabled { color: var(--color-text-muted); }
.places-map__reset { background: var(--color-surface-subtle); }
.places-map__frame {
  position: relative;
  isolation: isolate;
  overflow: hidden;
  border-radius: 0 0 var(--radius-card) var(--radius-card);
  background: var(--color-surface-subtle);
}
.places-map__host { width: 100%; height: clamp(400px, 62svh, 640px); background: var(--color-surface-subtle); }
.places-map__zoom {
  position: absolute;
  z-index: 501;
  inset: 12px 12px auto auto;
  display: grid;
  gap: 1px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-control);
  background: var(--color-border);
  box-shadow: 0 2px 6px rgb(36 37 40 / 12%);
}
.places-map__zoom .icon-button { background: var(--color-surface); }
.places-map__zoom .icon-button:first-child { border-radius: var(--radius-control) var(--radius-control) 0 0; }
.places-map__zoom .icon-button:last-child { border-radius: 0 0 var(--radius-control) var(--radius-control); }
.places-map__zoom .icon-button:hover:not(:disabled) { background: var(--color-surface-subtle); }
.places-map__zoom .icon-button:disabled { color: var(--color-text-muted); }
.places-map__zoom .icon-button:focus-visible { z-index: 1; }
.places-map__host :deep(.place-pin) { border-radius: 50%; }
.places-map__host :deep(.place-pin__dot) {
  --pin-size: 26px;
  position: absolute;
  top: 40px;
  left: 50%;
  width: var(--pin-size);
  height: var(--pin-size);
  border: 3px solid var(--color-surface);
  border-radius: 50% 50% 50% 3px;
  background: var(--color-text);
  box-shadow: 0 2px 6px rgb(36 37 40 / 30%);
  /* Keep the rotated tip aligned to the Leaflet anchor for either size. */
  transform: translate(-50%, calc(-120.71% + 1px)) rotate(-45deg);
}
.places-map__host :deep(.place-pin[aria-pressed='true'] .place-pin__dot) {
  --pin-size: 32px;
  border-color: var(--color-text);
  background: var(--color-accent);
}
.places-map__overlay {
  position: absolute;
  z-index: 500;
  inset: 0;
  display: grid;
  place-content: center;
  justify-items: center;
  gap: 12px;
  padding: 12px 48px;
  text-align: center;
  pointer-events: none;
}
.places-map__overlay p { padding: 8px 12px; border-radius: 12px; background: var(--color-surface); color: var(--color-text-secondary); }
.places-map__overlay .button { pointer-events: auto; }
.places-map__logo, .places-map__attribution { position: absolute; z-index: 501; inset-inline-end: 0; bottom: 0; }
.places-map__logo img { display: block; }
.places-map__attribution { max-width: 100%; padding: 2px 8px; background: var(--color-surface); font-size: 12px; overflow-wrap: anywhere; }
.places-map__attribution a { text-decoration: underline; }
.places-map__note { padding: 8px 16px 12px; }
.places-map__empty { padding: 24px; display: flex; align-items: center; gap: 12px; color: var(--color-text-secondary); }
.places-map__panel { display: grid; gap: 12px; }
.places-map__detail { display: flex; align-items: flex-start; flex-wrap: wrap; gap: 12px; padding: 16px; }
.places-map__thumbnail { flex: 0 0 72px; aspect-ratio: 1; background: var(--color-surface-subtle); }
.places-map__detail-copy { flex: 1; min-width: min(100%, 140px); display: grid; gap: 4px; overflow-wrap: anywhere; }
.places-map__detail h2 { font-size: 20px; line-height: 1.3; }
.places-map__meta, .places-map__hours { display: flex; align-items: center; gap: 4px 8px; }
.places-map__meta { margin-top: 4px; flex-wrap: wrap; }
.places-map :deep(.status-badge) { line-height: 1.43; }
.places-map__action { flex-basis: 100%; }
.places-map__list { padding: 16px; display: grid; gap: 8px; }
.places-map__list h2 { font-size: 20px; }
.places-map__list ul { display: grid; gap: 4px; list-style: none; padding: 0; margin: 0; }
.places-map__row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  width: 100%;
  min-height: 48px;
  gap: 4px 8px;
  padding: 10px 8px;
  border: 0;
  border-radius: var(--radius-control);
  color: var(--color-text);
  background: transparent;
  text-align: start;
}
.places-map__row:hover { background: var(--color-surface-subtle); }
.places-map__row[aria-pressed='true'] { background: var(--color-accent-soft); }
.places-map__row > svg { align-self: flex-start; margin-top: 4px; }
.places-map__row-copy { flex: 1; min-width: min(100%, 120px); display: grid; overflow-wrap: anywhere; }
@media (max-width: 959px) {
  .places-map { grid-template-columns: minmax(0, 1fr); gap: 12px; }
  .places-map__host { height: clamp(240px, 36svh, 400px); }
}
@media (max-width: 359px) {
  .places-map__providers > svg { display: none; }
  .places-map__providers button { padding-inline: 8px; }
  .places-map__action { padding-inline: 12px; }
  .places-map__action svg { display: none; }
}
</style>
