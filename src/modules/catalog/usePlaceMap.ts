import { computed, ref, watch, type Ref } from 'vue'
import {
  divIcon, latLngBounds, map, marker, point, tileLayer,
  type LatLngTuple, type Map as LeafletMap, type Marker,
} from 'leaflet'
import type { Place } from '@/shared/api'
import { recordDiagnostic } from '@/shared/api/diagnostics'
import 'leaflet/dist/leaflet.css'

export type MapProvider = 'yandex' | 'osm'
export type PlaceMapContext = {
  selectedId: number | null
  viewport?: { center: LatLngTuple; zoom: number }
}

const yandexKey = import.meta.env.VITE_YANDEX_TILES_API_KEY?.trim()
export const hasYandexTiles = Boolean(yandexKey)
const sources = {
  yandex: `https://tiles.api-maps.yandex.ru/v1/tiles/?x={x}&y={y}&z={z}&lang=ru_RU&l=map&projection=web_mercator&apikey=${encodeURIComponent(yandexKey ?? '')}`,
  osm: import.meta.env.VITE_OSM_TILE_URL?.trim() || 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
}
const preferenceKey = 'shawarma-client:map-provider'
const tileTimeoutMs = 6000
const minZoom = 2
const maxZoom = 19
const mapPadding = point(40, 40)
const pinMarkup = '<span class="place-pin__dot"></span>'
const pinIcon = divIcon({ className: 'place-pin', html: pinMarkup, iconSize: [44, 44], iconAnchor: [22, 40] })

function initialProvider(): MapProvider {
  if (!hasYandexTiles) return 'osm'
  try { return localStorage.getItem(preferenceKey) === 'osm' ? 'osm' : 'yandex' }
  catch { return 'yandex' }
}

