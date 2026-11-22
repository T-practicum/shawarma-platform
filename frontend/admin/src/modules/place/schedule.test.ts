import { describe, expect, it } from 'vitest'
import { scheduleConflict, scheduleErrors, schedulePatch } from './schedule'

const original = { opening_time: '10:00', closing_time: '22:00' }

describe('editing a daily schedule', () => {
  it('sends only changed hours so an unrelated concurrent edit is preserved', () => {
    const patch = schedulePatch(original, { ...original, closing_time: '23:00' })
    expect(patch).toEqual({ closing_time: '23:00' })
    expect(scheduleConflict(original, { ...original, opening_time: '09:00' }, patch)).toBe(false)
    expect(scheduleConflict(original, { ...original, closing_time: '21:00' }, patch)).toBe(true)
  })

  it.each([
    ['22:00', '10:00'],
    ['10:00', '10:00'],
    ['24:00', '23:00'],
    ['9:00', '22:00'],
    ['10:00:00', '22:00'],
    ['', '22:00'],
  ])('rejects unsupported daily interval %s–%s', (opening_time, closing_time) => {
    expect(Object.keys(scheduleErrors({ opening_time, closing_time })).length).toBeGreaterThan(0)
  })

  it('validates the resulting pair after a partial update', () => {
    expect(scheduleErrors({ ...original, opening_time: '23:00' }).closing_time).toBeTruthy()
    expect(scheduleErrors({ opening_time: '00:00', closing_time: '23:59' })).toEqual({})
  })
})
