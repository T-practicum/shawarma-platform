import { useQueryClient } from '@tanstack/vue-query'
import { useSessionStore } from '../auth/session'
import { createEmployee, getEmployees, updateEmployee } from '../../shared/api/operations'
import { ApiError, errorMessage } from '../../shared/api/errors'
import type { Employee, EmployeeCreate, EmployeeUpdate } from '../../shared/api/models'
import { useEmployeeCommandState, type PendingEmployeeCommand } from './commandState'
import {
  conflictingEmployeeFields,
  matchesEmployeeChange,
  publicEmployeeChange,
} from './employeeForm'
import { employeeQueryKey } from './useEmployees'

export function useEmployeeActions() {
  const session = useSessionStore()
  const cache = useQueryClient()
  const state = useEmployeeCommandState()
  const capture = () => ({
    generation: session.generation,
    access: session.accessGeneration,
    placeId: session.employee!.place_id,
    key: employeeQueryKey(session),
  })
  const current = (scope: ReturnType<typeof capture>) =>
    session.canManage &&
    scope.generation === session.generation &&
    scope.access === session.accessGeneration

  async function read(scope: ReturnType<typeof capture>) {
    const employees = await getEmployees(scope.placeId)
    if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
    // A slower focus/poll GET must not overwrite this explicit verification.
    await cache.cancelQueries({ queryKey: scope.key })
    if (!current(scope)) throw new ApiError('Session changed', { kind: 'session-changed' })
    cache.setQueryData(scope.key, employees)
    return employees
  }
  function apply(scope: ReturnType<typeof capture>, employee: Employee) {
    const previous = cache.getQueryState<Employee[]>(scope.key)
    cache.setQueryData<Employee[]>(
      scope.key,
      (items) =>
        [...(items ?? []).filter((item) => item.id !== employee.id), employee].sort(
          (a, b) => a.id - b.id,
        ),
      { updatedAt: previous?.dataUpdatedAt ?? 0 },
    )
    void cache.invalidateQueries({ queryKey: scope.key })
  }
  function begin(key: string, kind: PendingEmployeeCommand['kind']) {
    if (!session.canManage || state.busyKey || state.checkingKey || !navigator.onLine) return false
    const pending = state.pending.find((item) => item.key === key)
    if (pending && (state.retryAllowed !== key || pending.kind !== kind)) return false
    state.busyKey = key
    state.message = ''
    state.failure = ''
    state.failureCode = null
    return true
  }

  async function verify(command: PendingEmployeeCommand) {
    if (!session.canManage || state.checkingKey) return
    const scope = capture()
    state.checkingKey = command.key
    state.failure = ''
    try {
      const employees = await read(scope)
      if (!state.pending.some((item) => item.key === command.key)) return
      const employee =
        command.kind === 'create'
          ? employees.find((item) => item.username === command.username)
          : employees.find((item) => item.id === command.employeeId)
      state.verified[command.key] = { at: Date.now(), employeeId: employee?.id ?? null }
      if (
        command.kind === 'update' &&
        employee &&
        matchesEmployeeChange(employee, command.desired)
      ) {
        state.clear(command.key)
        state.message = 'Состояние сотрудника обновлено и проверено.'
      } else if (command.kind === 'password') {
        state.message =
          'Профиль обновлён. Проверить сохранение пароля через список нельзя. При необходимости задайте пароль ещё раз отдельным действием.'
      } else if (command.kind === 'create' && employee) {
        state.message =
          'Сотрудник с этим логином найден. Проверьте его карточку; результат предыдущей попытки создания и пароль не подтверждены.'
      } else {
        state.message =
          'Получены актуальные данные. Они не подтверждают результат предыдущей команды. Автоматического повтора не будет.'
      }
    } catch (error) {
      if (current(scope)) state.failure = errorMessage(error, 'employee')
    } finally {
      if (current(scope)) state.checkingKey = null
    }
  }

  async function failure(
    error: unknown,
    command: PendingEmployeeCommand,
    scope: ReturnType<typeof capture>,
    sent: boolean,
    previous?: PendingEmployeeCommand,
  ) {
    if (!current(scope)) return
    if (sent && error instanceof ApiError && error.outcomeUnknown) {
      state.failure = errorMessage(error, command.kind === 'password' ? 'password' : 'employee')
      await verify(command)
    } else {
      if (sent) {
        if (previous) state.remember(previous)
        else state.clear(command.key)
      }
      state.failure = errorMessage(error, 'employee')
      state.failureCode = error instanceof ApiError ? error.code : null
    }
  }

  async function create(body: EmployeeCreate): Promise<Employee | null> {
    const command = state.createMarker(body.username, {
      full_name: body.full_name,
      role: body.role,
      is_active: true,
    })
    const previous = state.pending.find((item) => item.key === command.key)
    if (
      state.pending.some((item) => item.kind === 'create' && item.key !== command.key) ||
      !begin(command.key, 'create')
    )
      return null
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      await read(scope)
      if (!current(scope)) return null
      state.remember(command)
      sent = true
      const employee = await createEmployee(scope.placeId, body)
      if (!current(scope)) return null
      state.clear(command.key)
      apply(scope, employee)
      state.message = 'Сотрудник добавлен.'
      return employee
    } catch (error) {
      await failure(error, command, scope, sent, previous)
      return null
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  async function update(baseline: Employee, body: EmployeeUpdate): Promise<Employee | null> {
    const kind = body.password !== undefined ? 'password' : 'update'
    const command: PendingEmployeeCommand = {
      key: `employee:${baseline.id}`,
      kind,
      employeeId: baseline.id,
      username: baseline.username,
      desired: publicEmployeeChange(body),
    }
    const previous = state.pending.find((item) => item.key === command.key)
    if (!begin(command.key, kind)) return null
    const scope = capture()
    let sent = false
    try {
      await cache.cancelQueries({ queryKey: scope.key })
      const latest = (await read(scope)).find((employee) => employee.id === baseline.id)
      if (!latest)
        throw new ApiError('Сотрудник больше не найден в списке.', { kind: 'validation' })
      const conflicts = conflictingEmployeeFields(baseline, latest, command.desired)
      if (conflicts.length)
        throw new ApiError(
          `Другой менеджер изменил ${conflicts.join(', ')}. Сверьте актуальные данные ниже; введённые поля сохранены.`,
          { kind: 'validation' },
        )
      if (!current(scope)) return null
      state.remember(command)
      sent = true
      const employee = await updateEmployee(scope.placeId, baseline.id, body)
      if (!current(scope)) return null
      state.clear(command.key)
      apply(scope, employee)
      state.message =
        kind === 'password'
          ? employee.id === session.employee?.employee_id
            ? 'Новый пароль сохранён. Refresh-сессии отозваны — после истечения текущего токена потребуется новый вход.'
            : 'Новый пароль сохранён. Refresh-сессии сотрудника отозваны; ранее выданный доступ действует до истечения токена.'
          : body.is_active === false
            ? 'Сотрудник отключён. Refresh-сессии отозваны, новые входы запрещены; ранее выданный доступ действует до истечения токена.'
            : body.is_active === true
              ? 'Сотрудник снова активен.'
              : 'Данные сотрудника сохранены.'
      if (employee.id === session.employee?.employee_id)
        void session.refreshProfile().catch(() => undefined)
      return employee
    } catch (error) {
      await failure(error, command, scope, sent, previous)
      return null
    } finally {
      if (current(scope)) state.busyKey = null
    }
  }

  function acknowledge(command: PendingEmployeeCommand) {
    const checked = state.verified[command.key]
    if (!checked || Date.now() - checked.at > 30_000 || !navigator.onLine || state.busyKey) return
    if ((command.kind === 'create' && checked.employeeId === null) || command.kind === 'password') {
      state.retryAllowed = command.key
      state.failure = ''
      state.message =
        command.kind === 'password'
          ? 'Введите новый пароль и сохраните его отдельным действием.'
          : 'Для новой попытки введите пароль. Логин остаётся тем же.'
    } else {
      state.clear(command.key)
      state.failure = ''
      state.message = 'Состояние просмотрено. Следующее изменение выполните отдельно.'
    }
  }

  return { state, create, update, verify, acknowledge }
}
