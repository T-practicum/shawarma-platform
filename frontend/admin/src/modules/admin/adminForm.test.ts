// @vitest-environment node
import { describe, expect, it } from 'vitest'
import {
  createEmptyAdminManagerDraft,
  createEmptyAdminPlaceDraft,
  validateAdminManagerDraft,
  validateAdminPlaceDraft,
} from './adminForm'

describe('adminForm validation', () => {
  it('validates a new place and rejects blank fields or invalid schedule', () => {
    const valid = validateAdminPlaceDraft({
      name: 'Шаурма у Парка',
      address: 'Уфа, ул. Ленина, 42',
      opening_time: '09:00',
      closing_time: '22:00',
    })
    expect(valid).toEqual({
      ok: true,
      data: {
        name: 'Шаурма у Парка',
        address: 'Уфа, ул. Ленина, 42',
        opening_time: '09:00',
        closing_time: '22:00',
      },
    })

    const empty = validateAdminPlaceDraft(createEmptyAdminPlaceDraft())
    expect(empty.ok).toBe(false)
    if (!empty.ok) {
      expect(empty.errors.name).toBeTruthy()
      expect(empty.errors.address).toBeTruthy()
    }

    const blankAndBadTime = validateAdminPlaceDraft({
      name: '   ',
      address: 'Уфа, ул. Ленина, 42',
      opening_time: '22:00',
      closing_time: '09:00',
    })
    expect(blankAndBadTime.ok).toBe(false)
    if (!blankAndBadTime.ok) {
      expect(blankAndBadTime.errors.name).toBeTruthy()
      expect(blankAndBadTime.errors.closing_time).toBeTruthy()
    }
  })

  it('validates a new manager without role and rejects missing place or blank username', () => {
    const valid = validateAdminManagerDraft({
      placeId: '2',
      username: 'manager_park',
      full_name: 'Иван Иванов',
      password: ' pass123 ',
    })
    expect(valid).toEqual({
      ok: true,
      placeId: 2,
      data: {
        username: 'manager_park',
        full_name: 'Иван Иванов',
        password: ' pass123 ',
      },
    })

    const missing = validateAdminManagerDraft(createEmptyAdminManagerDraft())
    expect(missing.ok).toBe(false)
    if (!missing.ok) {
      expect(missing.errors.placeId).toBeTruthy()
      expect(missing.errors.username).toBeTruthy()
      expect(missing.errors.full_name).toBeTruthy()
      expect(missing.errors.password).toBeTruthy()
    }

    const surrogate = validateAdminManagerDraft({
      placeId: '1',
      username: 'bad\uD800user',
      full_name: 'Имя',
      password: 'secret',
    })
    expect(surrogate.ok).toBe(false)
    if (!surrogate.ok) {
      expect(surrogate.errors.username).toBeTruthy()
    }
  })
})
