import { createPinia, disposePinia, setActivePinia, type Pinia } from 'pinia'
import { createApp, defineComponent, type App } from 'vue'
import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../shared/api/errors'
import { tokenFixture } from '../../shared/api/fixtures.test-support'
import { createEmployee, getEmployees, updateEmployee } from '../../shared/api/operations'
import type { Employee } from '../../shared/api/models'
import { useSessionStore } from '../auth/session'
import { useEmployeeActions } from './useEmployeeActions'
import { employeeCommandStorageKey, useEmployeeCommandState } from './commandState'
import { employeeQueryKey } from './useEmployees'

vi.mock('../../shared/api/operations', () => ({
  createEmployee: vi.fn(),
  getEmployees: vi.fn(),
  updateEmployee: vi.fn(),
  getCurrentEmployee: vi.fn(),
}))
const manager: Employee = {
  id: 1,
  place_id: 1,
  username: 'manager',
  full_name: 'Менеджер',
  role: 'MANAGER',
  is_active: true,
  created_at: '2026-11-11T10:00:00Z',
}
const employee: Employee = {
  ...manager,
  id: 2,
  username: 'cook2',
  full_name: 'Повар',
  role: 'COOK',
}
const unknown = () => new ApiError('Connection lost', { kind: 'network', outcomeUnknown: true })
let actions: ReturnType<typeof useEmployeeActions>
let cache: QueryClient
let app: App
let pinia: Pinia

beforeEach(() => {
  sessionStorage.clear()
  pinia = createPinia()
  setActivePinia(pinia)
  const session = useSessionStore()
  session.establish(
    tokenFixture({ sub: manager.username, full_name: manager.full_name, role: 'MANAGER' }),
  )
  session.profile = manager
  session.profileCheckedAt = Date.now()
  cache = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  })
  app = createApp(
    defineComponent({
      setup() {
        actions = useEmployeeActions()
        return () => null
      },
    }),
  )
  app.use(pinia)
  app.use(VueQueryPlugin, { queryClient: cache })
  app.mount(document.createElement('div'))
  vi.mocked(getEmployees).mockReset().mockResolvedValue([manager, employee])
  vi.mocked(createEmployee).mockReset()
  vi.mocked(updateEmployee).mockReset()
})
afterEach(() => {
  app.unmount()
  cache.clear()
  disposePinia(pinia)
  sessionStorage.clear()
})

