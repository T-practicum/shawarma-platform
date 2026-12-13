<script setup lang="ts">
import { ref, watch } from 'vue'
import Dialog from 'primevue/dialog'
import { Crosshair, Layers } from '@lucide/vue'
import {
  control,
  icon,
  map,
  marker,
  tileLayer,
  type LatLng,
  type LeafletMouseEvent,
  type Map as LeafletMap,
  type Marker,
} from 'leaflet'
import 'leaflet/dist/leaflet.css'
import markerUrl from 'leaflet/dist/images/marker-icon.png'
import markerRetinaUrl from 'leaflet/dist/images/marker-icon-2x.png'
import markerShadowUrl from 'leaflet/dist/images/marker-shadow.png'
import type { PlaceCoordinates } from '../../shared/api/models'
import { formatCoordinate, formatCoordinatesLabel } from './coordinates'
import yandexLogo from './yandex-maps-logo.png'

const props = defineProps<{ initial: PlaceCoordinates; address: string | undefined }>()
const visible = defineModel<boolean>('visible', { required: true })
const emit = defineEmits<{ select: [coordinates: NonNullable<PlaceCoordinates>] }>()

const yandexTilesKey = (import.meta.env.VITE_YANDEX_TILES_API_KEY as string | undefined)?.trim()
const yandexTileUrl = yandexTilesKey
  ? `https://tiles.api-maps.yandex.ru/v1/tiles/?x={x}&y={y}&z={z}&lang=ru_RU&l=map&projection=web_mercator&apikey=${encodeURIComponent(yandexTilesKey)}`
  : ''
const providerStorageKey = 'shawarma.place.map-provider'
const maxZoom = yandexTilesKey ? 20 : 19

function prefersOpenStreetMap() {
  try {
    return localStorage.getItem(providerStorageKey) === 'osm'
  } catch {
    return false
  }
}

const openStreetMap = ref(!yandexTilesKey || prefersOpenStreetMap())

function toggleProvider() {
  openStreetMap.value = !openStreetMap.value
  try {
    localStorage.setItem(providerStorageKey, openStreetMap.value ? 'osm' : 'yandex')
  } catch {
    // The map still switches when browser storage is unavailable.
  }
}

const mapHost = ref<HTMLDivElement>()
const selection = ref<PlaceCoordinates>(null)
const mapState = ref<'loading' | 'ready' | 'unavailable'>('loading')
const ufaCenter: [number, number] = [54.735147, 55.958727]
const pinIcon = icon({
  iconUrl: markerUrl,
  iconRetinaUrl: markerRetinaUrl,
  shadowUrl: markerShadowUrl,
  iconSize: [25, 41],
  iconAnchor: [12, 41],
  shadowSize: [41, 41],
})

let mapInstance: LeafletMap | undefined
let pin: Marker | undefined

function showPin(coordinates: NonNullable<PlaceCoordinates>) {
  if (!mapInstance) return
  const position: [number, number] = [coordinates.latitude, coordinates.longitude]
  if (pin) {
    pin.setLatLng(position)
    return
  }
  const newPin = marker(position, {
    icon: pinIcon,
    draggable: true,
    autoPan: true,
    alt: 'Выбранная точка',
  }).addTo(mapInstance)
  newPin.on('dragend', () => selectPoint(newPin.getLatLng()))
  pin = newPin
}

function selectPoint(position: LatLng) {
  const point = position.wrap()
  selection.value = {
    latitude: Number(formatCoordinate(point.lat)),
    longitude: Number(formatCoordinate(point.lng)),
  }
  showPin(selection.value)
}

function useMapCenter() {
  if (mapInstance && mapState.value === 'ready') selectPoint(mapInstance.getCenter())
}

function applySelection() {
  if (!selection.value) return
  emit('select', selection.value)
  visible.value = false
}

watch(mapHost, (host, _, onCleanup) => {
  if (!host) return

  const initial = props.initial
  selection.value = initial
  mapState.value = 'loading'
  const instance = map(host, {
    attributionControl: false,
    zoomControl: false,
    scrollWheelZoom: false,
    worldCopyJump: true,
    maxZoom,
  }).setView(initial ? [initial.latitude, initial.longitude] : ufaCenter, initial ? 16 : 13)
  mapInstance = instance

  control.attribution({ prefix: false }).addTo(instance)
  control.zoom({ zoomInTitle: 'Приблизить', zoomOutTitle: 'Отдалить' }).addTo(instance)
  const stopWatchingProvider = watch(
    openStreetMap,
    (useOsm, _, onProviderCleanup) => {
      mapState.value = 'loading'
      const layer = tileLayer(
        useOsm ? 'https://tile.openstreetmap.org/{z}/{x}/{y}.png' : yandexTileUrl,
        {
          maxZoom,
          maxNativeZoom: useOsm ? 19 : 20,
          attribution: useOsm
            ? '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
            : '© Яндекс · <a href="https://yandex.ru/legal/maps_termsofuse" target="_blank" rel="noopener">Условия использования</a>',
          updateWhenIdle: true,
          updateWhenZooming: false,
        },
      )
      const events = {
        loading: () => {
          mapState.value = 'loading'
        },
        tileload: () => {
          mapState.value = 'ready'
        },
        load: () => {
          if (mapState.value === 'loading') mapState.value = 'unavailable'
        },
      }
      layer.on(events).addTo(instance)
      onProviderCleanup(() => {
        layer.off(events)
        layer.remove()
      })
    },
    { immediate: true },
  )

  if (initial) showPin(initial)
  instance.on('click', (event: LeafletMouseEvent) => {
    if (mapState.value === 'ready') selectPoint(event.latlng)
  })

  const observer = new ResizeObserver(() => instance.invalidateSize({ pan: false }))
  observer.observe(host)
  onCleanup(() => {
    stopWatchingProvider()
    observer.disconnect()
    instance.remove()
    mapInstance = undefined
    pin = undefined
  })
})
</script>

