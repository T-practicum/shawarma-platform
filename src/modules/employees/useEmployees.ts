import { computed } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useSessionStore } from '../auth/session'
import { getEmployees } from '../../shared/api/operations'
import { createPollingInterval } from '../../app/query'
import { useEmployeeCommandState } from './commandState'

export function employeeQueryKey(session: ReturnType<typeof useSessionStore>) {
  return [
    'session',
    session.generation,
    'management',
    session.accessGeneration,
    session.employee?.place_id,
    'employees',
  ] as const
}

export function useEmployees() {
  const session = useSessionStore()
  const commands = useEmployeeCommandState()
  return useQuery({
    queryKey: computed(() => employeeQueryKey(session)),
    enabled: computed(() => session.canManage && !commands.busyKey && !commands.checkingKey),
    queryFn: ({ signal }) => getEmployees(session.employee!.place_id, signal),
    refetchInterval: createPollingInterval(30_000),
    refetchIntervalInBackground: false,
  })
}
