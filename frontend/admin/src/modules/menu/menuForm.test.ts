import { describe, expect, it } from 'vitest'
import {
  buildMenuItemPatch,
  conflictingMenuItemFields,
  parseCookingTimeInput,
  parsePriceInput,
  unicodeLength,
} from './menuForm'
import type { MenuItem } from '../../shared/api/models'

const baseItem: MenuItem = {
  id: 1,
  place_id: 1,
  photo: null,
  name: 'Шаурма классическая',
  description: 'Курица и соус',
  base_price: 270,
  category: 'SHAWARMA',
  is_available: true,
  is_archived: false,
  cooking_time: 5,
  modifiers: [],
}

describe('menuForm helpers', () => {
  it('parses prices with comma or dot and rejects non-zero third decimal', () => {
    expect(parsePriceInput('270', { min: 1, subject: 'dish' })).toEqual({
      ok: true,
      value: 270,
      normalized: '270',
    })
    expect(parsePriceInput('149,500', { min: 1, subject: 'dish' })).toEqual({
      ok: true,
      value: 149.5,
      normalized: '149,50',
    })
    expect(parsePriceInput(' 1 250.25 ', { min: 1, subject: 'dish' })).toEqual({
      ok: true,
      value: 1250.25,
      normalized: '1250,25',
    })
    expect(parsePriceInput('149,501', { min: 1, subject: 'dish' }).ok).toBe(false)
    expect(parsePriceInput('0.99', { min: 1, subject: 'dish' }).ok).toBe(false)
    expect(parsePriceInput('0', { min: 0, subject: 'addon' })).toEqual({
      ok: true,
      value: 0,
      normalized: '0',
    })
  })

  it('validates integer cooking time in contract bounds', () => {
    expect(parseCookingTimeInput('5')).toEqual({ ok: true, value: 5 })
    expect(parseCookingTimeInput('0').ok).toBe(false)
    expect(parseCookingTimeInput('4.5').ok).toBe(false)
    expect(parseCookingTimeInput('abc').ok).toBe(false)
  })

  it('counts Unicode code points rather than UTF-16 units', () => {
    expect(unicodeLength('Шаурма 🌯')).toBe(8)
  })

  it('builds minimal patches and detects remote conflicts', () => {
    const patch = buildMenuItemPatch(baseItem, {
      name: 'Шаурма классическая',
      description: '   ',
      base_price: 290,
      category: 'SHAWARMA',
      cooking_time: 5,
    })
    expect(patch).toEqual({ description: null, base_price: 290 })

    const updatedRemote: MenuItem = { ...baseItem, base_price: 300 }
    expect(conflictingMenuItemFields(baseItem, updatedRemote, patch)).toEqual(['цену'])
  })
})