<template>
  <Dialog
    v-model:visible="visible"
    class="p-dialog"
    style="width: min(100%, 720px)"
    header="Выбор координат на карте"
    modal
    :draggable="false"
    :pt="{
      mask: { class: 'dialog-mask' },
      header: { class: 'dialog-header' },
      title: { class: 'dialog-title' },
      content: { class: 'dialog-content' },
      footer: { class: 'dialog-footer' },
      pcCloseButton: { root: { class: 'icon-button' } },
    }"
  >
    <p v-if="address" class="map-address">{{ address }}</p>
    <p id="place-map-hint" class="muted map-hint">
      Нажмите на карту или перетащите метку.
      <span class="sr-only"
        >Для выбора с клавиатуры переместите карту стрелками и нажмите «Выбрать центр».</span
      >
    </p>
    <div class="map-frame">
      <div
        ref="mapHost"
        class="map-view"
        role="region"
        aria-label="Карта для выбора координат"
        aria-describedby="place-map-hint"
        tabindex="0"
      />
      <Crosshair v-if="mapState === 'ready'" class="map-crosshair" :size="20" aria-hidden="true" />
      <div v-else class="map-status" role="status">
        {{
          mapState === 'unavailable'
            ? openStreetMap
              ? 'Карта недоступна. Координаты можно ввести вручную.'
              : 'Яндекс Карты недоступны. Можно включить OpenStreetMap.'
            : 'Загружаем карту…'
        }}
      </div>
      <button
        v-if="yandexTilesKey"
        type="button"
        class="button map-provider-switch"
        @click="toggleProvider"
      >
        <Layers :size="16" aria-hidden="true" />{{
          openStreetMap ? 'Включить Яндекс Карты' : 'Включить OpenStreetMap'
        }}
      </button>
      <a
        v-if="!openStreetMap"
        class="map-provider-logo"
        href="https://yandex.ru/maps/"
        target="_blank"
        rel="noopener"
      >
        <img :src="yandexLogo" alt="Яндекс Карты" width="88" height="48" />
      </a>
    </div>
    <div class="map-selection">
      <p class="numeric" role="status">
        {{ selection ? formatCoordinatesLabel(selection) : 'Метка не поставлена' }}
      </p>
      <button
        type="button"
        class="text-button"
        :disabled="mapState !== 'ready'"
        @click="useMapCenter"
      >
        <Crosshair :size="18" aria-hidden="true" />Выбрать центр
      </button>
    </div>

    <template #footer>
      <button type="button" class="button secondary" @click="visible = false">Отмена</button>
      <button type="button" class="button primary" :disabled="!selection" @click="applySelection">
        Подставить координаты
      </button>
    </template>
  </Dialog>
</template>

<style scoped>
.map-address {
  margin-bottom: var(--space-1);
  overflow-wrap: anywhere;
  font-weight: 600;
}
.map-hint {
  margin-bottom: var(--space-3);
}
.map-frame {
  position: relative;
  isolation: isolate;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-control);
}
.map-view {
  height: clamp(220px, 44svh, 380px);
  border-radius: inherit;
  background: var(--color-surface-subtle);
}
.map-view :deep(.leaflet-control-zoom a) {
  width: 44px;
  height: 44px;
  line-height: 44px;
}
.map-crosshair,
.map-status {
  position: absolute;
  z-index: 450;
  top: 50%;
  left: 50%;
  transform: translate(-50%, -50%);
  pointer-events: none;
}
.map-crosshair {
  color: var(--color-text-secondary);
  filter: drop-shadow(0 0 2px var(--color-surface));
}
.map-provider-logo {
  position: absolute;
  z-index: 500;
  bottom: 0;
  left: 0;
}
.map-provider-logo img {
  display: block;
}
.map-provider-switch {
  position: absolute;
  z-index: 500;
  top: 10px;
  right: 10px;
  max-width: calc(100% - 76px);
  min-height: 44px;
  padding: 8px 12px;
  border: 1px solid var(--color-border-strong);
  background: var(--color-surface);
  color: var(--color-text);
  font-size: 14px;
  line-height: 20px;
}
.map-provider-switch:hover {
  background: var(--color-surface-subtle);
}
.map-status {
  width: max-content;
  max-width: calc(100% - 32px);
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-control);
  background: var(--color-surface);
  color: var(--color-text-secondary);
  text-align: center;
}
.map-selection {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 0 var(--space-3);
  margin-top: var(--space-2);
}
</style>