describe('employee command recovery', () => {
  it('reads a lost create response without sending another POST or persisting the password', async () => {
    const created = { ...employee, username: 'new_cook' }
    vi.mocked(getEmployees)
      .mockResolvedValueOnce([manager])
      .mockResolvedValueOnce([manager, created])
    vi.mocked(createEmployee).mockImplementation(async () => {
      const marker = sessionStorage.getItem(employeeCommandStorageKey)
      expect(marker).toContain('new_cook')
      expect(marker).not.toContain('do-not-store')
      expect(marker).not.toContain('password')
      throw unknown()
    })
    await actions.create({
      username: 'new_cook',
      full_name: employee.full_name,
      role: 'COOK',
      password: 'do-not-store',
    })
    expect(createEmployee).toHaveBeenCalledOnce()
    expect(getEmployees).toHaveBeenCalledTimes(2)
    expect(actions.state.pending[0]?.kind).toBe('create')
    expect(actions.state.verified['create:new_cook']?.employeeId).toBe(2)
    expect(actions.state.message).toContain(
      'результат предыдущей попытки создания и пароль не подтверждены',
    )
  })

  it('blocks an unchanged automatic retry while an absent create result is uncertain', async () => {
    vi.mocked(getEmployees).mockResolvedValue([manager])
    vi.mocked(createEmployee).mockRejectedValue(unknown())
    const body = {
      username: 'new_cook',
      full_name: 'Новый повар',
      role: 'COOK' as const,
      password: 'secret',
    }
    await actions.create(body)
    await actions.create(body)
    await actions.create({ ...body, username: 'renamed_cook' })
    expect(createEmployee).toHaveBeenCalledOnce()
    const command = actions.state.pending[0]!
    actions.acknowledge(command)
    vi.mocked(createEmployee).mockResolvedValue({ ...employee, username: body.username })
    await actions.create(body)
    expect(createEmployee).toHaveBeenCalledTimes(2)
    expect(actions.state.pending).toEqual([])
  })

  it('does not overwrite fields changed by another manager', async () => {
    vi.mocked(getEmployees).mockResolvedValue([
      manager,
      { ...employee, full_name: 'Чужое изменение' },
    ])
    await actions.update(employee, { full_name: 'Моё изменение' })
    expect(updateEmployee).not.toHaveBeenCalled()
    expect(actions.state.failure).toContain('Другой менеджер изменил имя')
    expect(actions.state.pending).toEqual([])
  })

  it('reconciles a lost disable using the resulting false value', async () => {
    vi.mocked(getEmployees)
      .mockResolvedValueOnce([manager, employee])
      .mockResolvedValueOnce([manager, { ...employee, is_active: false }])
    vi.mocked(updateEmployee).mockRejectedValue(unknown())
    await actions.update(employee, { is_active: false })
    expect(updateEmployee).toHaveBeenCalledExactlyOnceWith(1, 2, { is_active: false })
    expect(actions.state.pending).toEqual([])
    expect(actions.state.message).toContain('Состояние сотрудника обновлено и проверено')
  })

  it('never treats reading a profile as confirmation of a password change', async () => {
    vi.mocked(updateEmployee).mockRejectedValue(unknown())
    await actions.update(employee, { password: 'secret-password' })
    expect(actions.state.pending[0]?.kind).toBe('password')
    expect(actions.state.message).toContain('Проверить сохранение пароля через список нельзя')
    expect(sessionStorage.getItem(employeeCommandStorageKey)).not.toContain('secret-password')
    await actions.update(employee, { full_name: 'Другое имя' })
    expect(updateEmployee).toHaveBeenCalledOnce()
    actions.acknowledge(actions.state.pending[0]!)
    await actions.update(employee, { full_name: 'Другое имя' })
    expect(updateEmployee).toHaveBeenCalledOnce()
    vi.mocked(updateEmployee).mockResolvedValue(employee)
    await actions.update(employee, { password: 'another-password' })
    expect(updateEmployee).toHaveBeenCalledTimes(2)
    expect(actions.state.pending).toEqual([])
  })

  it('keeps the original uncertainty if an explicitly retried password is rejected', async () => {
    vi.mocked(updateEmployee).mockRejectedValueOnce(unknown())
    await actions.update(employee, { password: 'secret-password' })
    actions.acknowledge(actions.state.pending[0]!)
    vi.mocked(updateEmployee).mockRejectedValueOnce(
      new ApiError('Bad input', { kind: 'http', status: 400, code: 'VALIDATION_ERROR' }),
    )
    await actions.update(employee, { password: 'retry-password' })
    expect(actions.state.pending[0]?.kind).toBe('password')
    expect(actions.state.retryAllowed).toBeNull()
  })

  it('drops late mutation results after logout', async () => {
    let resolve: (employee: Employee) => void = () => undefined
    vi.mocked(updateEmployee).mockImplementation(
      () =>
        new Promise<Employee>((done) => {
          resolve = done
        }),
    )
    const session = useSessionStore()
    const key = employeeQueryKey(session)
    const pending = actions.update(employee, { full_name: 'Новое имя' })
    await vi.waitFor(() => expect(updateEmployee).toHaveBeenCalledOnce())
    session.logout()
    resolve({ ...employee, full_name: 'Новое имя' })
    await pending
    expect(cache.getQueryData<Employee[]>(key)?.find((item) => item.id === 2)?.full_name).toBe(
      'Повар',
    )
    expect(actions.state.pending).toEqual([])
    expect(actions.state.message).toBe('')
  })

  it('restores only safe pending metadata for the same session', () => {
    actions.state.remember({
      key: 'employee:2',
      kind: 'password',
      employeeId: 2,
      username: employee.username,
      desired: {},
    })
    const other = createPinia()
    setActivePinia(other)
    const restoredSession = useSessionStore()
    restoredSession.restore()
    restoredSession.profile = manager
    const restored = useEmployeeCommandState()
    expect(restored.pending[0]?.kind).toBe('password')
    expect(restored.retryAllowed).toBeNull()
    disposePinia(other)
    setActivePinia(pinia)
  })
})
