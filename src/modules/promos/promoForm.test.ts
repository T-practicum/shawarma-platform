import { describe, expect, it } from 'vitest'
import { placePromoCodeSchema, type PlacePromoCode } from '../../shared/api/models'
import {
  buildPromoCreatePayload,
  createEmptyPromoDraft,
  formatPromoDiscount,
  formatPromoUsage,
  getPromoStatus,
  parseUfaDateTimeInput,
} from './promoForm'

const basePromo: PlacePromoCode = {
  promo_code_id: 1,
  code: 'SHAWARMA10',
  discount_type: 'PERCENT',
  discount_value: 10,
  user_id: null,
  starts_at: null,
  expires_at: null,
  max_uses: null,
  once_per_user: false,
  used_count: 0,
  created_at: '2026-11-11T05:00:00Z',
  disabled_at: null,
}

describe('promoForm helpers', () => {
  it('keeps the per-account restriction independent of the total limit', () => {
    const draft = createEmptyPromoDraft()
    expect(draft.once_per_user).toBe(false)
    const result = buildPromoCreatePayload({
      ...draft,
      code: 'STUDENT',
      usageMode: 'limited',
      max_uses: '100',
      once_per_user: true,
    })
    expect(result).toMatchObject({ ok: true, data: { once_per_user: true, max_uses: 100 } })
    const promo = placePromoCodeSchema.parse({ ...basePromo, once_per_user: true, max_uses: 100 })
    expect(formatPromoUsage(promo)).toBe('0 из 100 использований · Один раз на аккаунт')
  })

  it('exhausts a personal per-account promo on first use even without an overall limit', () => {
    const promo = { ...basePromo, user_id: 7, once_per_user: true, used_count: 1 }
    expect(getPromoStatus(promo)).toBe('EXHAUSTED')
    expect(getPromoStatus({ ...promo, max_uses: 100 })).toBe('EXHAUSTED')
    expect(getPromoStatus({ ...promo, used_count: 0 })).toBe('ACTIVE')
    expect(getPromoStatus({ ...promo, user_id: null })).toBe('ACTIVE')
    expect(getPromoStatus({ ...promo, once_per_user: false })).toBe('ACTIVE')
  })

  it('computes promo lifecycle status with inclusive starts_at and exclusive expires_at', () => {
    const start = Date.parse('2026-11-12T10:00:00Z')
    const end = Date.parse('2026-11-15T10:00:00Z')
    const scheduled: PlacePromoCode = {
      ...basePromo,
      starts_at: '2026-11-12T10:00:00Z',
      expires_at: '2026-11-15T10:00:00Z',
    }
    expect(getPromoStatus(scheduled, start - 1)).toBe('SCHEDULED')
    expect(getPromoStatus(scheduled, start)).toBe('ACTIVE')
    expect(getPromoStatus(scheduled, end)).toBe('EXPIRED')
    expect(getPromoStatus({ ...basePromo, max_uses: 3, used_count: 3 })).toBe('EXHAUSTED')
    expect(
      getPromoStatus({
        ...basePromo,
        max_uses: 3,
        used_count: 3,
        disabled_at: '2026-11-12T00:00:00Z',
      }),
    ).toBe('DISABLED')
  })

  it('converts Ufa (UTC+05:00) datetime-local input to UTC ISO strings and rejects invalid dates', () => {
    expect(parseUfaDateTimeInput('2026-12-05T15:30')).toBe('2026-12-05T10:30:00.000Z')
    expect(parseUfaDateTimeInput('2026-02-30T10:00')).toBeNull()
    expect(parseUfaDateTimeInput('')).toBeNull()
  })

  it('validates and normalizes promo code creation payloads', () => {
    const valid = buildPromoCreatePayload({
      ...createEmptyPromoDraft(),
      code: '  autumn_15 ',
      discount_type: 'FIXED',
      discount_value: '125,50',
      audienceMode: 'user',
      user_id: '42',
      usageMode: 'once',
      starts_at: '2026-12-05T10:00',
      expires_at: '2026-12-06T10:00',
    })
    expect(valid).toEqual({
      ok: true,
      data: {
        code: 'AUTUMN_15',
        discount_type: 'FIXED',
        discount_value: 125.5,
        user_id: 42,
        max_uses: 1,
        starts_at: '2026-12-05T05:00:00.000Z',
        expires_at: '2026-12-06T05:00:00.000Z',
      },
    })

    const badPercent = buildPromoCreatePayload({
      ...createEmptyPromoDraft(),
      code: 'BIG150',
      discount_type: 'PERCENT',
      discount_value: '101',
    })
    expect(badPercent.ok).toBe(false)
    if (!badPercent.ok) expect(badPercent.errors.discount_value).toBeDefined()

    const badDates = buildPromoCreatePayload({
      ...createEmptyPromoDraft(),
      code: 'SAME_TIME',
      starts_at: '2026-12-05T10:00',
      expires_at: '2026-12-05T10:00',
    })
    expect(badDates.ok).toBe(false)
    if (!badDates.ok) expect(badDates.errors.expires_at).toBeDefined()
  })

  it('formats percent and fixed discounts', () => {
    expect(formatPromoDiscount({ discount_type: 'PERCENT', discount_value: 15 })).toBe('−15%')
    expect(formatPromoDiscount({ discount_type: 'FIXED', discount_value: 100 })).toMatch(/−100.*₽/)
  })
})
