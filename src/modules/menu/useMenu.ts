import { computed } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useSessionStore } from '../auth/session'
import { getManagedMenu } from '../../shared/api/operations'
import { createPollingInterval } from '../../app/query'
import { useMenuCommandState } from './commandState'

export function menuQueryKey(session: ReturnType<typeof useSessionStore>) {
  return [
    'session',
    session.generation,
    'management',
    session.accessGeneration,
    session.employee?.place_id,
    'menu',
  ] as const
}

export function useMenu() {
  const session = useSessionStore()
  const commands = useMenuCommandState()
  return useQuery({
    queryKey: computed(() => menuQueryKey(session)),
    enabled: computed(() => session.canManage && !commands.busyKey && !commands.checkingKey),
    queryFn: ({ signal }) => getManagedMenu(session.employee!.place_id, signal),
    refetchInterval: createPollingInterval(30_000),
    refetchIntervalInBackground: false,
  })
}
