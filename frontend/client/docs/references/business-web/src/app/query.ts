import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import { useSessionStore } from '../modules/auth/session'
import { usePlaceCommandState } from '../modules/place/commandState'
import { getManagedPlace, getPlace } from '../shared/api/operations'
import { ApiError } from '../shared/api/errors'

type PollingQuery = {
  state: {
    status: 'pending' | 'error' | 'success'
    error: unknown
    errorUpdateCount: number
    dataUpdateCount: number
  }
}

/** Count failed reads across polling requests, not retries within one request. */
export function createPollingInterval(base: number, maximum = 30_000) {
  let previous: PollingQuery | undefined
  let errors = 0
  let successes = 0
  let failures = 0

  return (query: PollingQuery): number | false => {
    const state = query.state
    if (
      query !== previous ||
      state.errorUpdateCount < errors ||
      state.dataUpdateCount < successes
    ) {
      previous = query
      failures = state.status === 'error' ? 1 : 0
    } else {
      if (state.dataUpdateCount > successes) failures = 0
      failures += Math.max(0, state.errorUpdateCount - errors)
    }
    errors = state.errorUpdateCount
    successes = state.dataUpdateCount

    // A new fetch without cached data clears error before it succeeds. That
    // pending transition must not erase the consecutive failure count.
    if (state.error instanceof ApiError && [401, 403, 404].includes(state.error.status ?? 0))
      return false
    return Math.min(base * 2 ** failures, maximum)
  }
}

export function useClock() {
  const now = ref(Date.now())
  const online = ref(navigator.onLine)
  let timer: ReturnType<typeof setInterval>
  const update = () => {
    now.value = Date.now()
    online.value = navigator.onLine
  }
  onMounted(() => {
    timer = setInterval(update, 1000)
    window.addEventListener('online', update)
    window.addEventListener('offline', update)
  })
  onUnmounted(() => {
    clearInterval(timer)
    window.removeEventListener('online', update)
    window.removeEventListener('offline', update)
  })
  return { now, online }
}

export function usePlace() {
  const session = useSessionStore()
  return useQuery({
    queryKey: computed(() => ['session', session.generation, 'place', session.employee?.place_id]),
    enabled: computed(() => session.isAuthenticated),
    queryFn: ({ signal }) => getPlace(session.employee!.place_id, signal),
    refetchInterval: createPollingInterval(15_000),
    refetchIntervalInBackground: false,
  })
}

export function useProfile() {
  const session = useSessionStore()
  return useQuery({
    queryKey: computed(() => ['session', session.generation, 'profile']),
    enabled: computed(() => session.isAuthenticated),
    queryFn: ({ signal }) => session.refreshProfile(signal),
    retry: false,
    refetchInterval: createPollingInterval(30_000, 60_000),
    refetchIntervalInBackground: false,
    refetchOnWindowFocus: 'always',
    refetchOnReconnect: 'always',
  })
}

export function useManagedPlace() {
  const session = useSessionStore()
  const commands = usePlaceCommandState()
  return useQuery({
    queryKey: computed(() => [
      'session',
      session.generation,
      'management',
      session.accessGeneration,
      session.employee?.place_id,
      'place',
    ]),
    enabled: computed(
      () =>
        session.isAuthenticated &&
        session.canManage &&
        !commands.busy &&
        !commands.pending &&
        !commands.checking,
    ),
    queryFn: ({ signal }) => getManagedPlace(session.employee!.place_id, signal),
    retry: false,
    refetchInterval: createPollingInterval(15_000),
    refetchIntervalInBackground: false,
  })
}

export const placeStatusLabels: Record<string, string> = {
  OPEN: 'Приём открыт',
  PAUSED: 'Приём на паузе',
  CLOSING_SOON: 'Скоро закрытие',
  CLOSED: 'Закрыто по графику',
}
