import type { Employee, EmployeeUpdate } from '../../shared/api/models'

export type EmployeeDraft = Pick<Employee, 'full_name' | 'role'>
export type PublicEmployeeChange = {
  full_name?: string | undefined
  role?: Employee['role'] | undefined
  is_active?: boolean | undefined
}

export function buildEmployeePatch(baseline: Employee, draft: EmployeeDraft): EmployeeUpdate {
  return {
    ...(draft.full_name !== baseline.full_name ? { full_name: draft.full_name } : {}),
    ...(draft.role !== baseline.role ? { role: draft.role } : {}),
  }
}

export function conflictingEmployeeFields(
  baseline: Employee,
  current: Employee,
  changes: PublicEmployeeChange,
): string[] {
  const labels = { full_name: 'имя', role: 'роль', is_active: 'активность' }
  return (Object.keys(changes) as (keyof PublicEmployeeChange)[])
    .filter((key) => changes[key] !== undefined)
    .filter((key) => baseline[key] !== current[key])
    .map((key) => labels[key])
}

export function matchesEmployeeChange(employee: Employee, changes: PublicEmployeeChange): boolean {
  return (Object.keys(changes) as (keyof PublicEmployeeChange)[]).every(
    (key) => changes[key] === undefined || employee[key] === changes[key],
  )
}

/** A persisted marker must never include password or arbitrary request properties. */
export function publicEmployeeChange(body: EmployeeUpdate): PublicEmployeeChange {
  return {
    ...(body.full_name !== undefined ? { full_name: body.full_name } : {}),
    ...(body.role !== undefined ? { role: body.role } : {}),
    ...(body.is_active !== undefined ? { is_active: body.is_active } : {}),
  }
}
