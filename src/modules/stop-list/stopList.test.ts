import { describe, expect, it } from 'vitest'
import type { MenuItem, MenuModifier } from '../../shared/api/models'
import { filterStopList } from './stopList'

const cheese: MenuModifier = { id: 1, name: 'Сыр', type: 'ADDON', price: 30, is_available: false }
const onion: MenuModifier = { id: 2, name: 'Лук', type: 'EXCLUSION', price: 0, is_available: true }
const regular: MenuItem = {
  id: 1,
  name: 'Шаурма классическая',
  place_id: 1,
  category: 'SHAWARMA',
  base_price: 270,
  cooking_time: 5,
  photo: null,
  is_archived: false,
  is_available: true,
  modifiers: [cheese, onion],
}
const stopped: MenuItem = {
  ...regular,
  id: 2,
  name: 'Картофель фри',
  category: 'SNACKS',
  is_available: false,
  modifiers: [
    { ...cheese, id: 3, name: 'Сырный соус', is_available: true },
    { ...cheese, id: 4, name: 'Кетчуп' },
  ],
}
const tea: MenuItem = { ...regular, id: 3, category: 'DRINKS', name: 'Чёрный чай', modifiers: [] }
const items = [regular, stopped, tea]

describe('filterStopList', () => {
  it('counts independent flags, excluding archived dishes and their modifiers', () => {
    const archived = { ...stopped, id: 4, is_archived: true }
    expect(filterStopList([...items, archived], ' ', false)).toEqual({
      visible: items,
      unavailableCount: 3,
    })
  })

  it('shows stopped modifiers with their available parent, and every option on a stopped dish', () => {
    expect(filterStopList(items, '', true).visible).toEqual([
      { ...regular, modifiers: [cheese] },
      stopped,
    ])
    expect(regular.modifiers).toEqual([cheese, onion])
  })

  it('keeps only matching options with their parent and preserves the global count', () => {
    expect(filterStopList(items, '  СыР  ', true)).toEqual({
      visible: [
        { ...regular, modifiers: [cheese] },
        { ...stopped, modifiers: [stopped.modifiers[0]] },
      ],
      unavailableCount: 3,
    })
  })

  it('applies availability before search even when the dish name matches', () => {
    expect(filterStopList(items, 'Шаурма', true).visible).toEqual([
      { ...regular, modifiers: [cheese] },
    ])
    expect(filterStopList(items, 'лук', true).visible).toEqual([])
    expect(filterStopList(items, 'лук', false).visible).toEqual([
      { ...regular, modifiers: [onion] },
    ])
    expect(filterStopList(items, 'черный', false).visible).toEqual([tea])
    expect(filterStopList(items, 'чай', true).visible).toEqual([])
  })

  it('includes stopped dishes without options and handles empty data', () => {
    const drink = { ...tea, is_available: false }
    expect(filterStopList([drink], '', true)).toEqual({ visible: [drink], unavailableCount: 1 })
    expect(filterStopList([], '', true)).toEqual({ visible: [], unavailableCount: 0 })
  })
})
