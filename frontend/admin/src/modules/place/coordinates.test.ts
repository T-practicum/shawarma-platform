// @vitest-environment node
import { describe, expect, it } from 'vitest'
import {
  coordinatesEqual,
  coordinatesToDraft,
  formatCoordinatesLabel,
  parseCoordinatesDraft,
} from './coordinates'

describe('place coordinates helpers', () => {
  it('parses valid coordinates including comma decimals and rejects >6 decimal places or out-of-range', () => {
    expect(parseCoordinatesDraft({ latitude: ' 54,735147 ', longitude: '55.9587270' })).toEqual({
      ok: true,
      value: { latitude: 54.735147, longitude: 55.958727 },
    })
    expect(parseCoordinatesDraft({ latitude: '-90', longitude: '180' })).toEqual({
      ok: true,
      value: { latitude: -90, longitude: 180 },
    })
    expect(parseCoordinatesDraft({ latitude: '', longitude: '' })).toEqual({
      ok: true,
      value: null,
    })

    const oneSide = parseCoordinatesDraft({ latitude: '54.7', longitude: '' })
    expect(oneSide.ok).toBe(false)
    if (!oneSide.ok) expect(oneSide.errors.longitude).toBeTruthy()

    const tooPrecise = parseCoordinatesDraft({ latitude: '54.1234567', longitude: '55.0' })
    expect(tooPrecise.ok).toBe(false)
    if (!tooPrecise.ok) expect(tooPrecise.errors.latitude).toBeTruthy()

    const outOfRange = parseCoordinatesDraft({ latitude: '90.000001', longitude: '-180.000001' })
    expect(outOfRange.ok).toBe(false)
    if (!outOfRange.ok) {
      expect(outOfRange.errors.latitude).toBeTruthy()
      expect(outOfRange.errors.longitude).toBeTruthy()
    }
  })

  it('compares and formats coordinates consistently', () => {
    expect(coordinatesEqual(null, null)).toBe(true)
    expect(coordinatesEqual(null, { latitude: 0, longitude: 0 })).toBe(false)
    expect(
      coordinatesEqual(
        { latitude: 54.735147, longitude: 55.958727 },
        { latitude: 54.735147, longitude: 55.958727 },
      ),
    ).toBe(true)
    expect(coordinatesToDraft(null)).toEqual({ latitude: '', longitude: '' })
    expect(coordinatesToDraft({ latitude: 54.7, longitude: 55.95 })).toEqual({
      latitude: '54.700000',
      longitude: '55.950000',
    })
    expect(formatCoordinatesLabel(null)).toBe('Координаты не указаны')
    expect(formatCoordinatesLabel({ latitude: 54.735147, longitude: 55.958727 })).toBe(
      '54.735147, 55.958727',
    )
  })
})
