import { computed } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { createPollingInterval } from '../../app/query'
import { getStopList } from '../../shared/api/operations'
import { useSessionStore } from '../auth/session'
import { useStopListCommandState } from './commandState'

export function stopListQueryKey(session: ReturnType<typeof useSessionStore>) {
  return ['session', session.generation, 'stop-list', session.employee?.place_id] as const
}

export function useStopList() {
  const session = useSessionStore()
  const state = useStopListCommandState()
  return useQuery({
    queryKey: computed(() => stopListQueryKey(session)),
    enabled: computed(
      () => session.isAuthenticated && !state.busy && !state.checking && !state.pending,
    ),
    queryFn: ({ signal }) => getStopList(session.employee!.place_id, signal),
    refetchInterval: createPollingInterval(15_000),
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: 'always',
    refetchOnReconnect: 'always',
    refetchOnMount: 'always',
    retry: false,
  })
}
