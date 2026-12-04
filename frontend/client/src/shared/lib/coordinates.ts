import type { PlaceCoordinates } from '../api/schemas'

export function formatCoordinates(coordinates: PlaceCoordinates): string | null {
  if (!coordinates) return null
  const { latitude, longitude } = coordinates
  if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) return null
  return `${latitude.toFixed(6)}, ${longitude.toFixed(6)}`
}

export function placeMapUrl(coordinates: PlaceCoordinates): string | null {
  if (!coordinates) return null
  const { latitude, longitude } = coordinates
  if (
    !Number.isFinite(latitude) ||
    !Number.isFinite(longitude) ||
    latitude < -90 ||
    latitude > 90 ||
    longitude < -180 ||
    longitude > 180
  ) {
    return null
  }
  return `https://yandex.ru/maps/?pt=${longitude.toFixed(6)},${latitude.toFixed(6)}&z=16&l=map`
}
