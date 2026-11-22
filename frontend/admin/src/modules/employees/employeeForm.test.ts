import { describe, expect, it } from 'vitest'
import type { Employee } from '../../shared/api/models'
import {
  buildEmployeePatch,
  conflictingEmployeeFields,
  matchesEmployeeChange,
  publicEmployeeChange,
} from './employeeForm'

const employee: Employee = {
  id: 2,
  place_id: 1,
  username: 'cook2',
  full_name: 'Иван',
  role: 'COOK',
  is_active: true,
  created_at: '2026-11-11T10:00:00Z',
}

describe('employee partial edits', () => {
  it('sends only edited fields and keeps explicit false for disabling', () => {
    expect(buildEmployeePatch(employee, { full_name: 'Иван Петров', role: 'COOK' })).toEqual({
      full_name: 'Иван Петров',
    })
    expect(buildEmployeePatch(employee, employee)).toEqual({})
    expect(publicEmployeeChange({ is_active: false, password: 'secret' })).toEqual({
      is_active: false,
    })
  })
  it('checks conflicts only for fields that would be written', () => {
    const latest = { ...employee, full_name: 'Новое имя', is_active: false }
    expect(conflictingEmployeeFields(employee, latest, { role: 'MANAGER' })).toEqual([])
    expect(
      conflictingEmployeeFields(employee, latest, { full_name: 'Моё имя', is_active: true }),
    ).toEqual(['имя', 'активность'])
  })
  it('does not mistake an active record for a confirmed disable', () => {
    expect(matchesEmployeeChange(employee, { is_active: false })).toBe(false)
    expect(matchesEmployeeChange({ ...employee, is_active: false }, { is_active: false })).toBe(
      true,
    )
  })
})