export function usePlaceMap(
  host: Ref<HTMLDivElement | undefined>,
  places: () => Place[],
  selectedId: Ref<number | null>,
  savedViewport: PlaceMapContext['viewport'],
  selectMarker: (id: number) => void,
  saveContext: (context: PlaceMapContext) => void,
) {
  const provider = ref(initialProvider())
  const state = ref<'loading' | 'ready' | 'unavailable'>('loading')
  const fallback = ref(false)
  const retryCount = ref(0)
  const zoom = ref(savedViewport?.zoom ?? minZoom)
  const mappable = computed(() => places().flatMap(({ id, name, coordinates }) => {
    if (!coordinates || Math.abs(coordinates.latitude) > 85.051129) return []
    const position: LatLngTuple = [coordinates.latitude, coordinates.longitude]
    return [{ id, name, position }]
  }))
  const mappedIds = computed(() => new Set(mappable.value.map(place => place.id)))
  let instance: LeafletMap | undefined
  const pins = new Map<number, Marker>()
  let viewport = savedViewport

  function rememberView() {
    if (instance) {
      const { lat, lng } = instance.getCenter()
      zoom.value = instance.getZoom()
      viewport = { center: [lat, lng], zoom: zoom.value }
    }
    saveContext({ selectedId: selectedId.value, viewport })
  }

  function showAll() {
    const first = mappable.value[0]
    if (!instance || !first) return
    const bounds = latLngBounds(mappable.value.map(place => place.position))
    if (bounds.getSouthWest().equals(bounds.getNorthEast())) instance.setView(first.position, 15, { animate: false })
    else instance.fitBounds(bounds, { padding: mapPadding, maxZoom: 16, animate: false })
  }

  function revealMarker(id: number) {
    const pin = pins.get(id)
    if (pin) instance?.panInside(pin.getLatLng(), { padding: mapPadding, animate: false })
  }

  function changeZoom(step: number) {
    if (!instance) return
    const currentZoom = instance.getZoom()
    const nextZoom = Math.min(maxZoom, Math.max(minZoom, currentZoom + step))
    if (nextZoom === currentZoom) return

    const selected = selectedId.value === null ? undefined : pins.get(selectedId.value)?.getLatLng()
    if (selected && instance.getBounds().contains(selected)) {
      instance.setZoomAround(selected, nextZoom, { animate: false })
    } else {
      instance.setZoom(nextZoom, { animate: false })
    }
  }

  function selectProvider(value: MapProvider) {
    if (value === 'yandex' && !hasYandexTiles) return
    try { localStorage.setItem(preferenceKey, value) } catch { /* The preference still applies to this view. */ }
    fallback.value = false
    if (provider.value !== value) provider.value = value
    else if (state.value === 'unavailable') retryCount.value += 1
  }

  watch(host, (element, _, onCleanup) => {
    if (!element) return

    const activeMap = map(element, {
      attributionControl: false,
      zoomControl: false,
      trackResize: false,
      scrollWheelZoom: false,
      zoomAnimation: !window.matchMedia('(prefers-reduced-motion: reduce)').matches,
      bounceAtZoomLimits: false,
      minZoom,
      maxZoom,
    })
    instance = activeMap
    if (viewport) activeMap.setView(viewport.center, viewport.zoom, { animate: false })
    else showAll()
    activeMap.on('focus', () => activeMap.scrollWheelZoom.enable())
    activeMap.on('blur', () => activeMap.scrollWheelZoom.disable())

    const stopPins = watch(mappable, (points) => {
      for (const [id, pin] of pins) {
        if (mappedIds.value.has(id)) continue
        pin.remove()
        pins.delete(id)
      }
      for (const point of points) {
        let pin = pins.get(point.id)
        if (!pin) {
          pin = marker(point.position, { icon: pinIcon, keyboard: true, title: point.name, riseOnHover: true }).addTo(activeMap)
          pins.set(point.id, pin)
          pin.on('click', () => selectMarker(point.id))
          pin.getElement()?.addEventListener('keydown', (event) => {
            if (event.key !== 'Enter' && event.key !== ' ') return
            event.preventDefault()
            selectMarker(point.id)
          })
        }
        if (!pin.getLatLng().equals(point.position)) pin.setLatLng(point.position)
        const iconElement = pin.getElement()
        if (iconElement) {
          iconElement.title = point.name
          iconElement.setAttribute('aria-label', point.name)
          iconElement.setAttribute('aria-pressed', String(point.id === selectedId.value))
        }
      }
    }, { immediate: true })

    const stopSelection = watch(selectedId, (id) => {
      for (const [pinId, pin] of pins) {
        pin.getElement()?.setAttribute('aria-pressed', String(id === pinId))
        pin.setZIndexOffset(id === pinId ? 1000 : 0)
      }
    }, { immediate: true })

    const stopTiles = watch([provider, retryCount], ([source], _, onLayerCleanup) => {
      state.value = 'loading'
      const layer = tileLayer(sources[source], {
        maxZoom,
        updateWhenIdle: true,
        updateWhenZooming: false,
        referrerPolicy: 'strict-origin-when-cross-origin',
      })
      let settled = false
      const timeout = window.setTimeout(() => fail('timeout'), tileTimeoutMs)

      function fail(kind: 'timeout' | 'tiles') {
        if (settled) return
        settled = true
        window.clearTimeout(timeout)
        recordDiagnostic({ operation: `map-tiles-${source}`, kind, status: null, unknown: false })
        if (source === 'yandex') {
          fallback.value = true
          provider.value = 'osm'
        } else state.value = 'unavailable'
      }

      layer.on('tileload', () => {
        if (settled) return
        settled = true
        window.clearTimeout(timeout)
        state.value = 'ready'
      })
      layer.on('load', () => fail('tiles'))
      layer.addTo(activeMap)
      onLayerCleanup(() => {
        settled = true
        window.clearTimeout(timeout)
        // Leaflet detaches its map listeners when the layer fires "remove".
        layer.remove()
        layer.off()
      })
    }, { immediate: true })

    const observer = new ResizeObserver(() => activeMap.invalidateSize())
    observer.observe(element)
    activeMap.on('moveend', rememberView)
    rememberView()
    onCleanup(() => {
      activeMap.off('moveend', rememberView)
      observer.disconnect()
      stopTiles()
      stopPins()
      stopSelection()
      activeMap.remove()
      pins.clear()
      instance = undefined
    })
  }, { flush: 'post' })

  return {
    provider, state, fallback, mappedIds,
    canZoomIn: computed(() => zoom.value < maxZoom),
    canZoomOut: computed(() => zoom.value > minZoom),
    selectProvider, showAll, revealMarker, rememberView, changeZoom,
    retry: () => { retryCount.value += 1 },
  }
}
