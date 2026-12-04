import { placeCoordinatesValueSchema, type PlaceCoordinates } from '../../shared/api/models'

export interface CoordinatesDraft {
  latitude: string
  longitude: string
}

export function formatCoordinate(value: number): string {
  return value.toFixed(6)
}

export function coordinatesToDraft(coordinates: PlaceCoordinates): CoordinatesDraft {
  if (!coordinates) return { latitude: '', longitude: '' }
  return {
    latitude: formatCoordinate(coordinates.latitude),
    longitude: formatCoordinate(coordinates.longitude),
  }
}

export function formatCoordinatesLabel(coordinates: PlaceCoordinates): string {
  if (!coordinates) return 'Координаты не указаны'
  return `${formatCoordinate(coordinates.latitude)}, ${formatCoordinate(coordinates.longitude)}`
}

export function coordinatesEqual(a: PlaceCoordinates, b: PlaceCoordinates): boolean {
  if (a === null && b === null) return true
  if (a === null || b === null) return false
  return (
    Math.round(a.latitude * 1_000_000) === Math.round(b.latitude * 1_000_000) &&
    Math.round(a.longitude * 1_000_000) === Math.round(b.longitude * 1_000_000)
  )
}

function parseCoordinateAxis(
  raw: string,
  axis: 'latitude' | 'longitude',
): { ok: true; value: number } | { ok: false; error: string } {
  const normalized = raw.trim().replace(',', '.')
  if (!/^[+-]?(?:\d+\.?\d*|\.\d+)$/.test(normalized)) {
    return {
      ok: false,
      error: axis === 'latitude' ? 'Введите широту числом.' : 'Введите долготу числом.',
    }
  }
  const fraction = (normalized.split('.')[1] ?? '').replace(/0+$/, '')
  if (fraction.length > 6) {
    return { ok: false, error: 'Укажите не более 6 знаков после запятой.' }
  }
  const parsed = Number(normalized)
  const limit = axis === 'latitude' ? 90 : 180
  if (!Number.isFinite(parsed) || parsed < -limit || parsed > limit) {
    return {
      ok: false,
      error:
        axis === 'latitude'
          ? 'Широта должна быть от −90 до 90.'
          : 'Долгота должна быть от −180 до 180.',
    }
  }
  const rounded = Math.round(parsed * 1_000_000) / 1_000_000
  return { ok: true, value: Object.is(rounded, -0) ? 0 : rounded }
}

export function parseCoordinatesDraft(
  draft: CoordinatesDraft,
):
  | { ok: true; value: PlaceCoordinates }
  | { ok: false; errors: Partial<Record<keyof CoordinatesDraft, string>> } {
  const latRaw = draft.latitude.trim()
  const lonRaw = draft.longitude.trim()
  if (!latRaw && !lonRaw) {
    return { ok: true, value: null }
  }
  const errors: Partial<Record<keyof CoordinatesDraft, string>> = {}
  const latParsed = latRaw ? parseCoordinateAxis(latRaw, 'latitude') : null
  const lonParsed = lonRaw ? parseCoordinateAxis(lonRaw, 'longitude') : null
  if (!latRaw) errors.latitude = 'Укажите широту или очистите оба поля.'
  else if (latParsed && !latParsed.ok) errors.latitude = latParsed.error
  if (!lonRaw) errors.longitude = 'Укажите долготу или очистите оба поля.'
  else if (lonParsed && !lonParsed.ok) errors.longitude = lonParsed.error
  if (Object.keys(errors).length || !latParsed?.ok || !lonParsed?.ok) {
    return { ok: false, errors }
  }
  const candidate = { latitude: latParsed.value, longitude: lonParsed.value }
  const checked = placeCoordinatesValueSchema.safeParse(candidate)
  if (!checked.success) {
    return {
      ok: false,
      errors: {
        latitude: checked.error.issues[0]?.message ?? 'Проверьте координаты точки.',
      },
    }
  }
  return { ok: true, value: checked.data }
}
